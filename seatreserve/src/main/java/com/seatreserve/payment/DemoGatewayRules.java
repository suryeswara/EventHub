package com.seatreserve.payment;

import java.time.YearMonth;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The rules of the demo payment gateway: which test inputs succeed, which are declined and
 * which are rejected as malformed. Plain Java with no Spring or database dependency.
 *
 * Only well-known test values are accepted. A card number that is not one of the test cards
 * is refused, so a real card typed into the demo page is never processed.
 */
public final class DemoGatewayRules {

    public enum Method {
        UPI, CARD, NETBANKING, WALLET;

        public static Method parse(String value) {
            if (value == null) {
                return null;
            }
            try {
                return valueOf(value.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ex) {
                return null;
            }
        }
    }

    public enum Status {
        /** The payment went through. */
        APPROVED,
        /** The gateway tried and refused; the customer can try another way. */
        DECLINED,
        /** The input was malformed; nothing was attempted. */
        INVALID
    }

    public record Evaluation(Status status, String message) {
        static Evaluation approved() {
            return new Evaluation(Status.APPROVED, null);
        }

        static Evaluation declined(String message) {
            return new Evaluation(Status.DECLINED, message);
        }

        static Evaluation invalid(String message) {
            return new Evaluation(Status.INVALID, message);
        }
    }

    public static final String SUCCESS_UPI = "success@demo";
    public static final String FAILURE_UPI = "failure@demo";

    /** Test cards that succeed. */
    private static final Set<String> APPROVED_CARDS = Set.of("4111111111111111", "5555555555554444");

    /** Test cards that are declined, with the reason shown to the customer. */
    private static final Map<String, String> DECLINED_CARDS = Map.of(
            "4000000000000002", "The card was declined by the bank.",
            "4000000000009995", "The card has insufficient funds.",
            "4000000000000069", "The card has expired.");

    public static final Set<String> BANKS = Set.of("axis-demo", "citizens-test", "metro-demo", "sample-national");
    public static final Set<String> WALLETS = Set.of("demo-wallet", "quick-wallet");

    private static final Pattern UPI_ID = Pattern.compile("^[a-zA-Z0-9._-]{2,}@[a-zA-Z]{2,}$");
    private static final Pattern EXPIRY = Pattern.compile("^(0[1-9]|1[0-2])\\s*/\\s*(\\d{2})$");

    private DemoGatewayRules() {
    }

    /**
     * Decides the outcome of one payment attempt. {@code fields} holds the submitted form values
     * ({@code upiId}, {@code cardNumber}, {@code cardExpiry}, {@code cardCvv}, {@code cardName},
     * {@code bank}, {@code wallet}, {@code testResult}).
     */
    public static Evaluation evaluate(Method method, Map<String, String> fields, YearMonth now) {
        if (method == null) {
            return Evaluation.invalid("Choose a payment method.");
        }
        return switch (method) {
            case UPI -> upi(value(fields, "upiId"));
            case CARD -> card(value(fields, "cardNumber"), value(fields, "cardExpiry"),
                    value(fields, "cardCvv"), value(fields, "cardName"), now);
            case NETBANKING -> chosen(value(fields, "bank"), BANKS, "Choose a bank.", value(fields, "testResult"));
            case WALLET -> chosen(value(fields, "wallet"), WALLETS, "Choose a wallet.", value(fields, "testResult"));
        };
    }

    private static Evaluation upi(String vpa) {
        String id = vpa.toLowerCase(Locale.ROOT);
        if (!UPI_ID.matcher(id).matches()) {
            return Evaluation.invalid("Enter a valid UPI ID, for example " + SUCCESS_UPI + ".");
        }
        if (id.equals(SUCCESS_UPI)) {
            return Evaluation.approved();
        }
        if (id.equals(FAILURE_UPI)) {
            return Evaluation.declined("The UPI request was declined.");
        }
        return Evaluation.invalid("This is a test gateway. Use " + SUCCESS_UPI + " to succeed or " + FAILURE_UPI + " to fail.");
    }

    private static Evaluation card(String number, String expiry, String cvv, String name, YearMonth now) {
        String digits = number.replaceAll("[\\s-]", "");
        if (!digits.matches("\\d{13,19}") || !luhnValid(digits)) {
            return Evaluation.invalid("Enter a valid card number.");
        }
        if (!APPROVED_CARDS.contains(digits) && !DECLINED_CARDS.containsKey(digits)) {
            return Evaluation.invalid("This is a test gateway. Use a test card such as 4111 1111 1111 1111.");
        }
        var matcher = EXPIRY.matcher(expiry);
        if (!matcher.matches()) {
            return Evaluation.invalid("Enter the expiry as MM/YY.");
        }
        YearMonth expires = YearMonth.of(2000 + Integer.parseInt(matcher.group(2)), Integer.parseInt(matcher.group(1)));
        if (expires.isBefore(now)) {
            return Evaluation.invalid("That expiry date is in the past.");
        }
        if (!cvv.matches("\\d{3,4}")) {
            return Evaluation.invalid("Enter the 3 or 4 digit security code.");
        }
        if (name.isBlank()) {
            return Evaluation.invalid("Enter the name on the card.");
        }
        String declined = DECLINED_CARDS.get(digits);
        return declined != null ? Evaluation.declined(declined) : Evaluation.approved();
    }

    private static Evaluation chosen(String choice, Set<String> allowed, String missing, String testResult) {
        if (!allowed.contains(choice)) {
            return Evaluation.invalid(missing);
        }
        return "failure".equalsIgnoreCase(testResult)
                ? Evaluation.declined("The payment could not be completed.")
                : Evaluation.approved();
    }

    static boolean luhnValid(String digits) {
        int sum = 0;
        boolean doubleIt = false;
        for (int i = digits.length() - 1; i >= 0; i--) {
            int d = digits.charAt(i) - '0';
            if (doubleIt) {
                d *= 2;
                if (d > 9) {
                    d -= 9;
                }
            }
            sum += d;
            doubleIt = !doubleIt;
        }
        return sum % 10 == 0;
    }

    private static String value(Map<String, String> fields, String key) {
        String v = fields == null ? null : fields.get(key);
        return v == null ? "" : v.trim();
    }
}
