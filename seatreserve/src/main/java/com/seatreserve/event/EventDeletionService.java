package com.seatreserve.event;

import com.seatreserve.common.UnauthorizedOrganizerException;
import com.seatreserve.notification.Notification;
import com.seatreserve.payment.GatewayOrderRepository;
import com.seatreserve.notification.NotificationRepository;
import com.seatreserve.registration.AttendeeRegistrationRepository;
import com.seatreserve.reservation.ReservationRepository;
import com.seatreserve.seat.Seat;
import com.seatreserve.seat.SeatRepository;
import com.seatreserve.session.SessionRepository;
import com.seatreserve.user.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;

/**
 * Removes events together with everything under them (sessions, seats, registrations,
 * reservations and payments). Used by the organizer's Delete action and by the scheduled
 * cleanup of finished events.
 *
 * The database already cascades from event to sessions, seats and registrations, and from
 * reservation to payment. Reservations point at seats without a cascade, so they are
 * removed first.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class EventDeletionService {

    private final EventRepository eventRepository;
    private final SessionRepository sessionRepository;
    private final SeatRepository seatRepository;
    private final ReservationRepository reservationRepository;
    private final AttendeeRegistrationRepository registrationRepository;
    private final NotificationRepository notificationRepository;
    private final UserRepository userRepository;
    private final GatewayOrderRepository gatewayOrderRepository;

    /** What deleting an event would remove, shown on the confirmation page. */
    public record DeletionImpact(
            Long eventId,
            String eventName,
            long sessions,
            long registrations,
            long bookedSeats,
            long heldSeats,
            boolean finished
    ) {}

    @Transactional(readOnly = true)
    public DeletionImpact previewDeletion(Long eventId, Long organizerId) {
        Event event = loadOwned(eventId, organizerId);
        List<Long> ids = List.of(eventId);
        return new DeletionImpact(
                eventId,
                event.getName(),
                sessionRepository.countByEventId(eventId),
                registrationRepository.countByEventId(eventId),
                countFor(seatRepository.countByStatusAndEventIds(ids, Seat.SeatStatus.BOOKED), eventId),
                countFor(seatRepository.countByStatusAndEventIds(ids, Seat.SeatStatus.HELD), eventId),
                hasFinished(event, Instant.now())
        );
    }

    /**
     * Deletes an event on behalf of its organizer. If the event has not finished yet, every
     * registered customer gets a notification that it was cancelled.
     */
    @Transactional
    public void deleteEvent(Long eventId, Long organizerId) {
        Event event = loadOwned(eventId, organizerId);
        String name = event.getName();
        if (!hasFinished(event, Instant.now())) {
            notifyCustomers(eventId, name);
        }
        removeWithChildren(eventId);
        log.info("Event deleted by organizer: eventId={}, name={}, organizerId={}", eventId, name, organizerId);
    }

    /** Deletes every event whose last session (or start time, if it has none) ended before the cutoff. */
    @Transactional
    public int deleteFinishedEvents(Instant cutoff) {
        List<Event> started = eventRepository.findByStartTimeBefore(cutoff);
        if (started.isEmpty()) {
            return 0;
        }
        List<Long> ids = started.stream().map(Event::getId).toList();
        Map<Long, Instant> lastSessionEnd = new HashMap<>();
        for (Object[] row : sessionRepository.latestEndByEventIds(ids)) {
            lastSessionEnd.put((Long) row[0], (Instant) row[1]);
        }

        int deleted = 0;
        for (Event event : started) {
            Instant end = endOf(event, lastSessionEnd.get(event.getId()));
            if (end.isBefore(cutoff)) {
                removeWithChildren(event.getId());
                log.info("Finished event removed: eventId={}, name={}, ended={}", event.getId(), event.getName(), end);
                deleted++;
            }
        }
        return deleted;
    }

    private Event loadOwned(Long eventId, Long organizerId) {
        Event event = eventRepository.findById(eventId)
                .orElseThrow(() -> new NoSuchElementException("Event not found: " + eventId));
        if (event.getOrganizer() == null || !event.getOrganizer().getId().equals(organizerId)) {
            log.warn("Event delete denied: user {} is not the organizer of event {}", organizerId, eventId);
            throw new UnauthorizedOrganizerException(
                    "User " + organizerId + " is not the organizer of event " + eventId);
        }
        return event;
    }

    private boolean hasFinished(Event event, Instant now) {
        Instant lastEnd = null;
        for (Object[] row : sessionRepository.latestEndByEventIds(List.of(event.getId()))) {
            lastEnd = (Instant) row[1];
        }
        return endOf(event, lastEnd).isBefore(now);
    }

    private static Instant endOf(Event event, Instant lastSessionEnd) {
        if (lastSessionEnd != null && lastSessionEnd.isAfter(event.getStartTime())) {
            return lastSessionEnd;
        }
        return event.getStartTime();
    }

    private void notifyCustomers(Long eventId, String eventName) {
        List<Notification> notifications = registrationRepository.findUserIdsByEventId(eventId).stream()
                .map(userId -> Notification.builder()
                        .user(userRepository.getReferenceById(userId))
                        .type("EVENT_CANCELLED")
                        .message("\"" + eventName + "\" was cancelled by the organizer. "
                                + "Any seats you held or booked for it have been released.")
                        .build())
                .toList();
        notificationRepository.saveAll(notifications);
    }

    private void removeWithChildren(Long eventId) {
        gatewayOrderRepository.deleteAllByEventId(eventId);
        reservationRepository.deleteAllByEventId(eventId);
        eventRepository.deleteById(eventId);
    }

    private static long countFor(List<Object[]> rows, Long eventId) {
        for (Object[] row : rows) {
            if (eventId.equals(row[0])) {
                return ((Number) row[1]).longValue();
            }
        }
        return 0L;
    }
}
