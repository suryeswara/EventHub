package com.seatreserve.registration;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface AttendeeRegistrationRepository extends JpaRepository<AttendeeRegistration, Long> {

    Optional<AttendeeRegistration> findByEventIdAndUserId(Long eventId, Long userId);

    /** Rows of {event id, registration count}. */
    @Query("SELECT r.event.id, COUNT(r) FROM AttendeeRegistration r "
            + "WHERE r.event.id IN :eventIds GROUP BY r.event.id")
    List<Object[]> countByEventIds(@Param("eventIds") Collection<Long> eventIds);

    @Query("SELECT r.event.id FROM AttendeeRegistration r WHERE r.user.id = :userId")
    List<Long> findEventIdsByUserId(@Param("userId") Long userId);

    @Query("SELECT r.user.id FROM AttendeeRegistration r WHERE r.event.id = :eventId")
    List<Long> findUserIdsByEventId(@Param("eventId") Long eventId);

    @Query("SELECT r FROM AttendeeRegistration r JOIN FETCH r.user WHERE r.event.id = :eventId ORDER BY r.id ASC")
    List<AttendeeRegistration> findByEventIdWithUser(@Param("eventId") Long eventId);

    long countByEventId(Long eventId);

    long countByUserId(Long userId);
}
