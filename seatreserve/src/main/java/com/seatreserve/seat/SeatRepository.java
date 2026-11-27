package com.seatreserve.seat;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface SeatRepository extends JpaRepository<Seat, Long> {

    /**
     * Loads the seat with {@code SELECT ... FOR UPDATE}. A second transaction asking
     * for the same seat blocks until the first commits or rolls back, then sees the
     * updated status and fails with a conflict instead of acting on stale data.
     * This is what makes concurrent holds safe.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from Seat s where s.id = :seatId")
    Optional<Seat> findByIdForUpdate(@Param("seatId") Long seatId);

    @Query("select s.session.event.id from Seat s where s.id = :seatId")
    Optional<Long> findEventIdBySeatId(@Param("seatId") Long seatId);

    @Query("select s.session.id from Seat s where s.id = :seatId")
    Optional<Long> findSessionIdBySeatId(@Param("seatId") Long seatId);

    /** Rows of {event id, seat count} across all sessions of the given events. */
    @Query("SELECT se.session.event.id, COUNT(se) FROM Seat se "
            + "WHERE se.session.event.id IN :eventIds GROUP BY se.session.event.id")
    List<Object[]> countTotalByEventIds(@Param("eventIds") Collection<Long> eventIds);

    /** Rows of {event id, sum of the session price of each seat in the given status}. */
    @Query("SELECT se.session.event.id, SUM(se.session.price) FROM Seat se "
            + "WHERE se.session.event.id IN :eventIds AND se.status = :status GROUP BY se.session.event.id")
    List<Object[]> sumPriceByStatusAndEventIds(@Param("eventIds") Collection<Long> eventIds,
                                               @Param("status") Seat.SeatStatus status);

    @Query("SELECT se.session.event.id, COUNT(se) FROM Seat se "
            + "WHERE se.session.event.id IN :eventIds AND se.status = :status GROUP BY se.session.event.id")
    List<Object[]> countByStatusAndEventIds(@Param("eventIds") Collection<Long> eventIds,
                                            @Param("status") Seat.SeatStatus status);

    List<Seat> findBySessionIdAndStatus(Long sessionId, Seat.SeatStatus status);

    long countBySessionIdAndStatus(Long sessionId, Seat.SeatStatus status);

    long countBySessionId(Long sessionId);

    boolean existsBySessionId(Long sessionId);

    @Query("SELECT se.session.id, COUNT(se) FROM Seat se WHERE se.session.event.id = :eventId AND se.status = :status GROUP BY se.session.id")
    List<Object[]> countByStatusGroupedBySession(@Param("eventId") Long eventId, @Param("status") Seat.SeatStatus status);

    @Query("SELECT se.session.id, COUNT(se) FROM Seat se WHERE se.session.event.id = :eventId GROUP BY se.session.id")
    List<Object[]> countTotalGroupedBySession(@Param("eventId") Long eventId);

    List<Seat> findBySessionId(Long sessionId);

    List<Seat> findBySessionIdOrderBySectionAscRowLabelAscSeatNumberAsc(Long sessionId);

    List<Seat> findBySession_Event_Id(Long eventId);

    /**
     * Kept for {@code /api/v1/events/{eventId}/seats}. It flattens the seats of every
     * session under the event, and seat coordinates are only unique within a session,
     * so the same section/row/number can appear more than once. Prefer the
     * session-scoped endpoint, {@code /api/v1/sessions/{sessionId}/seats}.
     */
    @Deprecated
    default List<Seat> findByEventId(Long eventId) {
        return findBySession_Event_Id(eventId);
    }
}
