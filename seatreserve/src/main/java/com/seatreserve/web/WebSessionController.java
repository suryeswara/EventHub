package com.seatreserve.web;

import com.seatreserve.common.UnauthorizedOrganizerException;
import com.seatreserve.event.EventDtos.EventResponse;
import com.seatreserve.event.EventService;
import com.seatreserve.registration.RegistrationService;
import com.seatreserve.reservation.Reservation;
import com.seatreserve.reservation.ReservationRepository;
import com.seatreserve.seat.Seat;
import com.seatreserve.seat.SeatRepository;
import com.seatreserve.security.AppUserDetails;
import com.seatreserve.session.SessionDtos.GenerateSeatsRequest;
import com.seatreserve.session.SessionDtos.SectionSpec;
import com.seatreserve.session.SessionDtos.SessionResponse;
import com.seatreserve.session.SessionService;
import com.seatreserve.user.User;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Controller
@RequiredArgsConstructor
@Slf4j
public class WebSessionController {

    private static final Comparator<Seat> WITHIN_SECTION = Comparator
            .comparing(Seat::getRowLabel, WebSessionController::compareRowLabels)
            .thenComparing(Seat::getSeatNumber);

    private final SessionService sessionService;
    private final EventService eventService;
    private final SeatRepository seatRepository;
    private final ReservationRepository reservationRepository;
    private final RegistrationService registrationService;

    @Value("${reservation.max-seats-per-booking:8}")
    private int maxSeats;

    @GetMapping("/sessions/{id}")
    public String sessionSeatMap(
            @PathVariable Long id,
            @AuthenticationPrincipal AppUserDetails userDetails,
            Model model
    ) {
        SessionResponse session = sessionService.getSession(id);
        EventResponse event = eventService.getEvent(session.eventId());
        List<Seat> seats = seatRepository.findBySessionId(id);

        // Sections keep the order they were created in; rows sort numerically (1, 2, ... 10),
        // not as text (1, 10, 2).
        Map<String, List<Seat>> bySection = seats.stream()
                .sorted(Comparator.comparing(Seat::getId))
                .collect(Collectors.groupingBy(Seat::getSection, LinkedHashMap::new, Collectors.toList()));
        Map<String, Map<String, List<Seat>>> sectionMap = new LinkedHashMap<>();
        bySection.forEach((section, sectionSeats) -> {
            Map<String, List<Seat>> rows = new LinkedHashMap<>();
            sectionSeats.stream().sorted(WITHIN_SECTION)
                    .forEach(seat -> rows.computeIfAbsent(seat.getRowLabel(), k -> new ArrayList<>()).add(seat));
            sectionMap.put(section, rows);
        });

        boolean isCustomer = userDetails != null && userDetails.getRole() == User.Role.CUSTOMER;
        boolean isRegistered = userDetails != null && registrationService.isRegistered(session.eventId(), userDetails.getId());

        // The viewer's own seats: pending holds (still running) link to checkout, confirmed ones show as theirs.
        Map<Long, Long> heldByMe = new HashMap<>();
        Set<Long> bookedByMe = new HashSet<>();
        Instant now = Instant.now();
        if (isCustomer) {
            for (Reservation r : reservationRepository.findByUserAndSessionAndStatusIn(
                    userDetails.getId(), id, List.of(Reservation.Status.PENDING, Reservation.Status.CONFIRMED))) {
                if (r.getStatus() == Reservation.Status.CONFIRMED) {
                    bookedByMe.add(r.getSeat().getId());
                } else if (r.getExpiresAt().isAfter(now)) {
                    heldByMe.put(r.getSeat().getId(), r.getId());
                }
            }
        }

        model.addAttribute("eventSession", session);
        model.addAttribute("event", event);
        model.addAttribute("seats", seats);
        model.addAttribute("sectionMap", sectionMap);
        model.addAttribute("heldCount", seats.stream().filter(s -> s.getStatus() == Seat.SeatStatus.HELD).count());
        model.addAttribute("bookedCount", seats.stream().filter(s -> s.getStatus() == Seat.SeatStatus.BOOKED).count());
        model.addAttribute("heldByMe", heldByMe);
        model.addAttribute("bookedByMe", bookedByMe);
        model.addAttribute("isRegistered", isRegistered);
        model.addAttribute("canHold", isCustomer && isRegistered);
        model.addAttribute("maxSeats", maxSeats);
        model.addAttribute("isOwner", WebEventController.isOwner(userDetails, event));
        return "sessions/detail";
    }

    @GetMapping("/sessions/{id}/seats/generate")
    public String generateSeatsForm(
            @PathVariable Long id,
            @AuthenticationPrincipal AppUserDetails userDetails,
            Model model,
            RedirectAttributes redirectAttributes
    ) {
        SessionResponse session = sessionService.getSession(id);
        EventResponse event = eventService.getEvent(session.eventId());
        if (!WebEventController.isOwner(userDetails, event)) {
            redirectAttributes.addFlashAttribute("errorMessage", "Only the organizer of this event can generate seats.");
            return "redirect:/sessions/" + id;
        }
        if (session.seatsGenerated()) {
            redirectAttributes.addFlashAttribute("infoMessage", "This session already has its seats.");
            return "redirect:/sessions/" + id;
        }
        model.addAttribute("eventSession", session);
        model.addAttribute("event", event);
        return "organizer/generate-seats";
    }

    @PostMapping("/sessions/{id}/seats/generate")
    public String handleGenerateSeats(
            @PathVariable Long id,
            @RequestParam List<String> section,
            @RequestParam List<Integer> rows,
            @RequestParam List<Integer> seatsPerRow,
            @AuthenticationPrincipal AppUserDetails userDetails,
            RedirectAttributes redirectAttributes
    ) {
        String backToForm = "redirect:/sessions/" + id + "/seats/generate";

        if (section.size() != rows.size() || section.size() != seatsPerRow.size()) {
            redirectAttributes.addFlashAttribute("errorMessage", "Every section needs a name, a row count and a seats-per-row count.");
            return backToForm;
        }

        List<SectionSpec> specs = new ArrayList<>();
        Set<String> names = new LinkedHashSet<>();
        for (int i = 0; i < section.size(); i++) {
            String name = section.get(i) == null ? "" : section.get(i).trim();
            if (name.isEmpty() || rows.get(i) == null || rows.get(i) < 1 || seatsPerRow.get(i) == null || seatsPerRow.get(i) < 1) {
                redirectAttributes.addFlashAttribute("errorMessage", "Every section needs a name and at least one row and one seat per row.");
                return backToForm;
            }
            if (!names.add(name)) {
                redirectAttributes.addFlashAttribute("errorMessage", "Section names must be different from each other: \"" + name + "\" is used twice.");
                return backToForm;
            }
            specs.add(new SectionSpec(name, rows.get(i), seatsPerRow.get(i)));
        }

        try {
            var result = sessionService.generateSeats(id, new GenerateSeatsRequest(specs), userDetails.getId());
            redirectAttributes.addFlashAttribute("successMessage",
                    result.totalSeatsGenerated() + " seats created. The session is open for booking.");
            return "redirect:/sessions/" + id;
        } catch (UnauthorizedOrganizerException ex) {
            redirectAttributes.addFlashAttribute("errorMessage", "Only the organizer of this event can generate seats.");
            return "redirect:/sessions/" + id;
        } catch (IllegalStateException ex) {
            redirectAttributes.addFlashAttribute("infoMessage", "This session already has its seats.");
            return "redirect:/sessions/" + id;
        } catch (IllegalArgumentException ex) {
            redirectAttributes.addFlashAttribute("errorMessage", ex.getMessage());
            return backToForm;
        }
    }

    private static int compareRowLabels(String a, String b) {
        boolean aNumeric = !a.isEmpty() && a.chars().allMatch(Character::isDigit);
        boolean bNumeric = !b.isEmpty() && b.chars().allMatch(Character::isDigit);
        if (aNumeric && bNumeric) {
            return Long.compare(Long.parseLong(a), Long.parseLong(b));
        }
        if (aNumeric != bNumeric) {
            return aNumeric ? -1 : 1;
        }
        return a.compareTo(b);
    }
}
