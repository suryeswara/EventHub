package com.seatreserve.reservation;

import com.seatreserve.common.HoldExpiredException;
import com.seatreserve.common.NotRegisteredException;
import com.seatreserve.common.SeatConflictException;
import com.seatreserve.common.event.HoldExpiredEvent;
import com.seatreserve.common.event.ReservationConfirmedEvent;
import com.seatreserve.common.event.SeatHeldEvent;
import com.seatreserve.registration.RegistrationService;
import com.seatreserve.seat.Seat;
import com.seatreserve.seat.SeatRepository;
import com.seatreserve.user.User;
import com.seatreserve.user.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class ReservationService {

    private final SeatRepository seatRepository;
    private final ReservationRepository reservationRepository;
    private final UserRepository userRepository;
    private final RegistrationService registrationService;
    private final ApplicationEventPublisher eventPublisher;

    @Value("${reservation.hold-ttl-seconds}")
    private long holdTtlSeconds;

    @Value("${reservation.max-seats-per-booking:8}")
    private int maxSeatsPerBooking;

    /**
     * Places a temporary hold on a seat.
     *
     * The seat row is read with {@code SELECT ... FOR UPDATE}, so when two requests
     * race for the same seat the database makes the second one wait. By the time it
     * reads the row the seat is already HELD and the request is rejected with a
     * conflict. The lock lives only for this transaction: it is taken at the select
     * and released at commit, right after the seat update and the reservation insert.
     */
    @Transactional
    public Reservation holdSeat(Long seatId, Long userId) {
        Hold hold = createHold(seatId, userId);
        publishSeatHeld(List.of(hold), userId);
        return hold.reservation();
    }

    /**
     * Holds several seats in one transaction, all or nothing: if any seat is taken, none
     * of them are held. Seats are locked in ascending id order, so two people grabbing
     * overlapping sets of seats cannot deadlock each other.
     *
     * The number of seats per request, and per user in total, is capped by
     * {@code reservation.max-seats-per-booking} so one account cannot hoard a session.
     */
    @Transactional
    public List<Reservation> holdSeats(Collection<Long> seatIds, Long userId) {
        List<Long> ids = seatIds == null
                ? List.of()
                : seatIds.stream().filter(Objects::nonNull).distinct().sorted().toList();
        if (ids.isEmpty()) {
            throw new IllegalArgumentException("Select at least one seat.");
        }
        if (ids.size() > maxSeatsPerBooking) {
            throw new IllegalArgumentException("You can book up to " + maxSeatsPerBooking + " seats at a time.");
        }
        long alreadyHeld = reservationRepository.countByUserIdAndStatus(userId, Reservation.Status.PENDING);
        if (alreadyHeld + ids.size() > maxSeatsPerBooking) {
            throw new IllegalArgumentException("You already have " + alreadyHeld
                    + " seat(s) on hold. Pay for them or release them before holding more (limit "
                    + maxSeatsPerBooking + ").");
        }

        List<Hold> holds = new ArrayList<>();
        for (Long seatId : ids) {
            holds.add(createHold(seatId, userId));
        }
        publishSeatHeld(holds, userId);
        return holds.stream().map(Hold::reservation).toList();
    }

    private record Hold(Reservation reservation, Seat seat) {}

    private Hold createHold(Long seatId, Long userId) {
        // The attendee must be registered for the event. Checked before taking the row
        // lock so a rejected request never holds it.
        Long eventId = seatRepository.findEventIdBySeatId(seatId)
                .orElseThrow(() -> new NoSuchElementException("Seat not found: " + seatId));
        if (!registrationService.isRegistered(eventId, userId)) {
            log.info("Seat hold rejected (not registered): seatId={}, userId={}, eventId={}", seatId, userId, eventId);
            throw new NotRegisteredException(
                    "User " + userId + " is not registered for event " + eventId);
        }

        Seat seat = seatRepository.findByIdForUpdate(seatId)
                .orElseThrow(() -> new NoSuchElementException("Seat not found: " + seatId));

        if (seat.getStatus() != Seat.SeatStatus.AVAILABLE) {
            log.info("Seat hold rejected (conflict): seatId={}, userId={}, currentStatus={}", seatId, userId, seat.getStatus());
            throw new SeatConflictException(
                    "Seat " + seatId + " is not available (current status: " + seat.getStatus() + ")");
        }

        User user = userRepository.findById(userId)
                .orElseThrow(() -> new NoSuchElementException("User not found: " + userId));

        seat.setStatus(Seat.SeatStatus.HELD);
        seatRepository.save(seat);

        Instant now = Instant.now();
        Reservation reservation = Reservation.builder()
                .seat(seat)
                .user(user)
                .status(Reservation.Status.PENDING)
                .idempotencyKey(generateHoldKey(seatId, userId, now))
                .heldAt(now)
                .expiresAt(now.plusSeconds(holdTtlSeconds))
                .build();

        Reservation savedReservation = reservationRepository.save(reservation);
        log.info("Seat hold succeeded: reservationId={}, seatId={}, userId={}, expiresAt={}",
                savedReservation.getId(), seatId, userId, savedReservation.getExpiresAt());
        return new Hold(savedReservation, seat);
    }

    /** One notification per hold request, listing every seat in it. */
    private void publishSeatHeld(List<Hold> holds, Long userId) {
        Hold first = holds.get(0);
        String seatLabels = holds.stream()
                .map(h -> h.seat().getSection() + "-" + h.seat().getRowLabel() + "-" + h.seat().getSeatNumber())
                .collect(Collectors.joining(", "));
        String sessionTitle = first.seat().getSession() != null ? first.seat().getSession().getTitle() : "Session";
        eventPublisher.publishEvent(new SeatHeldEvent(
                first.reservation().getId(),
                userId,
                first.seat().getId(),
                seatLabels,
                sessionTitle,
                first.reservation().getHeldAt(),
                first.reservation().getExpiresAt()
        ));
    }

    /**
     * Confirms a pending reservation. A retry with the same idempotency key returns
     * the already-confirmed reservation instead of confirming twice. Only the user
     * who holds the reservation can confirm it.
     */
    @Transactional
    public Reservation confirm(Long reservationId, String clientIdempotencyKey, Long userId) {
        var existing = reservationRepository.findByIdempotencyKey(clientIdempotencyKey);
        if (existing.isPresent() && existing.get().getStatus() == Reservation.Status.CONFIRMED) {
            log.info("Reservation confirmation idempotent return: reservationId={}, key={}",
                    existing.get().getId(), clientIdempotencyKey);
            return existing.get(); // safe retry — no double confirmation
        }

        Reservation reservation = reservationRepository.findById(reservationId)
                .orElseThrow(() -> new NoSuchElementException("Reservation not found: " + reservationId));

        if (userId != null && reservation.getUser() != null && !reservation.getUser().getId().equals(userId)) {
            log.warn("Reservation confirmation denied: user {} attempted confirming reservation {} owned by {}",
                    userId, reservationId, reservation.getUser().getId());
            throw new com.seatreserve.common.UnauthorizedReservationException(
                    "User " + userId + " is not the owner of reservation " + reservationId);
        }

        if (reservation.getStatus() != Reservation.Status.PENDING) {
            log.info("Reservation confirmation rejected (not pending): reservationId={}, currentStatus={}",
                    reservationId, reservation.getStatus());
            throw new SeatConflictException(
                    "Reservation " + reservationId + " is not pending (status: " + reservation.getStatus() + ")");
        }

        log.info("Reservation hold expiry check: reservationId={}, seatId={}, expiresAt={}, now={}",
                reservationId, reservation.getSeat().getId(), reservation.getExpiresAt(), Instant.now());
        if (Instant.now().isAfter(reservation.getExpiresAt())) {
            log.info("Hold expired check failed: reservationId={}, seatId={}, expiredAt={}",
                    reservationId, reservation.getSeat().getId(), reservation.getExpiresAt());
            reservation.setStatus(Reservation.Status.EXPIRED);
            reservationRepository.save(reservation);
            releaseSeat(reservation.getSeat().getId());
            throw new HoldExpiredException("Hold for reservation " + reservationId + " has expired");
        }

        // Lock the seat again for the HELD -> BOOKED change, as holdSeat does.
        Seat seat = seatRepository.findByIdForUpdate(reservation.getSeat().getId())
                .orElseThrow(() -> new NoSuchElementException("Seat not found"));
        seat.setStatus(Seat.SeatStatus.BOOKED);
        seatRepository.save(seat);

        reservation.setStatus(Reservation.Status.CONFIRMED);
        reservation.setConfirmedAt(Instant.now());
        Reservation confirmed = reservationRepository.save(reservation);
        log.info("Reservation confirmed: reservationId={}, seatId={}, userId={}, confirmedAt={}",
                confirmed.getId(), seat.getId(), confirmed.getUser().getId(), confirmed.getConfirmedAt());

        String confirmedSeatLabel = seat.getSection() + "-" + seat.getRowLabel() + "-" + seat.getSeatNumber();
        String confirmedSessionTitle = seat.getSession() != null ? seat.getSession().getTitle() : "Session";
        eventPublisher.publishEvent(new ReservationConfirmedEvent(
                confirmed.getId(),
                confirmed.getUser().getId(),
                seat.getId(),
                confirmedSeatLabel,
                confirmedSessionTitle,
                confirmed.getConfirmedAt()
        ));
        return confirmed;
    }

    @Transactional
    public Reservation confirm(Long reservationId, String clientIdempotencyKey) {
        return confirm(reservationId, clientIdempotencyKey, null);
    }

    /**
     * Marks an expired reservation EXPIRED and frees its seat in one transaction.
     * The seat is locked through {@link #releaseSeat(Long)}.
     */
    @Transactional
    public void expireReservationAndReleaseSeat(Long reservationId) {
        Reservation reservation = reservationRepository.findById(reservationId)
                .orElseThrow(() -> new NoSuchElementException("Reservation not found: " + reservationId));

        if (reservation.getStatus() != Reservation.Status.PENDING) {
            return;
        }

        reservation.setStatus(Reservation.Status.EXPIRED);
        reservationRepository.save(reservation);

        releaseSeat(reservation.getSeat().getId());

        log.info("Hold expired by sweep job: reservationId={}, seatId={}, userId={}, expiredAt={}",
                reservation.getId(), reservation.getSeat().getId(),
                reservation.getUser().getId(), reservation.getExpiresAt());

        String seatLabel = reservation.getSeat() != null
                ? reservation.getSeat().getSection() + "-" + reservation.getSeat().getRowLabel() + "-" + reservation.getSeat().getSeatNumber()
                : "Seat";
        String sessionTitle = (reservation.getSeat() != null && reservation.getSeat().getSession() != null)
                ? reservation.getSeat().getSession().getTitle()
                : "Session";
        eventPublisher.publishEvent(new HoldExpiredEvent(
                reservation.getId(),
                reservation.getUser().getId(),
                reservation.getSeat().getId(),
                seatLabel,
                sessionTitle,
                Instant.now()
        ));
    }

    /**
     * Cancels a pending hold on behalf of its owner and frees the seat straight away,
     * instead of leaving it blocked until the expiry sweep runs.
     */
    @Transactional
    public Reservation cancel(Long reservationId, Long userId) {
        Reservation reservation = reservationRepository.findById(reservationId)
                .orElseThrow(() -> new NoSuchElementException("Reservation not found: " + reservationId));

        if (userId != null && reservation.getUser() != null && !reservation.getUser().getId().equals(userId)) {
            log.warn("Reservation cancel denied: user {} tried to cancel reservation {} owned by {}",
                    userId, reservationId, reservation.getUser().getId());
            throw new com.seatreserve.common.UnauthorizedReservationException(
                    "User " + userId + " is not the owner of reservation " + reservationId);
        }

        if (reservation.getStatus() != Reservation.Status.PENDING) {
            throw new SeatConflictException(
                    "Reservation " + reservationId + " is not pending (status: " + reservation.getStatus() + ")");
        }

        reservation.setStatus(Reservation.Status.CANCELLED);
        Reservation saved = reservationRepository.save(reservation);
        releaseSeat(reservation.getSeat().getId());
        log.info("Hold cancelled by owner: reservationId={}, seatId={}, userId={}",
                reservationId, reservation.getSeat().getId(), userId);
        return saved;
    }

    /** Cancels several holds in one transaction. */
    @Transactional
    public void cancelAll(Collection<Long> reservationIds, Long userId) {
        for (Long id : reservationIds) {
            cancel(id, userId);
        }
    }

    /** Releases a HELD seat back to AVAILABLE. Used on expiry and cancellation. */
    @Transactional
    public void releaseSeat(Long seatId) {
        Seat seat = seatRepository.findByIdForUpdate(seatId)
                .orElseThrow(() -> new NoSuchElementException("Seat not found: " + seatId));
        if (seat.getStatus() == Seat.SeatStatus.HELD) {
            seat.setStatus(Seat.SeatStatus.AVAILABLE);
            seatRepository.save(seat);
            log.info("Seat released back to AVAILABLE: seatId={}", seatId);
        }
    }

    private String generateHoldKey(Long seatId, Long userId, Instant now) {
        return "hold-" + seatId + "-" + userId + "-" + now.toEpochMilli();
    }
}
