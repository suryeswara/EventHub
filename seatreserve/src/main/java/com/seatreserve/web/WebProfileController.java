package com.seatreserve.web;

import com.seatreserve.event.EventCatalogService;
import com.seatreserve.event.EventCatalogService.EventCard;
import com.seatreserve.event.OrganizerService;
import com.seatreserve.event.OrganizerService.EventStats;
import com.seatreserve.registration.AttendeeRegistrationRepository;
import com.seatreserve.reservation.Reservation;
import com.seatreserve.reservation.ReservationRepository;
import com.seatreserve.security.AppUserDetails;
import com.seatreserve.user.ProfileService;
import com.seatreserve.user.User;
import com.seatreserve.web.WebForms.PasswordForm;
import com.seatreserve.web.WebForms.ProfileForm;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Profile page for customers and organizers: details, a few account figures, and password change. */
@Controller
@RequiredArgsConstructor
public class WebProfileController {

    public record Stat(String label, String value) {}

    private final ProfileService profileService;
    private final EventCatalogService catalogService;
    private final OrganizerService organizerService;
    private final AttendeeRegistrationRepository registrationRepository;
    private final ReservationRepository reservationRepository;
    private final ViewFormatter fmt;

    @GetMapping("/profile")
    public String profile(@AuthenticationPrincipal AppUserDetails userDetails, Model model) {
        User user = profileService.get(userDetails.getId());
        if (!model.containsAttribute("profileForm")) {
            model.addAttribute("profileForm",
                    new ProfileForm(user.getFullName(), user.getPhone(), user.getOrganization(), user.getAbout()));
        }
        if (!model.containsAttribute("passwordForm")) {
            model.addAttribute("passwordForm", new PasswordForm("", "", ""));
        }
        fill(model, user);
        return "profile/profile";
    }

    @PostMapping("/profile")
    public String update(
            @AuthenticationPrincipal AppUserDetails userDetails,
            @Valid @ModelAttribute("profileForm") ProfileForm form,
            BindingResult bindingResult,
            Model model,
            RedirectAttributes redirectAttributes
    ) {
        if (bindingResult.hasErrors()) {
            model.addAttribute("passwordForm", new PasswordForm("", "", ""));
            fill(model, profileService.get(userDetails.getId()));
            return "profile/profile";
        }
        profileService.update(userDetails.getId(), form.fullName(), form.phone(), form.organization(), form.about());
        redirectAttributes.addFlashAttribute("successMessage", "Profile saved.");
        return "redirect:/profile";
    }

    @PostMapping("/profile/password")
    public String changePassword(
            @AuthenticationPrincipal AppUserDetails userDetails,
            @Valid @ModelAttribute("passwordForm") PasswordForm form,
            BindingResult bindingResult,
            Model model,
            RedirectAttributes redirectAttributes
    ) {
        if (!bindingResult.hasErrors() && !form.newPassword().equals(form.confirmPassword())) {
            bindingResult.rejectValue("confirmPassword", "mismatch", "The two passwords don't match");
        }
        if (!bindingResult.hasErrors()) {
            try {
                profileService.changePassword(userDetails.getId(), form.currentPassword(), form.newPassword());
                redirectAttributes.addFlashAttribute("successMessage", "Password changed.");
                return "redirect:/profile";
            } catch (IllegalArgumentException ex) {
                bindingResult.rejectValue("currentPassword", "wrong", ex.getMessage());
            }
        }
        User user = profileService.get(userDetails.getId());
        model.addAttribute("profileForm",
                new ProfileForm(user.getFullName(), user.getPhone(), user.getOrganization(), user.getAbout()));
        fill(model, user);
        return "profile/profile";
    }

    private void fill(Model model, User user) {
        model.addAttribute("account", user);
        model.addAttribute("initials", initials(user));
        model.addAttribute("isOrganizer", user.getRole() == User.Role.ORGANIZER);
        model.addAttribute("stats", user.getRole() == User.Role.ORGANIZER ? organizerStats(user) : customerStats(user));
    }

    private List<Stat> customerStats(User user) {
        Long id = user.getId();
        BigDecimal spent = reservationRepository.sumConfirmedSpendByUserId(id);
        return List.of(
                new Stat("Events registered", String.valueOf(registrationRepository.countByUserId(id))),
                new Stat("Tickets booked", String.valueOf(reservationRepository.countByUserIdAndStatus(id, Reservation.Status.CONFIRMED))),
                new Stat("Seats on hold", String.valueOf(reservationRepository.countByUserIdAndStatus(id, Reservation.Status.PENDING))),
                new Stat("Total spent", fmt.amount(spent)));
    }

    private List<Stat> organizerStats(User user) {
        List<EventCard> events = catalogService.listOwnedBy(user.getId());
        Map<Long, EventStats> stats = organizerService.statsFor(events.stream().map(EventCard::id).toList());
        long sessions = events.stream().mapToLong(EventCard::sessionCount).sum();
        long registrations = events.stream().mapToLong(EventCard::registrations).sum();
        long booked = stats.values().stream().mapToLong(EventStats::bookedSeats).sum();
        BigDecimal revenue = stats.values().stream().map(EventStats::revenue).reduce(BigDecimal.ZERO, BigDecimal::add);

        List<Stat> result = new ArrayList<>();
        result.add(new Stat("Events", String.valueOf(events.size())));
        result.add(new Stat("Sessions", String.valueOf(sessions)));
        result.add(new Stat("Registrations", String.valueOf(registrations)));
        result.add(new Stat("Seats booked", String.valueOf(booked)));
        result.add(new Stat("Revenue", fmt.amount(revenue)));
        return result;
    }

    private static String initials(User user) {
        String source = user.getFullName() != null && !user.getFullName().isBlank()
                ? user.getFullName().trim()
                : user.getEmail().substring(0, user.getEmail().indexOf('@') > 0 ? user.getEmail().indexOf('@') : user.getEmail().length());
        String[] parts = source.split("[\\s._-]+");
        String first = parts[0].isEmpty() ? "?" : parts[0].substring(0, 1);
        String second = parts.length > 1 && !parts[1].isEmpty() ? parts[1].substring(0, 1) : "";
        return (first + second).toUpperCase();
    }
}
