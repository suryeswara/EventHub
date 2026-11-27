package com.seatreserve.payment;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.Random;

/**
 * Stand-in for a real payment provider. It sleeps for a configurable delay and fails a
 * configurable share of requests so both outcomes can be exercised.
 *
 * Never call it from inside a transaction that holds a seat lock (for example
 * {@code ReservationService.holdSeat()}). Waiting on a remote call with the lock held
 * would tie up database connections.
 */
@Service
@Slf4j
public class PaymentGatewayService {

    private long delayMs;
    private double failureRate;
    private final Random random = new Random();

    public PaymentGatewayService(
            @Value("${payment.gateway.delay-ms:500}") long delayMs,
            @Value("${payment.gateway.failure-rate:0.1}") double failureRate) {
        this.delayMs = delayMs;
        this.failureRate = failureRate;
    }

    public void setDelayMs(long delayMs) {
        this.delayMs = delayMs;
    }

    /** Returns true if the simulated provider approves the payment, false if it declines. */
    public boolean processPayment(Payment payment) {
        log.info("Simulating payment gateway processing for paymentId={}, reservationId={}, amount={} {}",
                payment.getId(),
                payment.getReservation() != null ? payment.getReservation().getId() : null,
                payment.getAmount(),
                payment.getCurrency());

        if (delayMs > 0) {
            try {
                Thread.sleep(delayMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                log.warn("Payment simulation interrupted for paymentId={}", payment.getId());
                return false;
            }
        }

        boolean isFailure = random.nextDouble() < failureRate;
        if (isFailure) {
            log.warn("Payment gateway declined transaction for paymentId={}, failureRate={}",
                    payment.getId(), failureRate);
            return false;
        }

        log.info("Payment gateway approved transaction for paymentId={}", payment.getId());
        return true;
    }

    // Lets tests fix the outcome.
    public void setFailureRate(double failureRate) {
        this.failureRate = failureRate;
    }

    public double getFailureRate() {
        return failureRate;
    }

    public long getDelayMs() {
        return delayMs;
    }
}
