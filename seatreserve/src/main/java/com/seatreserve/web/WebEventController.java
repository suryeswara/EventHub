package com.seatreserve.web;

import com.seatreserve.common.UnauthorizedOrganizerException;
import com.seatreserve.event.EventCatalogService;
import com.seatreserve.event.EventCatalogService.EventCard;
import com.seatreserve.event.EventDtos.CreateEventRequest;
import com.seatreserve.event.EventDtos.EventResponse;
import com.seatreserve.event.EventService;
import com.seatreserve.event.OrganizerService;
import com.seatreserve.registration.RegistrationService;
import com.seatreserve.security.AppUserDetails;
import com.seatreserve.session.SessionDtos.CreateSessionRequest;
import com.seatreserve.session.SessionDtos.SessionResponse;
import com.seatreserve.session.SessionService;
import com.seatreserve.user.User;
import com.seatreserve.web.WebForms.CreateEventForm;
import com.seatreserve.web.WebForms.CreateSessionForm;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Controller
@RequiredArgsConstructor
@Slf4j
public class WebEventController {

    private final EventService eventService;
    private final EventCatalogService catalogService;
    private final SessionService sessionService;
    private final RegistrationService registrationService;
    private final OrganizerService organizerService;
    private final ViewFormatter fmt;

    @GetMapping("/")
    public String index() {
        return "redirect:/events";
    }

    @GetMapping("/events")
    public String listEvents(
            @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "upcoming") String when,
            @AuthenticationPrincipal AppUserDetails userDetails,
            Model model
    ) {
        Instant now = Instant.now();
        boolean showPast = "past".equalsIgnoreCase(when);
        String needle = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);

        List<EventCard> all = catalogService.listAll(userDetails != null ? userDetails.getId() : null);
        long upcomingCount = all.stream().filter(c -> !c.startTime().isBefore(now)).count();

        List<EventCard> cards = new ArrayList<>(all.stream()
                .filter(c -> showPast == c.startTime().isBefore(now))
                .filter(c -> needle.isEmpty()
                        || c.name().toLowerCase(Locale.ROOT).contains(needle)
                        || c.venue().toLowerCase(Locale.ROOT).contains(needle))
                .toList());
        if (showPast) {
            Collections.reverse(cards);
        }

        model.addAttribute("events", cards);
        model.addAttribute("q", q == null ? "" : q.trim());
        model.addAttribute("when", showPast ? "past" : "upcoming");
        model.addAttribute("upcomingCount", upcomingCount);
        model.addAttribute("pastCount", all.size() - upcomingCount);
        return "events/list";
    }

    @GetMapping("/events/{id}")
    public String eventDetail(
            @PathVariable Long id,
            @AuthenticationPrincipal AppUserDetails userDetails,
            Model model
    ) {
        EventResponse event = eventService.getEvent(id);
        List<SessionResponse> sessions = sessionService.listSessionsForEvent(id).stream()
                .sorted(Comparator.comparing(SessionResponse::startTime))
                .toList();

        Map<String, List<SessionResponse>> scheduleByDay = new LinkedHashMap<>();
        for (SessionResponse s : sessions) {
            scheduleByDay.computeIfAbsent(fmt.date(s.startTime()), k -> new ArrayList<>()).add(s);
        }

        boolean isRegistered = userDetails != null && registrationService.isRegistered(id, userDetails.getId());

        model.addAttribute("event", event);
        model.addAttribute("sessions", sessions);
        model.addAttribute("scheduleByDay", scheduleByDay);
        model.addAttribute("totalSeats", sessions.stream().mapToLong(SessionResponse::totalSeats).sum());
        model.addAttribute("availableSeats", sessions.stream().mapToLong(SessionResponse::availableSeats).sum());
        model.addAttribute("isRegistered", isRegistered);
        model.addAttribute("isOwner", isOwner(userDetails, event));
        return "events/detail";
    }

    @PostMapping("/events/{id}/register")
    public String registerForEvent(
            @PathVariable Long id,
            @AuthenticationPrincipal AppUserDetails userDetails,
            RedirectAttributes redirectAttributes
    ) {
        registrationService.registerForEvent(id, userDetails.getId());
        redirectAttributes.addFlashAttribute("successMessage",
                "You're registered. Pick a session below to choose your seat.");
        return "redirect:/events/" + id;
    }

    @GetMapping("/organizer/events")
    public String organizerEvents(@AuthenticationPrincipal AppUserDetails userDetails, Model model) {
        List<EventCard> events = catalogService.listOwnedBy(userDetails.getId());
        model.addAttribute("events", events);
        model.addAttribute("stats", organizerService.statsFor(events.stream().map(EventCard::id).toList()));
        return "organizer/dashboard";
    }

    @GetMapping("/organizer/events/new")
    public String newEventForm(Model model) {
        if (!model.containsAttribute("form")) {
            LocalDateTime start = fmt.nowLocal().plusDays(30).withHour(9).withMinute(0).withSecond(0).withNano(0);
            model.addAttribute("form", new CreateEventForm("", "", start));
        }
        return "organizer/create-event";
    }

    @PostMapping("/organizer/events")
    public String handleCreateEvent(
            @AuthenticationPrincipal AppUserDetails userDetails,
            @Valid @ModelAttribute("form") CreateEventForm form,
            BindingResult bindingResult,
            RedirectAttributes redirectAttributes
    ) {
        Instant start = form.startTime() != null ? fmt.toInstant(form.startTime()) : null;
        if (start != null && !start.isAfter(Instant.now())) {
            bindingResult.rejectValue("startTime", "past", "Start time must be in the future");
        }
        if (bindingResult.hasErrors()) {
            return "organizer/create-event";
        }

        EventResponse created = eventService.createEvent(
                new CreateEventRequest(form.name().trim(), form.venue().trim(), start),
                userDetails.getId());
        redirectAttributes.addFlashAttribute("successMessage",
                "Event created. Add its sessions next.");
        return "redirect:/events/" + created.id();
    }

    @GetMapping("/events/{id}/sessions/new")
    public String newSessionForm(
            @PathVariable Long id,
            @AuthenticationPrincipal AppUserDetails userDetails,
            Model model,
            RedirectAttributes redirectAttributes
    ) {
        EventResponse event = eventService.getEvent(id);
        if (!isOwner(userDetails, event)) {
            redirectAttributes.addFlashAttribute("errorMessage", "Only the organizer of this event can add sessions.");
            return "redirect:/events/" + id;
        }
        model.addAttribute("event", event);
        if (!model.containsAttribute("form")) {
            LocalDateTime start = LocalDateTime.ofInstant(event.startTime(), fmt.zone());
            model.addAttribute("form", new CreateSessionForm("", "", start, start.plusMinutes(90), 30, new BigDecimal("49.00")));
        }
        return "organizer/create-session";
    }

    @PostMapping("/events/{id}/sessions")
    public String handleCreateSession(
            @PathVariable Long id,
            @AuthenticationPrincipal AppUserDetails userDetails,
            @Valid @ModelAttribute("form") CreateSessionForm form,
            BindingResult bindingResult,
            Model model,
            RedirectAttributes redirectAttributes
    ) {
        EventResponse event = eventService.getEvent(id);
        if (!isOwner(userDetails, event)) {
            redirectAttributes.addFlashAttribute("errorMessage", "Only the organizer of this event can add sessions.");
            return "redirect:/events/" + id;
        }
        model.addAttribute("event", event);

        if (form.startTime() != null && form.endTime() != null && !form.endTime().isAfter(form.startTime())) {
            bindingResult.rejectValue("endTime", "range", "End time must be after the start time");
        }
        if (bindingResult.hasErrors()) {
            return "organizer/create-session";
        }

        try {
            CreateSessionRequest request = new CreateSessionRequest(
                    form.title().trim(),
                    form.description(),
                    fmt.toInstant(form.startTime()),
                    fmt.toInstant(form.endTime()),
                    form.capacity(),
                    form.price() != null ? form.price() : BigDecimal.ZERO
            );
            sessionService.createSession(id, request, userDetails.getId());
        } catch (UnauthorizedOrganizerException ex) {
            redirectAttributes.addFlashAttribute("errorMessage", "Only the organizer of this event can add sessions.");
            return "redirect:/events/" + id;
        } catch (IllegalArgumentException ex) {
            bindingResult.reject("invalid", ex.getMessage());
            return "organizer/create-session";
        }

        redirectAttributes.addFlashAttribute("successMessage",
                "Session added. Generate its seats so attendees can book.");
        return "redirect:/events/" + id;
    }

    static boolean isOwner(AppUserDetails user, EventResponse event) {
        return user != null
                && user.getRole() == User.Role.ORGANIZER
                && event.organizerId() != null
                && event.organizerId().equals(user.getId());
    }
}
