package com.seatreserve.payment;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class GatewaySignatureTest {

    @Test
    @DisplayName("A signature verifies only for the exact order, payment and secret it was made for")
    void signAndVerify() {
        String signature = GatewaySignature.sign("secret", "order_1", "pay_1");

        assertThat(signature).hasSize(64);
        assertThat(GatewaySignature.verify("secret", "order_1", "pay_1", signature)).isTrue();
        assertThat(GatewaySignature.verify("secret", "order_2", "pay_1", signature)).isFalse();
        assertThat(GatewaySignature.verify("secret", "order_1", "pay_2", signature)).isFalse();
        assertThat(GatewaySignature.verify("other", "order_1", "pay_1", signature)).isFalse();
        assertThat(GatewaySignature.verify("secret", "order_1", "pay_1", signature.substring(1) + "0")).isFalse();
        assertThat(GatewaySignature.verify("secret", "order_1", null, signature)).isFalse();
    }

    @Test
    @DisplayName("Order and payment ids have the expected shape and are random")
    void ids() {
        assertThat(GatewaySignature.newOrderId()).matches("order_[A-Za-z0-9]{16}");
        assertThat(GatewaySignature.newPaymentId()).matches("pay_[A-Za-z0-9]{14}");
        assertThat(GatewaySignature.newOrderId()).isNotEqualTo(GatewaySignature.newOrderId());
    }
}
