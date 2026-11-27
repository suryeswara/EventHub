package com.seatreserve.web;

import com.seatreserve.reservation.Reservation;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One session's worth of a user's reservations, so several seats bought together are
 * shown as one card with one total instead of one card per seat.
 */
public record ReservationGroup(
        Long sessionId,
        String eventName,
        String venue,
        String sessionTitle,
        Instant startTime,
        List<String> seats,
        BigDecimal total,
        Instant expiresAt
) {

    /** Groups reservations by session, keeping the order in which each session first appears. */
    public static List<ReservationGroup> of(List<Reservation> reservations) {
        Map<Long, List<Reservation>> bySession = new LinkedHashMap<>();
        for (Reservation r : reservations) {
            bySession.computeIfAbsent(r.getSeat().getSession().getId(), k -> new ArrayList<>()).add(r);
        }
        List<ReservationGroup> groups = new ArrayList<>();
        for (List<Reservation> list : bySession.values()) {
            var session = list.get(0).getSeat().getSession();
            BigDecimal price = session.getPrice() != null ? session.getPrice() : BigDecimal.ZERO;
            List<String> seats = list.stream()
                    .map(Reservation::getSeat)
                    .sorted(Comparator.comparing(com.seatreserve.seat.Seat::getSection)
                            .thenComparing(com.seatreserve.seat.Seat::getRowLabel)
                            .thenComparing(com.seatreserve.seat.Seat::getSeatNumber))
                    .map(s -> s.getSection() + " · " + s.getRowLabel() + " · " + s.getSeatNumber())
                    .toList();
            Instant earliest = list.stream().map(Reservation::getExpiresAt).min(Comparator.naturalOrder()).orElse(null);
            groups.add(new ReservationGroup(
                    session.getId(),
                    session.getEvent().getName(),
                    session.getEvent().getVenue(),
                    session.getTitle(),
                    session.getStartTime(),
                    seats,
                    price.multiply(BigDecimal.valueOf(list.size())),
                    earliest));
        }
        return groups;
    }
}
