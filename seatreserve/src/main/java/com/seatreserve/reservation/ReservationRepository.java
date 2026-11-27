package com.seatreserve.reservation;

import org.springframework.data.jpa.repository.JpaRepository;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface ReservationRepository extends JpaRepository<Reservation, Long> {

    Optional<Reservation> findByIdempotencyKey(String idempotencyKey);

    // Used by the sweep job to find holds past their expiry.
    List<Reservation> findByStatusAndExpiresAtBefore(Reservation.Status status, Instant cutoff);

    List<Reservation> findByUserIdOrderByHeldAtDesc(Long userId);

    /** The user's reservations in one session, used to mark their own seats on the seat map. */
    @Query("SELECT r FROM Reservation r JOIN FETCH r.seat s "
            + "WHERE r.user.id = :userId AND s.session.id = :sessionId AND r.status IN :statuses")
    List<Reservation> findByUserAndSessionAndStatusIn(@Param("userId") Long userId,
                                                      @Param("sessionId") Long sessionId,
                                                      @Param("statuses") Collection<Reservation.Status> statuses);

    @Query("SELECT r FROM Reservation r " +
           "JOIN FETCH r.seat s " +
           "JOIN FETCH s.session sess " +
           "JOIN FETCH sess.event e " +
           "JOIN FETCH r.user u " +
           "WHERE r.id = :id")
    Optional<Reservation> findByIdWithDetails(@Param("id") Long id);

    @Query("SELECT r FROM Reservation r "
            + "JOIN FETCH r.seat s "
            + "JOIN FETCH s.session sess "
            + "JOIN FETCH sess.event e "
            + "JOIN FETCH r.user u "
            + "WHERE r.id IN :ids")
    List<Reservation> findAllByIdWithDetails(@Param("ids") Collection<Long> ids);

    long countByUserIdAndStatus(Long userId, Reservation.Status status);

    /** Everything booked or held in one event, for the organizer's booking list. */
    @Query("SELECT r FROM Reservation r "
            + "JOIN FETCH r.seat s "
            + "JOIN FETCH s.session sess "
            + "JOIN FETCH r.user u "
            + "WHERE sess.event.id = :eventId AND r.status IN :statuses "
            + "ORDER BY r.heldAt ASC")
    List<Reservation> findByEventIdAndStatusIn(@Param("eventId") Long eventId,
                                               @Param("statuses") Collection<Reservation.Status> statuses);

    /** Used when an event is deleted: payments go with them (ON DELETE CASCADE). */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = "DELETE FROM reservation WHERE seat_id IN ("
            + "SELECT s.id FROM seat s JOIN session se ON s.session_id = se.id WHERE se.event_id = :eventId)",
            nativeQuery = true)
    int deleteAllByEventId(@Param("eventId") Long eventId);

    /** What a customer has paid so far: the session price of each confirmed seat. Null if nothing is confirmed. */
    @Query("SELECT SUM(sess.price) FROM Reservation r JOIN r.seat s JOIN s.session sess "
            + "WHERE r.user.id = :userId AND r.status = com.seatreserve.reservation.Reservation.Status.CONFIRMED")
    java.math.BigDecimal sumConfirmedSpendByUserId(@Param("userId") Long userId);

    @Query("SELECT r FROM Reservation r " +
           "JOIN FETCH r.seat s " +
           "JOIN FETCH s.session sess " +
           "JOIN FETCH sess.event e " +
           "JOIN FETCH r.user u " +
           "WHERE r.user.id = :userId " +
           "ORDER BY r.heldAt DESC")
    List<Reservation> findByUserIdWithDetails(@Param("userId") Long userId);
}
