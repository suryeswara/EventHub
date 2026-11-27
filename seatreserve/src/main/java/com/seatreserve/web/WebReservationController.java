package com.seatreserve.web;

import com.seatreserve.common.HoldExpiredException;
import com.seatreserve.common.NotRegisteredException;
import com.seatreserve.common.SeatConflictException;
import com.seatreserve.common.UnauthorizedReservationException;
import com.seatreserve.payment.Payment;
import com.seatreserve.payment.PaymentDtos;
import com.seatreserve.payment.PaymentService;
import com.seatreserve.reservation.Reservation;
import com.seatreserve.reservation.ReservationRepository;
import com.seatreserve.reservation.ReservationService;
import com.seatreserve.seat.SeatRepository;
import com.seatreserve.security.AppUserDetails;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;

@Controller
@RequiredArgsConstructor
@Slf4j
public class WebReservationController {

    private final ReservationService reservationService;
    private final ReservationRepository reservationRepository;
    private final SeatRepository seatRepository;
    private final PaymentService paymentService;

    @PostMapping("/events/{eventId}/seats/{seatId}/hold")
    public String holdSeat(
            @PathVariable Long eventId,
            @PathVariable Long seatId,
            @AuthenticationPrincipal AppUserDetails userDetails,
            RedirectAttributes redirectAttributes
    ) {
        try {
            Reservation reservation = reservationService.holdSeat(seatId, userDetails.getId());
            redirectAttributes.addFlashAttribute("successMessage",
                    "Seat held. Pay before the timer runs out to keep it.");
            return "redirect:/reservations/" + reservation.getId() + "/confirm";
        } catch (SeatConflictException ex) {
            log.info("Seat hold conflict for user {} on seat {}", userDetails.getId(), seatId);
            redirectAttributes.addFlashAttribute("errorMessage",
                    "Someone else just took that seat. Please pick another one.");
            return seatRepository.findSessionIdBySeatId(seatId)
                    .map(sessionId -> "redirect:/sessions/" + sessionId)
                    .orElse("redirect:/events/" + eventId);
        } catch (NotRegisteredException ex) {
            redirectAttributes.addFlashAttribute("errorMessage",
                    "Register for this event before choosing a seat.");
            return "redirect:/events/" + eventId;
        }
    }

    @GetMapping("/reservations/{id}/confirm")
    public String confirmReservationPage(
            @PathVariable Long id,
            @AuthenticationPrincipal AppUserDetails userDetails,
            Model model,
            RedirectAttributes redirectAttributes
    ) {
        Reservation reservation = reservationRepository.findByIdWithDetails(id)
                .orElseThrow(() -> new NoSuchElementException("Reservation not found: " + id));

        if (reservation.getUser() != null && !reservation.getUser().getId().equals(userDetails.getId())) {
            log.warn("Access denied: user {} tried to view reservation {} owned by {}",
                    userDetails.getId(), id, reservation.getUser().getId());
            redirectAttributes.addFlashAttribute("errorMessage", "Access denied: you can only view your own reservations.");
            return "redirect:/reservations/my";
        }

        boolean expired = reservation.getStatus() == Reservation.Status.PENDING
                && !reservation.getExpiresAt().isAfter(Instant.now());

        model.addAttribute("reservation", reservation);
        model.addAttribute("expired", expired);
        return "reservations/confirm";
    }

    @PostMapping("/reservations/{id}/confirm")
    public String handleConfirmReservation(
            @PathVariable Long id,
            @AuthenticationPrincipal AppUserDetails userDetails,
            RedirectAttributes redirectAttributes
    ) {
        try {
            String clientKey = "web-" + id + "-" + UUID.randomUUID();
            PaymentDtos.PaymentResponse payment = paymentService.initiatePayment(id, userDetails.getId(), clientKey);

            if (payment.status() == Payment.Status.SUCCEEDED) {
                log.info("Web payment succeeded: reservation={}, user={}", id, userDetails.getId());
                redirectAttributes.addFlashAttribute("successMessage",
                        "Payment received. Your ticket is confirmed.");
                return "redirect:/reservations/my";
            }
            log.warn("Web payment declined: reservation={}, user={}", id, userDetails.getId());
            redirectAttributes.addFlashAttribute("errorMessage",
                    "The payment was declined. Your seat is still on hold, so you can try again before the timer runs out.");
            return "redirect:/reservations/" + id + "/confirm";
        } catch (UnauthorizedReservationException ex) {
            log.warn("Web payment rejected: user {} is not the owner of reservation {}", userDetails.getId(), id);
            redirectAttributes.addFlashAttribute("errorMessage",
                    "Access denied: you can't pay for someone else's reservation.");
            return "redirect:/reservations/my";
        } catch (HoldExpiredException ex) {
            log.info("Web payment refused, hold expired: reservation={}", id);
            redirectAttributes.addFlashAttribute("errorMessage",
                    "Your hold ran out before payment, and the seat has been released.");
            return "redirect:/reservations/my";
        } catch (SeatConflictException ex) {
            log.info("Web payment refused, reservation {} is no longer pending: {}", id, ex.getMessage());
            redirectAttributes.addFlashAttribute("errorMessage",
                    "This reservation can no longer be paid for.");
            return "redirect:/reservations/my";
        }
    }

    @PostMapping("/reservations/{id}/cancel")
    public String handleCancelReservation(
            @PathVariable Long id,
            @AuthenticationPrincipal AppUserDetails userDetails,
            RedirectAttributes redirectAttributes
    ) {
        try {
            reservationService.cancel(id, userDetails.getId());
            redirectAttributes.addFlashAttribute("successMessage", "Hold released. The seat is available again.");
        } catch (UnauthorizedReservationException ex) {
            redirectAttributes.addFlashAttribute("errorMessage",
                    "Access denied: you can't cancel someone else's reservation.");
        } catch (SeatConflictException ex) {
            redirectAttributes.addFlashAttribute("errorMessage",
                    "Only a hold that hasn't been paid for can be released.");
        }
        return "redirect:/reservations/my";
    }

    @GetMapping("/reservations/my")
    public String myReservations(
            @AuthenticationPrincipal AppUserDetails userDetails,
            Model model
    ) {
        Instant now = Instant.now();
        List<Reservation> active = new ArrayList<>();
        List<Reservation> tickets = new ArrayList<>();
        List<Reservation> closed = new ArrayList<>();

        for (Reservation r : reservationRepository.findByUserIdWithDetails(userDetails.getId())) {
            switch (r.getStatus()) {
                case CONFIRMED -> tickets.add(r);
                case PENDING -> {
                    if (r.getExpiresAt().isAfter(now)) {
                        active.add(r);
                    } else {
                        closed.add(r);
                    }
                }
                default -> closed.add(r);
            }
        }

        model.addAttribute("activeHolds", ReservationGroup.of(active));
        model.addAttribute("tickets", ReservationGroup.of(tickets));
        model.addAttribute("closed", closed);
        return "reservations/my";
    }
}
