package com.seatreserve.session;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

public interface SessionRepository extends JpaRepository<Session, Long> {

    List<Session> findByEventId(Long eventId);

    long countByEventId(Long eventId);

    /** Rows of {event id, end time of the event's last session}. */
    @Query("SELECT s.event.id, MAX(s.endTime) FROM Session s "
            + "WHERE s.event.id IN :eventIds GROUP BY s.event.id")
    List<Object[]> latestEndByEventIds(@Param("eventIds") Collection<Long> eventIds);

    /** Rows of {event id, session count, lowest session price}. */
    @Query("SELECT s.event.id, COUNT(s), MIN(s.price) FROM Session s "
            + "WHERE s.event.id IN :eventIds GROUP BY s.event.id")
    List<Object[]> summarizeByEventIds(@Param("eventIds") Collection<Long> eventIds);
}
