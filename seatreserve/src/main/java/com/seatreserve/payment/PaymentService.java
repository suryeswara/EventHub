package com.seatreserve.payment;

import com.seatreserve.common.HoldExpiredException;
import com.seatreserve.common.SeatConflictException;
import com.seatreserve.common.UnauthorizedReservationException;
import com.seatreserve.common.event.PaymentFailedEvent;
import com.seatreserve.common.event.PaymentSucceededEvent;
import com.seatreserve.payment.PaymentDtos.PaymentResponse;
import com.seatreserve.reservation.Reservation;
import com.seatreserve.reservation.ReservationRepository;
import com.seatreserve.reservation.ReservationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Takes payment for a held seat and confirms the reservation once it succeeds.
 *
 * Three rules this class keeps:
 * 1. The gateway call runs outside any database transaction or seat lock, so a slow
 *    gateway cannot tie up connections.
 * 2. {@code ReservationService.confirm()} runs only after the gateway approves.
 * 3. If the gateway declines, the reservation stays PENDING. The user can retry until
 *    the hold expires, and the sweep job releases the seat after that.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class PaymentService {

    private final PaymentRepository paymentRepository;
    private final ReservationRepository reservationRepository;
    private final ReservationService reservationService;
    private final PaymentGatewayService paymentGatewayService;
    private final ApplicationEventPublisher eventPublisher;
    private final TransactionTemplate transactionTemplate;

    /**
     * Checks the reservation (owner, still pending, not expired), records a pending
     * payment, calls the gateway, then either confirms the reservation and publishes
     * {@code PaymentSucceededEvent}, or marks the payment failed and publishes
     * {@code PaymentFailedEvent}.
     */
    public PaymentResponse initiatePayment(Long reservationId, Long userId, String idempotencyKey) {
        String finalKey = (idempotencyKey != null && !idempotencyKey.isBlank())
                ? idempotencyKey
                : "pay_" + reservationId + "_" + UUID.randomUUID();

        // Validate the reservation and save the pending payment in its own transaction.
        Payment pendingPayment = createOrUpdatePendingPayment(reservationId, userId, finalKey);

        // Already paid: return the existing payment.
        if (pendingPayment.getStatus() == Payment.Status.SUCCEEDED) {
            log.info("Idempotent payment return: paymentId={}, reservationId={}",
                    pendingPayment.getId(), reservationId);
            return PaymentResponse.from(pendingPayment);
        }

        log.info("Calling payment gateway: paymentId={}, reservationId={}",
                pendingPayment.getId(), reservationId);
        boolean gatewaySuccess = paymentGatewayService.processPayment(pendingPayment);

        if (gatewaySuccess) {
            Payment succeeded = handlePaymentSuccess(pendingPayment.getId(), reservationId, userId, finalKey);
            return PaymentResponse.from(succeeded);
        } else {
            Payment failed = handlePaymentFailure(pendingPayment.getId(), reservationId, userId,
                    "Simulated payment gateway declined transaction");
            return PaymentResponse.from(failed);
        }
    }

    /** Outcome of paying for several held seats at once. */
    public record CheckoutResult(boolean succeeded, BigDecimal total, String currency, List<PaymentResponse> payments) {}

    private record PreparedCheckout(
            List<Long> reservationIds,
            List<Long> paymentIds,
            BigDecimal total,
            String eventName,
            String sessionTitle,
            String seatLabels,
            String userEmail,
            List<Long> expiredReservationIds,
            List<PaymentResponse> alreadyPaid
    ) {}

    /**
     * Pays for several held seats with a single charge.
     *
     * One payment row is kept per reservation (the schema links a payment to exactly one
     * reservation), but the gateway is called once with the combined amount. The result
     * is all or nothing: either every seat is confirmed, or every payment is marked failed
     * and all the holds stay in place so the user can retry before they expire.
     *
     * The gateway call runs between two short transactions, never inside one.
     */
    public CheckoutResult initiateCheckout(Collection<Long> reservationIds, Long userId) {
        List<Long> ids = reservationIds == null
                ? List.of()
                : reservationIds.stream().filter(Objects::nonNull).distinct().sorted().toList();
        if (ids.isEmpty()) {
            throw new IllegalArgumentException("There are no seats to pay for.");
        }
        String batchKey = "chk_" + UUID.randomUUID();

        PreparedCheckout prepared = transactionTemplate.execute(status -> prepareCheckout(ids, userId, batchKey));

        if (!prepared.expiredReservationIds().isEmpty()) {
            for (Long expiredId : prepared.expiredReservationIds()) {
                reservationService.expireReservationAndReleaseSeat(expiredId);
            }
            throw new HoldExpiredException("Hold expired for reservation(s) " + prepared.expiredReservationIds());
        }
        if (!prepared.alreadyPaid().isEmpty()) {
            BigDecimal paid = prepared.alreadyPaid().stream()
                    .map(PaymentResponse::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
            return new CheckoutResult(true, paid, "USD", prepared.alreadyPaid());
        }

        Payment combined = Payment.builder()
                .id(prepared.paymentIds().get(0))
                .amount(prepared.total())
                .currency("USD")
                .status(Payment.Status.PENDING)
                .idempotencyKey(batchKey)
                .build();
        log.info("Calling payment gateway for checkout: reservations={}, total={}", ids, prepared.total());
        boolean approved = paymentGatewayService.processPayment(combined);

        List<PaymentResponse> responses = transactionTemplate.execute(status ->
                approved ? completeCheckout(prepared, userId) : failCheckout(prepared, userId,
                        "Simulated payment gateway declined transaction"));
        return new CheckoutResult(approved, prepared.total(), "USD", responses);
    }

    /** The payments prepared for a hosted checkout, ready to be sent to the gateway page. */
    public record HostedCheckout(List<Long> reservationIds, List<Long> paymentIds, BigDecimal total, String currency) {}

    /**
     * First half of a checkout that happens on the gateway's own page: validates the holds and
     * creates the pending payments, but does not charge anything yet. The result is settled later by
     * {@link #finishHostedCheckout}.
     */
    public HostedCheckout startHostedCheckout(Collection<Long> reservationIds, Long userId) {
        List<Long> ids = reservationIds == null
                ? List.of()
                : reservationIds.stream().filter(Objects::nonNull).distinct().sorted().toList();
        if (ids.isEmpty()) {
            throw new IllegalArgumentException("There are no seats to pay for.");
        }
        String batchKey = "chk_" + UUID.randomUUID();

        PreparedCheckout prepared = transactionTemplate.execute(status -> prepareCheckout(ids, userId, batchKey));

        if (!prepared.expiredReservationIds().isEmpty()) {
            for (Long expiredId : prepared.expiredReservationIds()) {
                reservationService.expireReservationAndReleaseSeat(expiredId);
            }
            throw new HoldExpiredException("Hold expired for reservation(s) " + prepared.expiredReservationIds());
        }
        if (!prepared.alreadyPaid().isEmpty()) {
            throw new SeatConflictException("These seats are already paid for.");
        }
        return new HostedCheckout(prepared.reservationIds(), prepared.paymentIds(), prepared.total(), "USD");
    }

    /**
     * Second half of a hosted checkout. When {@code approved}, every payment is marked SUCCEEDED and
     * every seat confirmed in one transaction. Otherwise the payments are marked FAILED and the holds
     * are left in place. Calling it again for payments that already succeeded changes nothing.
     */
    public CheckoutResult finishHostedCheckout(List<Long> reservationIds, List<Long> paymentIds, Long userId,
                                               boolean approved, String reason) {
        return transactionTemplate.execute(status -> {
            List<Payment> payments = paymentRepository.findAllById(paymentIds);
            if (payments.size() != paymentIds.size()) {
                throw new NoSuchElementException("Payment not found in " + paymentIds);
            }
            for (Payment p : payments) {
                var owner = p.getReservation().getUser();
                if (userId != null && owner != null && !owner.getId().equals(userId)) {
                    throw new UnauthorizedReservationException(
                            "User " + userId + " is not the owner of reservation " + p.getReservation().getId());
                }
            }
            BigDecimal total = payments.stream().map(Payment::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
            if (payments.stream().allMatch(p -> p.getStatus() == Payment.Status.SUCCEEDED)) {
                return new CheckoutResult(true, total, "USD", payments.stream().map(PaymentResponse::from).toList());
            }

            List<Reservation> reservations = new ArrayList<>(reservationRepository.findAllByIdWithDetails(reservationIds));
            reservations.sort(java.util.Comparator.comparing(Reservation::getId));
            Set<String> sessionTitles = new LinkedHashSet<>();
            Set<String> eventNames = new LinkedHashSet<>();
            List<String> seatLabels = new ArrayList<>();
            for (Reservation r : reservations) {
                var seat = r.getSeat();
                sessionTitles.add(seat.getSession().getTitle());
                eventNames.add(seat.getSession().getEvent().getName());
                seatLabels.add(seat.getSection() + "-" + seat.getRowLabel() + "-" + seat.getSeatNumber());
            }
            String email = !reservations.isEmpty() && reservations.get(0).getUser() != null
                    && reservations.get(0).getUser().getEmail() != null
                    ? reservations.get(0).getUser().getEmail()
                    : "customer@example.com";

            PreparedCheckout prepared = new PreparedCheckout(reservationIds, paymentIds, total,
                    String.join(", ", eventNames), String.join(", ", sessionTitles),
                    String.join(", ", seatLabels), email, List.of(), List.of());
            List<PaymentResponse> responses = approved
                    ? completeCheckout(prepared, userId)
                    : failCheckout(prepared, userId, reason == null ? "Payment was not completed" : reason);
            return new CheckoutResult(approved, total, "USD", responses);
        });
    }

    private PreparedCheckout prepareCheckout(List<Long> ids, Long userId, String batchKey) {
        List<Reservation> reservations = new ArrayList<>(reservationRepository.findAllByIdWithDetails(ids));
        if (reservations.size() != ids.size()) {
            throw new NoSuchElementException("Reservation not found in " + ids);
        }
        reservations.sort(java.util.Comparator.comparing(Reservation::getId));

        boolean allConfirmed = true;
        for (Reservation r : reservations) {
            if (userId != null && r.getUser() != null && !r.getUser().getId().equals(userId)) {
                log.warn("Checkout denied: user {} is not the owner of reservation {}", userId, r.getId());
                throw new UnauthorizedReservationException(
                        "User " + userId + " is not the owner of reservation " + r.getId());
            }
            if (r.getStatus() != Reservation.Status.CONFIRMED) {
                allConfirmed = false;
            }
        }

        if (allConfirmed) {
            // A repeated submit of a checkout that already went through: report the earlier result.
            List<PaymentResponse> existing = new ArrayList<>();
            for (Reservation r : reservations) {
                Payment p = paymentRepository.findByReservationId(r.getId())
                        .filter(found -> found.getStatus() == Payment.Status.SUCCEEDED)
                        .orElseThrow(() -> new SeatConflictException(
                                "Reservation " + r.getId() + " is not pending (status: " + r.getStatus() + ")"));
                existing.add(PaymentResponse.from(p));
            }
            return new PreparedCheckout(ids, List.of(), BigDecimal.ZERO, "", "", "", "", List.of(), existing);
        }

        Instant now = Instant.now();
        List<Long> expired = new ArrayList<>();
        for (Reservation r : reservations) {
            if (r.getStatus() != Reservation.Status.PENDING) {
                throw new SeatConflictException(
                        "Reservation " + r.getId() + " is not pending (status: " + r.getStatus() + ")");
            }
            if (!now.isBefore(r.getExpiresAt())) {
                expired.add(r.getId());
            }
        }
        if (!expired.isEmpty()) {
            return new PreparedCheckout(ids, List.of(), BigDecimal.ZERO, "", "", "", "", expired, List.of());
        }

        List<Long> paymentIds = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;
        Set<String> sessionTitles = new LinkedHashSet<>();
        Set<String> eventNames = new LinkedHashSet<>();
        List<String> seatLabels = new ArrayList<>();

        for (Reservation r : reservations) {
            var seat = r.getSeat();
            BigDecimal price = seat.getSession().getPrice() != null ? seat.getSession().getPrice() : BigDecimal.ZERO;
            String key = batchKey + "_" + r.getId();

            Payment payment = paymentRepository.findByReservationId(r.getId()).orElse(null);
            if (payment == null) {
                payment = Payment.builder()
                        .reservation(r)
                        .amount(price)
                        .currency("USD")
                        .status(Payment.Status.PENDING)
                        .idempotencyKey(key)
                        .createdAt(Instant.now())
                        .build();
            } else {
                // Retry after a decline: reset the earlier payment for this seat.
                payment.setStatus(Payment.Status.PENDING);
                payment.setIdempotencyKey(key);
                payment.setCompletedAt(null);
                payment.setAmount(price);
            }
            paymentIds.add(paymentRepository.save(payment).getId());
            total = total.add(price);
            sessionTitles.add(seat.getSession().getTitle());
            eventNames.add(seat.getSession().getEvent().getName());
            seatLabels.add(seat.getSection() + "-" + seat.getRowLabel() + "-" + seat.getSeatNumber());
        }

        String email = reservations.get(0).getUser() != null && reservations.get(0).getUser().getEmail() != null
                ? reservations.get(0).getUser().getEmail()
                : "customer@example.com";
        return new PreparedCheckout(ids, paymentIds, total,
                String.join(", ", eventNames), String.join(", ", sessionTitles),
                seatLabels.stream().collect(Collectors.joining(", ")), email, List.of(), List.of());
    }

    private List<PaymentResponse> completeCheckout(PreparedCheckout prepared, Long userId) {
        Instant now = Instant.now();
        List<Payment> payments = paymentRepository.findAllById(prepared.paymentIds());
        for (Payment p : payments) {
            p.setStatus(Payment.Status.SUCCEEDED);
            p.setCompletedAt(now);
        }
        paymentRepository.saveAll(payments);

        // Same transaction for every seat: if one can't be confirmed, none are.
        for (Payment p : payments) {
            reservationService.confirm(p.getReservation().getId(), p.getIdempotencyKey(), userId);
        }

        eventPublisher.publishEvent(new PaymentSucceededEvent(
                prepared.paymentIds().get(0),
                prepared.reservationIds().get(0),
                userId,
                prepared.userEmail(),
                prepared.total(),
                "USD",
                prepared.eventName(),
                prepared.sessionTitle(),
                prepared.seatLabels(),
                now
        ));
        log.info("Checkout succeeded: reservations={}, total={}", prepared.reservationIds(), prepared.total());
        return payments.stream().map(PaymentResponse::from).toList();
    }

    private List<PaymentResponse> failCheckout(PreparedCheckout prepared, Long userId, String reason) {
        Instant now = Instant.now();
        List<Payment> payments = paymentRepository.findAllById(prepared.paymentIds());
        for (Payment p : payments) {
            p.setStatus(Payment.Status.FAILED);
            p.setCompletedAt(now);
        }
        paymentRepository.saveAll(payments);

        eventPublisher.publishEvent(new PaymentFailedEvent(
                prepared.paymentIds().get(0),
                prepared.reservationIds().get(0),
                userId,
                prepared.total(),
                "USD",
                reason,
                now
        ));
        log.warn("Checkout declined: reservations={}, total={}, reason={}", prepared.reservationIds(), prepared.total(), reason);
        return payments.stream().map(PaymentResponse::from).toList();
    }

    public PaymentResponse initiatePayment(Long reservationId, Long userId) {
        return initiatePayment(reservationId, userId, null);
    }

    @Transactional
    public Payment createOrUpdatePendingPayment(Long reservationId, Long userId, String idempotencyKey) {
        Reservation reservation = reservationRepository.findByIdWithDetails(reservationId)
                .orElseThrow(() -> new NoSuchElementException("Reservation not found: " + reservationId));

        if (userId != null && reservation.getUser() != null && !reservation.getUser().getId().equals(userId)) {
            log.warn("Payment initiation denied: user {} is not owner of reservation {} (owned by {})",
                    userId, reservationId, reservation.getUser().getId());
            throw new UnauthorizedReservationException("User " + userId + " is not the owner of reservation " + reservationId);
        }

        if (reservation.getStatus() == Reservation.Status.CONFIRMED) {
            Optional<Payment> existingPayment = paymentRepository.findByReservationId(reservationId);
            if (existingPayment.isPresent()) {
                return existingPayment.get();
            }
        }

        if (reservation.getStatus() != Reservation.Status.PENDING) {
            throw new SeatConflictException("Reservation " + reservationId + " is not pending (status: " + reservation.getStatus() + ")");
        }

        if (Instant.now().isAfter(reservation.getExpiresAt())) {
            log.info("Hold expired during payment initiation: reservationId={}, seatId={}",
                    reservationId, reservation.getSeat().getId());
            reservationService.expireReservationAndReleaseSeat(reservationId);
            throw new HoldExpiredException("Hold for reservation " + reservationId + " has expired");
        }

        BigDecimal sessionPrice = BigDecimal.ZERO;
        if (reservation.getSeat() != null && reservation.getSeat().getSession() != null) {
            BigDecimal price = reservation.getSeat().getSession().getPrice();
            if (price != null) {
                sessionPrice = price;
            }
        }

        Optional<Payment> existingPaymentOpt = paymentRepository.findByReservationId(reservationId);
        Payment payment;
        if (existingPaymentOpt.isPresent()) {
            payment = existingPaymentOpt.get();
            if (payment.getStatus() == Payment.Status.SUCCEEDED) {
                return payment;
            }
            // Retry after a decline: reset the payment.
            payment.setStatus(Payment.Status.PENDING);
            payment.setIdempotencyKey(idempotencyKey);
            payment.setCompletedAt(null);
            payment.setAmount(sessionPrice);
        } else {
            payment = Payment.builder()
                    .reservation(reservation)
                    .amount(sessionPrice)
                    .currency("USD")
                    .status(Payment.Status.PENDING)
                    .idempotencyKey(idempotencyKey)
                    .createdAt(Instant.now())
                    .build();
        }

        return paymentRepository.save(payment);
    }

    @Transactional
    public Payment handlePaymentSuccess(Long paymentId, Long reservationId, Long userId, String idempotencyKey) {
        Payment payment = paymentRepository.findById(paymentId)
                .orElseThrow(() -> new NoSuchElementException("Payment not found: " + paymentId));

        payment.setStatus(Payment.Status.SUCCEEDED);
        payment.setCompletedAt(Instant.now());
        Payment savedPayment = paymentRepository.save(payment);

        // Confirms the reservation and books the seat.
        Reservation confirmedReservation = reservationService.confirm(reservationId, idempotencyKey, userId);
        Reservation resWithDetails = reservationRepository.findByIdWithDetails(reservationId).orElse(confirmedReservation);

        String eventName = "Conference Event";
        String sessionTitle = "Session";
        String seatLabel = "Assigned Seat";
        String userEmail = (resWithDetails.getUser() != null && resWithDetails.getUser().getEmail() != null)
                ? resWithDetails.getUser().getEmail()
                : "customer@example.com";

        if (resWithDetails.getSeat() != null) {
            var seat = resWithDetails.getSeat();
            seatLabel = seat.getSection() + "-" + seat.getRowLabel() + "-" + seat.getSeatNumber();
            if (seat.getSession() != null) {
                sessionTitle = seat.getSession().getTitle();
                if (seat.getSession().getEvent() != null) {
                    eventName = seat.getSession().getEvent().getName();
                }
            }
        }

        PaymentSucceededEvent succeededEvent = new PaymentSucceededEvent(
                savedPayment.getId(),
                reservationId,
                userId != null ? userId : confirmedReservation.getUser().getId(),
                userEmail,
                savedPayment.getAmount(),
                savedPayment.getCurrency(),
                eventName,
                sessionTitle,
                seatLabel,
                savedPayment.getCompletedAt()
        );
        eventPublisher.publishEvent(succeededEvent);
        log.info("Payment succeeded: paymentId={}, reservationId={}, amount={}",
                savedPayment.getId(), reservationId, savedPayment.getAmount());

        return savedPayment;
    }

    @Transactional
    public Payment handlePaymentFailure(Long paymentId, Long reservationId, Long userId, String reason) {
        Payment payment = paymentRepository.findById(paymentId)
                .orElseThrow(() -> new NoSuchElementException("Payment not found: " + paymentId));

        payment.setStatus(Payment.Status.FAILED);
        payment.setCompletedAt(Instant.now());
        Payment savedPayment = paymentRepository.save(payment);

        PaymentFailedEvent failedEvent = new PaymentFailedEvent(
                savedPayment.getId(),
                reservationId,
                userId,
                savedPayment.getAmount(),
                savedPayment.getCurrency(),
                reason,
                savedPayment.getCompletedAt()
        );
        eventPublisher.publishEvent(failedEvent);
        log.warn("Payment failed: paymentId={}, reservationId={}, reason={}",
                savedPayment.getId(), reservationId, reason);

        return savedPayment;
    }

    @Transactional(readOnly = true)
    public Optional<PaymentResponse> getPaymentByReservationId(Long reservationId, Long userId) {
        return paymentRepository.findByReservationId(reservationId).map(payment -> {
            if (userId != null && payment.getReservation() != null
                    && payment.getReservation().getUser() != null
                    && !payment.getReservation().getUser().getId().equals(userId)) {
                throw new UnauthorizedReservationException("User " + userId + " is not the owner of reservation " + reservationId);
            }
            return PaymentResponse.from(payment);
        });
    }
}
