package com.seatreserve.web;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * Date, time and money formatting for the Thymeleaf templates, exposed as the
 * {@code fmt} bean (for example {@code ${@fmt.dateTime(event.startTime)}}).
 *
 * Every timestamp is stored as an {@link Instant}. This class is the single place
 * that decides which zone people see, and the same zone is used to read the
 * date-time inputs on the organizer forms, so what an organizer types is what
 * attendees see. Configure it with {@code eventhub.timezone}.
 */
@Component("fmt")
public class ViewFormatter {

    private static final Locale LOCALE = Locale.ENGLISH;
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("EEE d MMM yyyy, HH:mm z", LOCALE);
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", LOCALE);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm", LOCALE);
    private static final DateTimeFormatter TIME_ZONE = DateTimeFormatter.ofPattern("HH:mm z", LOCALE);
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("MMM", LOCALE);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d", LOCALE);
    private static final DateTimeFormatter ZONE_NAME = DateTimeFormatter.ofPattern("z", LOCALE);

    private final ZoneId zone;

    public ViewFormatter(@Value("${eventhub.timezone:UTC}") String zoneId) {
        this.zone = ZoneId.of(zoneId);
    }

    public ZoneId zone() {
        return zone;
    }

    /** Short zone name such as "UTC" or "IST", for labelling form fields. */
    public String zoneLabel() {
        return ZONE_NAME.format(ZonedDateTime.now(zone));
    }

    public LocalDateTime nowLocal() {
        return LocalDateTime.now(zone);
    }

    public Instant toInstant(LocalDateTime local) {
        return local.atZone(zone).toInstant();
    }

    public String dateTime(Instant instant) {
        return instant == null ? "" : DATE_TIME.format(instant.atZone(zone));
    }

    public String date(Instant instant) {
        return instant == null ? "" : DATE.format(instant.atZone(zone));
    }

    public String time(Instant instant) {
        return instant == null ? "" : TIME.format(instant.atZone(zone));
    }

    public String month(Instant instant) {
        return instant == null ? "" : MONTH.format(instant.atZone(zone)).toUpperCase(LOCALE);
    }

    public String day(Instant instant) {
        return instant == null ? "" : DAY.format(instant.atZone(zone));
    }

    /** "09:00 – 10:30 UTC" when both ends fall on the same day, otherwise full date-times. */
    public String timeRange(Instant start, Instant end) {
        if (start == null || end == null) {
            return "";
        }
        ZonedDateTime s = start.atZone(zone);
        ZonedDateTime e = end.atZone(zone);
        if (s.toLocalDate().equals(e.toLocalDate())) {
            return TIME.format(s) + " – " + TIME_ZONE.format(e);
        }
        return DATE_TIME.format(s) + " – " + DATE_TIME.format(e);
    }

    /** A price: "Free" for zero, otherwise "$1,250.00". */
    public String money(BigDecimal amount) {
        if (amount == null || amount.signum() == 0) {
            return "Free";
        }
        return amount(amount);
    }

    /** An amount of money that can legitimately be zero, such as revenue or total spent: "$0.00". */
    public String amount(BigDecimal amount) {
        BigDecimal value = amount == null ? BigDecimal.ZERO : amount;
        return String.format(Locale.ENGLISH, "$%,.2f", value.setScale(2, java.math.RoundingMode.HALF_UP));
    }

    public long epochMillis(Instant instant) {
        return instant == null ? 0L : instant.toEpochMilli();
    }

    public boolean isPast(Instant instant) {
        return instant != null && instant.isBefore(Instant.now());
    }
}
