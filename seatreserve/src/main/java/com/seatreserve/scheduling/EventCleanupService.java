package com.seatreserve.scheduling;

import com.seatreserve.event.EventDeletionService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;

/**
 * Periodically deletes events that are over, along with their sessions, seats,
 * registrations and reservations. An event counts as over once its last session
 * (or its start time, if it has no sessions) is more than
 * {@code eventhub.cleanup.retention-days} in the past.
 *
 * Turn it off with {@code eventhub.cleanup.enabled=false}.
 */
@Component
@RequiredArgsConstructor
@Slf4j
@ConditionalOnProperty(name = "eventhub.cleanup.enabled", havingValue = "true", matchIfMissing = true)
public class EventCleanupService {

    private final EventDeletionService eventDeletionService;

    @Value("${eventhub.cleanup.retention-days:1}")
    private long retentionDays;

    @Scheduled(
            initialDelayString = "${eventhub.cleanup.initial-delay-ms:300000}",
            fixedDelayString = "${eventhub.cleanup.interval-ms:3600000}")
    public void deleteFinishedEvents() {
        Instant cutoff = Instant.now().minus(Duration.ofDays(retentionDays));
        try {
            int deleted = eventDeletionService.deleteFinishedEvents(cutoff);
            if (deleted > 0) {
                log.info("Event cleanup removed {} finished event(s)", deleted);
            }
        } catch (Exception ex) {
            log.error("Event cleanup failed; it will try again on the next run", ex);
        }
    }
}
