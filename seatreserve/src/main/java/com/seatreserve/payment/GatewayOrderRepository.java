package com.seatreserve.payment;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface GatewayOrderRepository extends JpaRepository<GatewayOrder, String> {

    /** Locks the order row so two submits of the same order are handled one after the other. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM GatewayOrder o WHERE o.id = :id")
    Optional<GatewayOrder> findByIdForUpdate(@Param("id") String id);

    /** Used when an event is deleted. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = "DELETE FROM gateway_order WHERE session_id IN (SELECT id FROM session WHERE event_id = :eventId)",
            nativeQuery = true)
    int deleteAllByEventId(@Param("eventId") Long eventId);
}
