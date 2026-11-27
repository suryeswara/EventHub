package com.seatreserve.web;

import com.seatreserve.notification.Notification;
import com.seatreserve.notification.NotificationRepository;
import com.seatreserve.security.AppUserDetails;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseBody;

import java.util.List;
import java.util.Map;

@Controller
@RequestMapping("/notifications")
@RequiredArgsConstructor
public class WebNotificationController {

    private final NotificationRepository notificationRepository;

    /**
     * Opening the page counts as reading what is on it: everything unread is marked read,
     * and the header badge on this very response already shows the new count. The items
     * that were unread when the page was opened are still highlighted as new.
     */
    @GetMapping
    public String listNotifications(@AuthenticationPrincipal AppUserDetails userDetails, Model model) {
        List<Notification> notifications = notificationRepository.findByUserIdOrderByCreatedAtDesc(userDetails.getId());
        long newCount = notifications.stream().filter(n -> !n.isRead()).count();
        if (newCount > 0) {
            notificationRepository.markAllReadByUserId(userDetails.getId());
        }

        model.addAttribute("notifications", notifications);
        model.addAttribute("newCount", newCount);
        // Overrides the value NotificationControllerAdvice computed before the read happened.
        model.addAttribute("unreadNotificationCount", 0L);
        return "notifications/list";
    }

    /** Polled by the header badge so the count stays current without a page reload. */
    @GetMapping("/unread-count")
    @ResponseBody
    public Map<String, Long> unreadCount(@AuthenticationPrincipal AppUserDetails userDetails) {
        return Map.of("count", notificationRepository.countByUserIdAndReadFalse(userDetails.getId()));
    }
}
