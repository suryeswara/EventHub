package com.seatreserve.payment;

import com.seatreserve.payment.PaymentService.CheckoutResult;
import com.seatreserve.payment.PaymentService.HostedCheckout;
import com.seatreserve.reservation.Reservation;
import com.seatreserve.reservation.ReservationRepository;
import com.seatreserve.common.HoldExpiredException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;

/**
 * Connects the shop to the demo gateway page: opens an order when the customer presses Pay, and
 * settles the held seats when the gateway sends the result back.
 *
 * The seats are only confirmed through {@link PaymentService}, after the gateway's signed result
 * has been verified.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class HostedCheckoutService {

    private final PaymentService paymentService;
    private final DemoGatewayService gateway;
    private final ReservationRepository reservationRepository;

    /** Prepares the payments for the held seats and opens an order at the gateway. */
    public GatewayOrder start(Long sessionId, Collection<Long> reservationIds, Long userId) {
        HostedCheckout hosted = paymentService.startHostedCheckout(reservationIds, userId);
        Instant expiresAt = reservationRepository.findAllByIdWithDetails(hosted.reservationIds()).stream()
                .map(Reservation::getExpiresAt)
                .min(Comparator.naturalOrder())
                .orElse(Instant.now().plusSeconds(300));
        return gateway.createOrder(userId, sessionId, hosted.reservationIds(), hosted.paymentIds(),
                hosted.total(), hosted.currency(), expiresAt);
    }

    /**
     * Settles the order from the gateway's callback. {@code status} is {@code success} or
     * {@code cancelled}. A success is only accepted when the order really was paid and the
     * signature matches; otherwise an {@link IllegalArgumentException} is thrown and nothing changes.
     */
    public CheckoutResult complete(String orderId, Long userId, String status, String gatewayPaymentId, String signature) {
        GatewayOrder order = gateway.getForUser(orderId, userId);
        List<Long> reservationIds = order.reservationIdList();
        List<Long> paymentIds = order.paymentIdList();

        if ("success".equals(status)) {
            if (order.getStatus() == GatewayOrder.Status.COMPLETED) {
                return new CheckoutResult(true, order.getAmount(), order.getCurrency(), List.of());
            }
            boolean genuine = order.getStatus() == GatewayOrder.Status.PAID
                    && order.getGatewayPaymentId() != null
                    && order.getGatewayPaymentId().equals(gatewayPaymentId)
                    && gateway.verify(orderId, gatewayPaymentId, signature);
            if (!genuine) {
                log.warn("Gateway callback rejected: orderId={}, userId={}", orderId, userId);
                throw new IllegalArgumentException("The payment could not be verified.");
            }
            CheckoutResult result;
            try {
                result = paymentService.finishHostedCheckout(reservationIds, paymentIds, userId, true, null);
            } catch (HoldExpiredException ex) {
                gateway.markRefunded(orderId, userId, "Refunded: the hold expired before the booking was confirmed.");
                throw ex;
            }
            gateway.markCompleted(orderId, userId);
            return result;
        }

        // The customer left the gateway page. Seats stay on hold so they can try again.
        if (order.getStatus() == GatewayOrder.Status.CLOSED) {
            return new CheckoutResult(false, order.getAmount(), order.getCurrency(), List.of());
        }
        if (order.getStatus() == GatewayOrder.Status.PAID || order.getStatus() == GatewayOrder.Status.COMPLETED) {
            throw new IllegalArgumentException("This payment has already been made.");
        }
        gateway.cancel(orderId, userId);
        CheckoutResult result = paymentService.finishHostedCheckout(
                reservationIds, paymentIds, userId, false, "Payment was cancelled");
        gateway.markClosed(orderId, userId);
        return result;
    }
}
