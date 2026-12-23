package com.seatreserve.web;

import com.seatreserve.common.HoldExpiredException;
import com.seatreserve.common.NotRegisteredException;
import com.seatreserve.common.SeatConflictException;
import com.seatreserve.common.UnauthorizedReservationException;
import com.seatreserve.event.EventDtos.EventResponse;
import com.seatreserve.event.EventService;
import com.seatreserve.payment.GatewayOrder;
import com.seatreserve.payment.HostedCheckoutService;
import com.seatreserve.payment.PaymentService;
import com.seatreserve.payment.PaymentService.CheckoutResult;
import com.seatreserve.reservation.Reservation;
import com.seatreserve.reservation.ReservationRepository;
import com.seatreserve.reservation.ReservationService;
import com.seatreserve.seat.SeatRepository;
import com.seatreserve.security.AppUserDetails;
import com.seatreserve.session.SessionDtos.SessionResponse;
import com.seatreserve.session.SessionService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;

/**
 * Multi-seat booking: hold several seats of one session in a single step, then pay for
 * them with one charge.
 */
@Controller
@RequiredArgsConstructor
@Slf4j
public class WebCheckoutController {

    private final ReservationService reservationService;
    private final ReservationRepository reservationRepository;
    private final PaymentService paymentService;
    private final SessionService sessionService;
    private final EventService eventService;
    private final SeatRepository seatRepository;
    private final HostedCheckoutService hostedCheckoutService;

    /** When true, Pay sends the customer to the demo gateway page; when false the charge happens instantly. */
    @Value("${payment.gateway.hosted-page:true}")
    private boolean hostedPage;

    @PostMapping("/reservations/hold")
    public String holdSeats(
            @RequestParam Long sessionId,
            @RequestParam(name = "seatId", required = false) List<Long> seatIds,
            @AuthenticationPrincipal AppUserDetails userDetails,
            RedirectAttributes redirectAttributes
    ) {
        String backToMap = "redirect:/sessions/" + sessionId;
        SessionResponse session = sessionService.getSession(sessionId);

        if (seatIds == null || seatIds.isEmpty()) {
            redirectAttributes.addFlashAttribute("errorMessage", "Select at least one seat first.");
            return backToMap;
        }
        // Only seats of this session can be held from this page.
        for (Long seatId : seatIds) {
            boolean inSession = seatRepository.findSessionIdBySeatId(seatId)
                    .map(sessionId::equals)
                    .orElse(false);
            if (!inSession) {
                redirectAttributes.addFlashAttribute("errorMessage", "One of the selected seats isn't part of this session.");
                return backToMap;
            }
        }

        try {
            List<Reservation> holds = reservationService.holdSeats(seatIds, userDetails.getId());
            redirectAttributes.addFlashAttribute("successMessage",
                    holds.size() == 1
                            ? "Seat held. Pay before the timer runs out to keep it."
                            : holds.size() + " seats held. Pay before the timer runs out to keep them.");
            return "redirect:/reservations/checkout/" + sessionId;
        } catch (SeatConflictException ex) {
            log.info("Multi-seat hold conflict for user {} in session {}", userDetails.getId(), sessionId);
            redirectAttributes.addFlashAttribute("errorMessage",
                    "One of those seats was just taken, so none of them were held. Please pick again.");
            return backToMap;
        } catch (NotRegisteredException ex) {
            redirectAttributes.addFlashAttribute("errorMessage", "Register for this event before choosing seats.");
            return "redirect:/events/" + session.eventId();
        } catch (IllegalArgumentException ex) {
            redirectAttributes.addFlashAttribute("errorMessage", ex.getMessage());
            return backToMap;
        }
    }

    @GetMapping("/reservations/checkout/{sessionId}")
    public String checkout(
            @PathVariable Long sessionId,
            @AuthenticationPrincipal AppUserDetails userDetails,
            Model model
    ) {
        SessionResponse session = sessionService.getSession(sessionId);
        EventResponse event = eventService.getEvent(session.eventId());
        Instant now = Instant.now();

        List<Reservation> holds = reservationRepository
                .findByUserAndSessionAndStatusIn(userDetails.getId(), sessionId, List.of(Reservation.Status.PENDING))
                .stream()
                .filter(r -> r.getExpiresAt().isAfter(now))
                .sorted(Comparator.comparing(Reservation::getId))
                .toList();

        BigDecimal price = session.price() != null ? session.price() : BigDecimal.ZERO;
        model.addAttribute("hostedPage", hostedPage);
        model.addAttribute("eventSession", session);
        model.addAttribute("event", event);
        model.addAttribute("holds", holds);
        model.addAttribute("holdIds", holds.stream().map(Reservation::getId).toList());
        model.addAttribute("total", price.multiply(BigDecimal.valueOf(holds.size())));
        model.addAttribute("expiresAt", holds.stream().map(Reservation::getExpiresAt).min(Comparator.naturalOrder()).orElse(null));
        return "reservations/checkout";
    }

    @PostMapping("/reservations/checkout/{sessionId}")
    public String pay(
            @PathVariable Long sessionId,
            @RequestParam(name = "reservationId", required = false) List<Long> reservationIds,
            @AuthenticationPrincipal AppUserDetails userDetails,
            RedirectAttributes redirectAttributes
    ) {
        if (reservationIds == null || reservationIds.isEmpty()) {
            redirectAttributes.addFlashAttribute("errorMessage", "There are no held seats to pay for.");
            return "redirect:/sessions/" + sessionId;
        }
        try {
            if (hostedPage) {
                GatewayOrder order = hostedCheckoutService.start(sessionId, reservationIds, userDetails.getId());
                return "redirect:/gateway/checkout/" + order.getId();
            }
            CheckoutResult result = paymentService.initiateCheckout(reservationIds, userDetails.getId());
            if (result.succeeded()) {
                int seats = result.payments().size();
                redirectAttributes.addFlashAttribute("successMessage",
                        "Payment received. " + (seats == 1 ? "Your ticket is confirmed." : "Your " + seats + " tickets are confirmed."));
                return "redirect:/reservations/my";
            }
            redirectAttributes.addFlashAttribute("errorMessage",
                    "The payment was declined. Your seats are still on hold, so you can try again before the timer runs out.");
            return "redirect:/reservations/checkout/" + sessionId;
        } catch (UnauthorizedReservationException ex) {
            log.warn("Checkout rejected: user {} tried to pay for reservations they don't own", userDetails.getId());
            redirectAttributes.addFlashAttribute("errorMessage", "Access denied: you can't pay for someone else's reservation.");
            return "redirect:/reservations/my";
        } catch (HoldExpiredException ex) {
            redirectAttributes.addFlashAttribute("errorMessage",
                    "Your hold ran out before payment, and the seats have been released.");
            return "redirect:/sessions/" + sessionId;
        } catch (SeatConflictException ex) {
            log.info("Checkout refused for user {}: {}", userDetails.getId(), ex.getMessage());
            redirectAttributes.addFlashAttribute("errorMessage", "Some of these seats can no longer be paid for.");
            return "redirect:/reservations/my";
        }
    }

    /** Where the demo gateway sends the customer back, with a signed result. */
    @PostMapping("/reservations/checkout/{sessionId}/gateway-callback")
    public String gatewayCallback(
            @PathVariable Long sessionId,
            @RequestParam String orderId,
            @RequestParam String status,
            @RequestParam(required = false) String gatewayPaymentId,
            @RequestParam(required = false) String signature,
            @AuthenticationPrincipal AppUserDetails userDetails,
            RedirectAttributes redirectAttributes
    ) {
        try {
            CheckoutResult result = hostedCheckoutService.complete(
                    orderId, userDetails.getId(), status, gatewayPaymentId, signature);
            if (result.succeeded()) {
                redirectAttributes.addFlashAttribute("successMessage", "Payment received. Your tickets are confirmed.");
                return "redirect:/reservations/my";
            }
            redirectAttributes.addFlashAttribute("errorMessage",
                    "The payment was not completed. Your seats are still on hold, so you can try again before the timer runs out.");
            return "redirect:/reservations/checkout/" + sessionId;
        } catch (IllegalArgumentException ex) {
            redirectAttributes.addFlashAttribute("errorMessage", ex.getMessage());
            return "redirect:/reservations/checkout/" + sessionId;
        } catch (UnauthorizedReservationException ex) {
            redirectAttributes.addFlashAttribute("errorMessage", "Access denied: you can't pay for someone else's reservation.");
            return "redirect:/reservations/my";
        } catch (HoldExpiredException ex) {
            redirectAttributes.addFlashAttribute("errorMessage",
                    "Your hold ran out before the payment was settled. The payment was refunded and the seats have been released.");
            return "redirect:/sessions/" + sessionId;
        } catch (SeatConflictException ex) {
            redirectAttributes.addFlashAttribute("errorMessage", "Some of these seats can no longer be paid for.");
            return "redirect:/reservations/my";
        }
    }

    @PostMapping("/reservations/checkout/{sessionId}/remove/{reservationId}")
    public String removeSeat(
            @PathVariable Long sessionId,
            @PathVariable Long reservationId,
            @AuthenticationPrincipal AppUserDetails userDetails,
            RedirectAttributes redirectAttributes
    ) {
        try {
            reservationService.cancel(reservationId, userDetails.getId());
            redirectAttributes.addFlashAttribute("successMessage", "Seat released.");
        } catch (UnauthorizedReservationException ex) {
            redirectAttributes.addFlashAttribute("errorMessage", "Access denied: you can't change someone else's reservation.");
            return "redirect:/reservations/my";
        } catch (SeatConflictException ex) {
            redirectAttributes.addFlashAttribute("errorMessage", "That seat is no longer on hold.");
        }
        return "redirect:/reservations/checkout/" + sessionId;
    }

    @PostMapping("/reservations/checkout/{sessionId}/release")
    public String releaseAll(
            @PathVariable Long sessionId,
            @RequestParam(name = "reservationId", required = false) List<Long> reservationIds,
            @AuthenticationPrincipal AppUserDetails userDetails,
            RedirectAttributes redirectAttributes
    ) {
        if (reservationIds != null && !reservationIds.isEmpty()) {
            try {
                reservationService.cancelAll(reservationIds, userDetails.getId());
                redirectAttributes.addFlashAttribute("successMessage", "Seats released. They're available to others again.");
            } catch (UnauthorizedReservationException ex) {
                redirectAttributes.addFlashAttribute("errorMessage", "Access denied: you can't change someone else's reservation.");
                return "redirect:/reservations/my";
            } catch (SeatConflictException ex) {
                redirectAttributes.addFlashAttribute("errorMessage", "Some of those seats were no longer on hold.");
            }
        }
        return "redirect:/sessions/" + sessionId;
    }
}
