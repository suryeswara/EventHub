package com.seatreserve.payment;

import com.seatreserve.payment.DemoGatewayRules.Method;
import com.seatreserve.payment.DemoGatewayRules.Status;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.YearMonth;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Plain unit tests: the gateway's rules need no Spring context or database. */
class DemoGatewayRulesTest {

    private static final YearMonth NOW = YearMonth.of(2026, 12);

    private static Status card(String number, String expiry, String cvv, String name) {
        return DemoGatewayRules.evaluate(Method.CARD,
                Map.of("cardNumber", number, "cardExpiry", expiry, "cardCvv", cvv, "cardName", name), NOW).status();
    }

    @Test
    @DisplayName("The test cards are approved and the declining test cards are declined")
    void testCards() {
        assertThat(card("4111 1111 1111 1111", "12 / 39", "123", "T")).isEqualTo(Status.APPROVED);
        assertThat(card("5555555555554444", "01/30", "1234", "T")).isEqualTo(Status.APPROVED);
        assertThat(card("4000000000000002", "12/39", "123", "T")).isEqualTo(Status.DECLINED);
        assertThat(card("4000000000009995", "12/39", "123", "T")).isEqualTo(Status.DECLINED);
    }

    @Test
    @DisplayName("Any card that is not a test card is refused, even if its number is valid")
    void realLookingCardsAreRefused() {
        assertThat(card("4242 4242 4242 4242", "12/39", "123", "T")).isEqualTo(Status.INVALID);
        assertThat(card("4111111111111112", "12/39", "123", "T")).isEqualTo(Status.INVALID);
    }

    @Test
    @DisplayName("Expiry, security code and name are checked")
    void cardDetailsAreValidated() {
        assertThat(card("4111111111111111", "11/26", "123", "T")).isEqualTo(Status.INVALID);
        assertThat(card("4111111111111111", "12/26", "123", "T")).isEqualTo(Status.APPROVED);
        assertThat(card("4111111111111111", "13/39", "123", "T")).isEqualTo(Status.INVALID);
        assertThat(card("4111111111111111", "12/39", "12", "T")).isEqualTo(Status.INVALID);
        assertThat(card("4111111111111111", "12/39", "123", " ")).isEqualTo(Status.INVALID);
    }

    @Test
    @DisplayName("UPI: success@demo pays, failure@demo is declined, anything else is refused")
    void upi() {
        assertThat(DemoGatewayRules.evaluate(Method.UPI, Map.of("upiId", " SUCCESS@demo "), NOW).status()).isEqualTo(Status.APPROVED);
        assertThat(DemoGatewayRules.evaluate(Method.UPI, Map.of("upiId", "failure@demo"), NOW).status()).isEqualTo(Status.DECLINED);
        assertThat(DemoGatewayRules.evaluate(Method.UPI, Map.of("upiId", "me@okbank"), NOW).status()).isEqualTo(Status.INVALID);
        assertThat(DemoGatewayRules.evaluate(Method.UPI, Map.of("upiId", "nonsense"), NOW).status()).isEqualTo(Status.INVALID);
    }

    @Test
    @DisplayName("Netbanking and wallets follow the chosen test result and reject unknown choices")
    void banksAndWallets() {
        assertThat(DemoGatewayRules.evaluate(Method.NETBANKING, Map.of("bank", "axis-demo", "testResult", "success"), NOW).status()).isEqualTo(Status.APPROVED);
        assertThat(DemoGatewayRules.evaluate(Method.NETBANKING, Map.of("bank", "axis-demo", "testResult", "failure"), NOW).status()).isEqualTo(Status.DECLINED);
        assertThat(DemoGatewayRules.evaluate(Method.NETBANKING, Map.of("bank", "unknown", "testResult", "success"), NOW).status()).isEqualTo(Status.INVALID);
        assertThat(DemoGatewayRules.evaluate(Method.WALLET, Map.of("wallet", "demo-wallet"), NOW).status()).isEqualTo(Status.APPROVED);
        assertThat(DemoGatewayRules.evaluate(null, Map.of(), NOW).status()).isEqualTo(Status.INVALID);
    }
}
