package com.seatreserve.web;

import com.seatreserve.common.UnauthorizedOrganizerException;
import com.seatreserve.event.EventDeletionService;
import com.seatreserve.event.OrganizerService;
import com.seatreserve.security.AppUserDetails;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/** Organizer-only pages for one event: who has booked, and deleting it. */
@Controller
@RequiredArgsConstructor
public class WebOrganizerController {

    private static final String NOT_YOURS = "Only the organizer of this event can do that.";

    private final OrganizerService organizerService;
    private final EventDeletionService eventDeletionService;

    @GetMapping("/organizer/events/{id}/bookings")
    public String bookings(
            @PathVariable Long id,
            @AuthenticationPrincipal AppUserDetails userDetails,
            Model model,
            RedirectAttributes redirectAttributes
    ) {
        try {
            model.addAttribute("bookings", organizerService.bookingsFor(id, userDetails.getId()));
        } catch (UnauthorizedOrganizerException ex) {
            redirectAttributes.addFlashAttribute("errorMessage", NOT_YOURS);
            return "redirect:/organizer/events";
        }
        return "organizer/bookings";
    }

    @GetMapping("/organizer/events/{id}/delete")
    public String confirmDelete(
            @PathVariable Long id,
            @AuthenticationPrincipal AppUserDetails userDetails,
            Model model,
            RedirectAttributes redirectAttributes
    ) {
        try {
            model.addAttribute("impact", eventDeletionService.previewDeletion(id, userDetails.getId()));
        } catch (UnauthorizedOrganizerException ex) {
            redirectAttributes.addFlashAttribute("errorMessage", NOT_YOURS);
            return "redirect:/organizer/events";
        }
        return "organizer/delete-event";
    }

    @PostMapping("/organizer/events/{id}/delete")
    public String delete(
            @PathVariable Long id,
            @AuthenticationPrincipal AppUserDetails userDetails,
            RedirectAttributes redirectAttributes
    ) {
        try {
            eventDeletionService.deleteEvent(id, userDetails.getId());
            redirectAttributes.addFlashAttribute("successMessage", "The event and everything under it were deleted.");
        } catch (UnauthorizedOrganizerException ex) {
            redirectAttributes.addFlashAttribute("errorMessage", NOT_YOURS);
        }
        return "redirect:/organizer/events";
    }
}
