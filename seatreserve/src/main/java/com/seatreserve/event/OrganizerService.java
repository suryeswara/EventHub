package com.seatreserve.event;

import com.seatreserve.common.UnauthorizedOrganizerException;
import com.seatreserve.registration.AttendeeRegistration;
import com.seatreserve.registration.AttendeeRegistrationRepository;
import com.seatreserve.reservation.Reservation;
import com.seatreserve.reservation.ReservationRepository;
import com.seatreserve.seat.Seat;
import com.seatreserve.seat.SeatRepository;
import com.seatreserve.user.User;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;

/** Read-only views for organizers: sales figures per event and who has booked what. */
@Service
@RequiredArgsConstructor
public class OrganizerService {

    private final EventRepository eventRepository;
    private final SeatRepository seatRepository;
    private final ReservationRepository reservationRepository;
    private final AttendeeRegistrationRepository registrationRepository;

    public record EventStats(long bookedSeats, long heldSeats, BigDecimal revenue) {
        public static final EventStats EMPTY = new EventStats(0, 0, BigDecimal.ZERO);
    }

    public record AttendeeRow(
            Long userId,
            String name,
            String email,
            String phone,
            Instant registeredAt,
            List<String> bookedSeats,
            long heldSeats,
            BigDecimal paid
    ) {}

    public record EventBookings(
            Long eventId,
            String eventName,
            String venue,
            Instant startTime,
            long registrations,
            long bookedSeats,
            long heldSeats,
            BigDecimal revenue,
            List<AttendeeRow> attendees
    ) {}

    /** Booked seats, held seats and revenue for each event. Revenue is the session price of every booked seat. */
    @Transactional(readOnly = true)
    public Map<Long, EventStats> statsFor(Collection<Long> eventIds) {
        Map<Long, EventStats> stats = new HashMap<>();
        if (eventIds.isEmpty()) {
            return stats;
        }
        Map<Long, Long> booked = counts(seatRepository.countByStatusAndEventIds(eventIds, Seat.SeatStatus.BOOKED));
        Map<Long, Long> held = counts(seatRepository.countByStatusAndEventIds(eventIds, Seat.SeatStatus.HELD));
        Map<Long, BigDecimal> revenue = new HashMap<>();
        for (Object[] row : seatRepository.sumPriceByStatusAndEventIds(eventIds, Seat.SeatStatus.BOOKED)) {
            revenue.put((Long) row[0], row[1] == null ? BigDecimal.ZERO : (BigDecimal) row[1]);
        }
        for (Long id : eventIds) {
            stats.put(id, new EventStats(
                    booked.getOrDefault(id, 0L),
                    held.getOrDefault(id, 0L),
                    revenue.getOrDefault(id, BigDecimal.ZERO)));
        }
        return stats;
    }

    /** The people registered for an event, with the seats each has booked or is holding. */
    @Transactional(readOnly = true)
    public EventBookings bookingsFor(Long eventId, Long organizerId) {
        Event event = eventRepository.findById(eventId)
                .orElseThrow(() -> new NoSuchElementException("Event not found: " + eventId));
        if (event.getOrganizer() == null || !event.getOrganizer().getId().equals(organizerId)) {
            throw new UnauthorizedOrganizerException(
                    "User " + organizerId + " is not the organizer of event " + eventId);
        }

        List<AttendeeRegistration> registrations = registrationRepository.findByEventIdWithUser(eventId);
        List<Reservation> reservations = reservationRepository.findByEventIdAndStatusIn(
                eventId, List.of(Reservation.Status.PENDING, Reservation.Status.CONFIRMED));
        Instant now = Instant.now();

        Map<Long, List<String>> bookedByUser = new LinkedHashMap<>();
        Map<Long, Long> heldByUser = new HashMap<>();
        Map<Long, BigDecimal> paidByUser = new HashMap<>();
        long bookedTotal = 0;
        long heldTotal = 0;
        BigDecimal revenue = BigDecimal.ZERO;

        for (Reservation r : reservations) {
            Long userId = r.getUser().getId();
            Seat seat = r.getSeat();
            if (r.getStatus() == Reservation.Status.CONFIRMED) {
                BigDecimal price = seat.getSession().getPrice() != null ? seat.getSession().getPrice() : BigDecimal.ZERO;
                bookedByUser.computeIfAbsent(userId, k -> new ArrayList<>())
                        .add(seat.getSession().getTitle() + " · " + seat.getSection() + "-" + seat.getRowLabel() + "-" + seat.getSeatNumber());
                paidByUser.merge(userId, price, BigDecimal::add);
                bookedTotal++;
                revenue = revenue.add(price);
            } else if (r.getExpiresAt().isAfter(now)) {
                heldByUser.merge(userId, 1L, Long::sum);
                heldTotal++;
            }
        }

        List<AttendeeRow> rows = new ArrayList<>();
        for (AttendeeRegistration registration : registrations) {
            User user = registration.getUser();
            rows.add(new AttendeeRow(
                    user.getId(),
                    user.getFullName(),
                    user.getEmail(),
                    user.getPhone(),
                    registration.getRegisteredAt(),
                    bookedByUser.getOrDefault(user.getId(), List.of()),
                    heldByUser.getOrDefault(user.getId(), 0L),
                    paidByUser.getOrDefault(user.getId(), BigDecimal.ZERO)));
        }
        rows.sort(Comparator.comparing(AttendeeRow::registeredAt, Comparator.nullsLast(Comparator.reverseOrder())));

        return new EventBookings(event.getId(), event.getName(), event.getVenue(), event.getStartTime(),
                registrations.size(), bookedTotal, heldTotal, revenue, rows);
    }

    private static Map<Long, Long> counts(List<Object[]> rows) {
        Map<Long, Long> map = new HashMap<>();
        for (Object[] row : rows) {
            map.put((Long) row[0], ((Number) row[1]).longValue());
        }
        return map;
    }
}
