package com.seatreserve.event;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface EventRepository extends JpaRepository<Event, Long> {

    List<Event> findByOrganizerIdOrderByStartTimeAsc(Long organizerId);

    long countByOrganizerId(Long organizerId);

    List<Event> findByStartTimeBefore(java.time.Instant cutoff);
}
