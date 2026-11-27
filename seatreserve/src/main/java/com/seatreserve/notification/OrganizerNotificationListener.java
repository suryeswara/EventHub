package com.seatreserve.notification;

import com.seatreserve.common.event.PaymentSucceededEvent;
import com.seatreserve.common.event.RegistrationCreatedEvent;
import com.seatreserve.common.event.SeatHeldEvent;
import com.seatreserve.event.Event;
import com.seatreserve.event.EventRepository;
import com.seatreserve.reservation.Reservation;
import com.seatreserve.reservation.ReservationRepository;
import com.seatreserve.user.User;
import com.seatreserve.user.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Tells an event's organizer what customers are doing: registering, asking for seats
 * (holding them) and completing a booking. The customer's own notifications come from
 * {@link NotificationListener}; this class only adds the organizer side.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class OrganizerNotificationListener {

    private final NotificationRepository notificationRepository;
    private final UserRepository userRepository;
    private final EventRepository eventRepository;
    private final ReservationRepository reservationRepository;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void onRegistration(RegistrationCreatedEvent event) {
        Event registeredFor = eventRepository.findById(event.eventId()).orElse(null);
        User customer = userRepository.findById(event.userId()).orElse(null);
        if (registeredFor == null || customer == null) {
            return;
        }
        notifyOrganizer(registeredFor.getOrganizer().getId(), "ORGANIZER_REGISTRATION",
                label(customer) + " registered for \"" + registeredFor.getName() + "\".");
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void onSeatsRequested(SeatHeldEvent event) {
        Reservation reservation = reservationRepository.findByIdWithDetails(event.reservationId()).orElse(null);
        if (reservation == null) {
            return;
        }
        var session = reservation.getSeat().getSession();
        notifyOrganizer(session.getEvent().getOrganizer().getId(), "ORGANIZER_SEAT_REQUEST",
                label(reservation.getUser()) + " requested " + event.seatLabel() + " for \""
                        + session.getTitle() + "\" in \"" + session.getEvent().getName() + "\". Waiting for payment.");
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void onBooking(PaymentSucceededEvent event) {
        Reservation reservation = reservationRepository.findByIdWithDetails(event.reservationId()).orElse(null);
        if (reservation == null) {
            return;
        }
        var session = reservation.getSeat().getSession();
        notifyOrganizer(session.getEvent().getOrganizer().getId(), "ORGANIZER_BOOKING",
                label(reservation.getUser()) + " booked " + event.seatLabel() + " for \""
                        + event.sessionTitle() + "\" in \"" + session.getEvent().getName()
                        + "\" and paid " + event.amount() + " " + event.currency() + ".");
    }

    private void notifyOrganizer(Long organizerId, String type, String message) {
        notificationRepository.save(Notification.builder()
                .user(userRepository.getReferenceById(organizerId))
                .type(type)
                .message(message)
                .build());
        log.info("Organizer notification stored: organizerId={}, type={}", organizerId, type);
    }

    private static String label(User user) {
        return user.getFullName() != null && !user.getFullName().isBlank()
                ? user.getFullName() + " (" + user.getEmail() + ")"
                : user.getEmail();
    }
}
