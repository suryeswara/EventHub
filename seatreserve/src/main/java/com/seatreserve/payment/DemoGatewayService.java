package com.seatreserve.payment;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.stream.Collectors;

/**
 * The demo gateway's side of a hosted checkout: it creates orders, runs the customer's payment
 * attempt against {@link DemoGatewayRules}, and signs the result for the shop.
 *
 * Nothing the customer types is stored or logged. Only the outcome and the payment method are kept.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class DemoGatewayService {

    private final GatewayOrderRepository orderRepository;

    @Value("${payment.gateway.secret:demo-gateway-signing-secret-change-me}")
    private String secret;

    /** The result of one attempt. {@code signature} is set only when the attempt was approved. */
    public record PayResult(DemoGatewayRules.Evaluation evaluation, GatewayOrder order, String signature) {}

    @Transactional
    public GatewayOrder createOrder(Long userId, Long sessionId, List<Long> reservationIds, List<Long> paymentIds,
                                    BigDecimal amount, String currency, Instant expiresAt) {
        GatewayOrder order = GatewayOrder.builder()
                .id(GatewaySignature.newOrderId())
                .userId(userId)
                .sessionId(sessionId)
                .reservationIds(join(reservationIds))
                .paymentIds(join(paymentIds))
                .amount(amount)
                .currency(currency)
                .status(GatewayOrder.Status.CREATED)
                .expiresAt(expiresAt)
                .build();
        log.info("Gateway order created: orderId={}, userId={}, amount={} {}", order.getId(), userId, amount, currency);
        return orderRepository.save(order);
    }

    /** An order is only visible to the customer who created it; anyone else gets "not found". */
    @Transactional(readOnly = true)
    public GatewayOrder getForUser(String orderId, Long userId) {
        return orderRepository.findById(orderId)
                .filter(o -> o.getUserId().equals(userId))
                .orElseThrow(() -> new NoSuchElementException("Order not found: " + orderId));
    }

    @Transactional
    public PayResult pay(String orderId, Long userId, DemoGatewayRules.Method method, Map<String, String> fields) {
        GatewayOrder order = lockOwned(orderId, userId);
        if (order.getStatus() != GatewayOrder.Status.CREATED || order.isExpired()) {
            throw new IllegalStateException("This payment session has ended.");
        }

        DemoGatewayRules.Evaluation evaluation = DemoGatewayRules.evaluate(
                method, fields, YearMonth.now(ZoneOffset.UTC));

        switch (evaluation.status()) {
            case INVALID -> {
                // Nothing was attempted, so nothing is recorded.
                return new PayResult(evaluation, order, null);
            }
            case DECLINED -> {
                order.setAttempts(order.getAttempts() + 1);
                order.setMethod(method.name());
                order.setFailureReason(evaluation.message());
                orderRepository.save(order);
                log.info("Gateway attempt declined: orderId={}, method={}", orderId, method);
                return new PayResult(evaluation, order, null);
            }
            default -> {
                order.setAttempts(order.getAttempts() + 1);
                order.setMethod(method.name());
                order.setFailureReason(null);
                order.setGatewayPaymentId(GatewaySignature.newPaymentId());
                order.setStatus(GatewayOrder.Status.PAID);
                orderRepository.save(order);
                log.info("Gateway attempt approved: orderId={}, paymentId={}, method={}",
                        orderId, order.getGatewayPaymentId(), method);
                return new PayResult(evaluation, order, signatureFor(order));
            }
        }
    }

    /** The customer left the gateway page without paying. A paid order cannot be cancelled. */
    @Transactional
    public GatewayOrder cancel(String orderId, Long userId) {
        GatewayOrder order = lockOwned(orderId, userId);
        if (order.getStatus() == GatewayOrder.Status.CREATED) {
            order.setStatus(GatewayOrder.Status.CANCELLED);
            orderRepository.save(order);
            log.info("Gateway order cancelled by customer: orderId={}", orderId);
        }
        return order;
    }

    public String signatureFor(GatewayOrder order) {
        return GatewaySignature.sign(secret, order.getId(), order.getGatewayPaymentId());
    }

    public boolean verify(String orderId, String gatewayPaymentId, String signature) {
        return GatewaySignature.verify(secret, orderId, gatewayPaymentId, signature);
    }

    @Transactional
    public void markCompleted(String orderId, Long userId) {
        GatewayOrder order = lockOwned(orderId, userId);
        order.setStatus(GatewayOrder.Status.COMPLETED);
        orderRepository.save(order);
    }

    /**
     * The customer paid at the gateway, but the shop could not confirm the seats (their hold
     * ran out first). A real gateway would refund the money; the demo closes the order and
     * records why, so the paid page is never shown for it again.
     */
    @Transactional
    public void markRefunded(String orderId, Long userId, String reason) {
        GatewayOrder order = lockOwned(orderId, userId);
        order.setStatus(GatewayOrder.Status.CLOSED);
        order.setFailureReason(reason);
        orderRepository.save(order);
        log.info("Gateway order refunded: orderId={}, reason={}", orderId, reason);
    }

    @Transactional
    public void markClosed(String orderId, Long userId) {
        GatewayOrder order = lockOwned(orderId, userId);
        order.setStatus(GatewayOrder.Status.CLOSED);
        orderRepository.save(order);
    }

    private GatewayOrder lockOwned(String orderId, Long userId) {
        return orderRepository.findByIdForUpdate(orderId)
                .filter(o -> o.getUserId().equals(userId))
                .orElseThrow(() -> new NoSuchElementException("Order not found: " + orderId));
    }

    private static String join(List<Long> ids) {
        return ids.stream().map(String::valueOf).collect(Collectors.joining(","));
    }
}
