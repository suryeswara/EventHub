package com.seatreserve.web;

import com.seatreserve.event.EventDtos.EventResponse;
import com.seatreserve.event.EventService;
import com.seatreserve.payment.DemoGatewayRules;
import com.seatreserve.payment.DemoGatewayService;
import com.seatreserve.payment.DemoGatewayService.PayResult;
import com.seatreserve.payment.GatewayOrder;
import com.seatreserve.security.AppUserDetails;
import com.seatreserve.session.SessionDtos.SessionResponse;
import com.seatreserve.session.SessionService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Map;

/**
 * The demo payment gateway's hosted page. It plays the part of an external provider such as a
 * hosted checkout: the shop sends the customer here, the customer pays with test details, and the
 * page sends a signed result back to the shop.
 *
 * Card details typed here are only compared with the known test values and are never stored or logged.
 */
@Controller
@RequiredArgsConstructor
public class DemoGatewayController {

    private static final List<String[]> BANKS = List.of(
            new String[]{"axis-demo", "Axis Demo Bank"},
            new String[]{"citizens-test", "Citizens Test Bank"},
            new String[]{"metro-demo", "Metro Demo Bank"},
            new String[]{"sample-national", "Sample National Bank"});
    private static final List<String[]> WALLETS = List.of(
            new String[]{"demo-wallet", "Demo Wallet"},
            new String[]{"quick-wallet", "Quick Wallet"});

    private final DemoGatewayService gateway;
    private final SessionService sessionService;
    private final EventService eventService;

    @GetMapping("/gateway/checkout/{orderId}")
    public String checkoutPage(
            @PathVariable String orderId,
            @AuthenticationPrincipal AppUserDetails userDetails,
            Model model,
            RedirectAttributes redirectAttributes
    ) {
        GatewayOrder order = gateway.getForUser(orderId, userDetails.getId());
        if (order.getStatus() == GatewayOrder.Status.PAID) {
            // Paid at the gateway but not yet confirmed by the shop (for example the tab was closed
            // on the result page). Show the result again so the shop can finish the booking.
            model.addAttribute("order", order);
            model.addAttribute("outcome", "success");
            model.addAttribute("signature", gateway.signatureFor(order));
            return "gateway/result";
        }
        if (order.getStatus() != GatewayOrder.Status.CREATED || order.isExpired()) {
            redirectAttributes.addFlashAttribute("errorMessage", "That payment session has ended. Start again from your seats.");
            return "redirect:/reservations/checkout/" + order.getSessionId();
        }
        fill(model, order, userDetails, "upi");
        return "gateway/checkout";
    }

    @PostMapping("/gateway/checkout/{orderId}/pay")
    public String pay(
            @PathVariable String orderId,
            @RequestParam(required = false) String method,
            @RequestParam Map<String, String> fields,
            @AuthenticationPrincipal AppUserDetails userDetails,
            Model model,
            RedirectAttributes redirectAttributes
    ) {
        GatewayOrder order = gateway.getForUser(orderId, userDetails.getId());
        PayResult result;
        try {
            result = gateway.pay(orderId, userDetails.getId(), DemoGatewayRules.Method.parse(method), fields);
        } catch (IllegalStateException ex) {
            redirectAttributes.addFlashAttribute("errorMessage", "That payment session has ended. Start again from your seats.");
            return "redirect:/reservations/checkout/" + order.getSessionId();
        }

        if (result.evaluation().status() == DemoGatewayRules.Status.APPROVED) {
            model.addAttribute("order", result.order());
            model.addAttribute("outcome", "success");
            model.addAttribute("signature", result.signature());
            return "gateway/result";
        }
        fill(model, result.order(), userDetails, method == null ? "upi" : method.toLowerCase());
        model.addAttribute("error", result.evaluation().message());
        return "gateway/checkout";
    }

    @PostMapping("/gateway/checkout/{orderId}/cancel")
    public String cancel(
            @PathVariable String orderId,
            @AuthenticationPrincipal AppUserDetails userDetails,
            Model model
    ) {
        GatewayOrder order = gateway.cancel(orderId, userDetails.getId());
        model.addAttribute("order", order);
        model.addAttribute("outcome", order.getStatus() == GatewayOrder.Status.PAID ? "success" : "cancelled");
        model.addAttribute("signature", order.getStatus() == GatewayOrder.Status.PAID ? gateway.signatureFor(order) : "");
        return "gateway/result";
    }

    private void fill(Model model, GatewayOrder order, AppUserDetails user, String selectedMethod) {
        SessionResponse session = sessionService.getSession(order.getSessionId());
        EventResponse event = eventService.getEvent(session.eventId());
        int seats = order.reservationIdList().size();
        BigDecimal perSeat = seats == 0 ? BigDecimal.ZERO
                : order.getAmount().divide(BigDecimal.valueOf(seats), 2, RoundingMode.HALF_UP);

        model.addAttribute("order", order);
        model.addAttribute("eventName", event.name());
        model.addAttribute("sessionTitle", session.title());
        model.addAttribute("seatCount", seats);
        model.addAttribute("perSeat", perSeat);
        model.addAttribute("customerEmail", user.getUsername());
        model.addAttribute("banks", BANKS);
        model.addAttribute("wallets", WALLETS);
        model.addAttribute("selectedMethod", selectedMethod);
    }
}
