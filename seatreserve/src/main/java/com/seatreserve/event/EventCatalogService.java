package com.seatreserve.event;

import com.seatreserve.registration.AttendeeRegistrationRepository;
import com.seatreserve.seat.Seat;
import com.seatreserve.seat.SeatRepository;
import com.seatreserve.session.SessionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Read model for the event list and the organizer dashboard. It adds session,
 * seat and registration totals to each event using one grouped query per figure,
 * so the number of queries does not grow with the number of events.
 */
@Service
@RequiredArgsConstructor
public class EventCatalogService {

    private final EventRepository eventRepository;
    private final SessionRepository sessionRepository;
    private final SeatRepository seatRepository;
    private final AttendeeRegistrationRepository registrationRepository;

    public record EventCard(
            Long id,
            Long organizerId,
            String name,
            String venue,
            Instant startTime,
            long sessionCount,
            BigDecimal minPrice,
            long totalSeats,
            long availableSeats,
            long registrations,
            boolean registered
    ) {
        public boolean soldOut() {
            return totalSeats > 0 && availableSeats == 0;
        }

        public long bookedOrHeldSeats() {
            return totalSeats - availableSeats;
        }
    }

    /** Every event, soonest first. {@code viewerId} may be null for anonymous visitors. */
    @Transactional(readOnly = true)
    public List<EventCard> listAll(Long viewerId) {
        return build(eventRepository.findAll(Sort.by("startTime")), viewerId);
    }

    @Transactional(readOnly = true)
    public List<EventCard> listOwnedBy(Long organizerId) {
        return build(eventRepository.findByOrganizerIdOrderByStartTimeAsc(organizerId), organizerId);
    }

    private List<EventCard> build(List<Event> events, Long viewerId) {
        if (events.isEmpty()) {
            return List.of();
        }
        List<Long> ids = events.stream().map(Event::getId).toList();

        Map<Long, Long> sessionCounts = new HashMap<>();
        Map<Long, BigDecimal> minPrices = new HashMap<>();
        for (Object[] row : sessionRepository.summarizeByEventIds(ids)) {
            Long eventId = (Long) row[0];
            sessionCounts.put(eventId, ((Number) row[1]).longValue());
            minPrices.put(eventId, (BigDecimal) row[2]);
        }
        Map<Long, Long> totalSeats = toCountMap(seatRepository.countTotalByEventIds(ids));
        Map<Long, Long> availableSeats = toCountMap(
                seatRepository.countByStatusAndEventIds(ids, Seat.SeatStatus.AVAILABLE));
        Map<Long, Long> registrations = toCountMap(registrationRepository.countByEventIds(ids));
        Set<Long> registeredEventIds = viewerId == null
                ? Set.of()
                : new HashSet<>(registrationRepository.findEventIdsByUserId(viewerId));

        return events.stream()
                .map(e -> new EventCard(
                        e.getId(),
                        e.getOrganizer().getId(),
                        e.getName(),
                        e.getVenue(),
                        e.getStartTime(),
                        sessionCounts.getOrDefault(e.getId(), 0L),
                        minPrices.get(e.getId()),
                        totalSeats.getOrDefault(e.getId(), 0L),
                        availableSeats.getOrDefault(e.getId(), 0L),
                        registrations.getOrDefault(e.getId(), 0L),
                        registeredEventIds.contains(e.getId())))
                .toList();
    }

    private static Map<Long, Long> toCountMap(Collection<Object[]> rows) {
        Map<Long, Long> map = new HashMap<>();
        for (Object[] row : rows) {
            map.put((Long) row[0], ((Number) row[1]).longValue());
        }
        return map;
    }
}
