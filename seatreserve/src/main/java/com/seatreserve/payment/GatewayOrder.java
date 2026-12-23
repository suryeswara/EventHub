package com.seatreserve.payment;

import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;

/**
 * One checkout at the demo payment gateway. It remembers which reservations and payments the
 * customer is paying for, so the shop can settle them when the gateway page sends the result back.
 *
 * CREATED: waiting for the customer. PAID: the gateway approved it. COMPLETED: the shop confirmed
 * the seats. CANCELLED: the customer left the gateway page. CLOSED: the shop processed that cancellation.
 */
@Entity
@Table(name = "gateway_order")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class GatewayOrder {

    @Id
    @Column(length = 40)
    private String id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "session_id", nullable = false)
    private Long sessionId;

    @Column(name = "reservation_ids", nullable = false, length = 500)
    private String reservationIds;

    @Column(name = "payment_ids", nullable = false, length = 500)
    private String paymentIds;

    @Column(nullable = false, precision = 10, scale = 2)
    private BigDecimal amount;

    @Column(nullable = false, length = 10)
    @Builder.Default
    private String currency = "USD";

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Status status;

    @Column(length = 20)
    private String method;

    @Column(name = "gateway_payment_id", length = 40)
    private String gatewayPaymentId;

    @Column(name = "failure_reason", length = 200)
    private String failureReason;

    @Column(nullable = false)
    @Builder.Default
    private int attempts = 0;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    public enum Status {
        CREATED, PAID, COMPLETED, CANCELLED, CLOSED
    }

    @PrePersist
    void onCreate() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
    }

    public List<Long> reservationIdList() {
        return parse(reservationIds);
    }

    public List<Long> paymentIdList() {
        return parse(paymentIds);
    }

    public boolean isExpired() {
        return !Instant.now().isBefore(expiresAt);
    }

    private static List<Long> parse(String csv) {
        return Arrays.stream(csv.split(",")).map(String::trim).filter(s -> !s.isEmpty()).map(Long::valueOf).toList();
    }
}
