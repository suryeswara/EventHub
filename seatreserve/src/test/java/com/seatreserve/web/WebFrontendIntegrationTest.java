package com.seatreserve.web;

import com.seatreserve.event.Event;
import com.seatreserve.event.EventDeletionService;
import com.seatreserve.event.EventRepository;
import com.seatreserve.notification.Notification;
import com.seatreserve.notification.NotificationRepository;
import com.seatreserve.payment.DemoGatewayService;
import com.seatreserve.payment.GatewayOrder;
import com.seatreserve.payment.GatewayOrderRepository;
import com.seatreserve.reservation.Reservation;
import com.seatreserve.reservation.ReservationRepository;
import com.seatreserve.seat.Seat;
import com.seatreserve.seat.SeatRepository;
import com.seatreserve.security.AppUserDetails;
import com.seatreserve.session.Session;
import com.seatreserve.session.SessionRepository;
import com.seatreserve.user.User;
import com.seatreserve.user.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class WebFrontendIntegrationTest {

    @DynamicPropertySource
    static void configureProps(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> "jdbc:postgresql://localhost:5433/seatreserve_test");
        registry.add("spring.datasource.username", () -> "seatreserve");
        registry.add("spring.datasource.password", () -> "seatreserve");
        registry.add("spring.datasource.hikari.maximum-pool-size", () -> "10");
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private EventRepository eventRepository;

    @Autowired
    private SessionRepository sessionRepository;

    @Autowired
    private SeatRepository seatRepository;

    @Autowired
    private ReservationRepository reservationRepository;

    @Autowired
    private com.seatreserve.reservation.ReservationService reservationService;

    @Autowired
    private com.seatreserve.registration.RegistrationService registrationService;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private NotificationRepository notificationRepository;

    @Autowired
    private EventDeletionService eventDeletionService;

    @Autowired
    private GatewayOrderRepository gatewayOrderRepository;

    @Autowired
    private DemoGatewayService demoGatewayService;

    @Autowired
    private com.seatreserve.payment.PaymentGatewayService paymentGatewayService;

    private User organizer;
    private User customer;
    private AppUserDetails organizerDetails;
    private AppUserDetails customerDetails;
    private Event testEvent;
    private Session testSession;
    private Seat testSeat;

    @BeforeEach
    void setUp() {
        paymentGatewayService.setFailureRate(0.0);
        organizer = userRepository.findByEmail("organizer@seatreserve.dev")
                .orElseGet(() -> userRepository.save(User.builder()
                        .email("organizer@seatreserve.dev")
                        .passwordHash(passwordEncoder.encode("password123"))
                        .role(User.Role.ORGANIZER)
                        .build()));
        organizerDetails = AppUserDetails.from(organizer);

        customer = userRepository.findByEmail("customer@seatreserve.dev")
                .orElseGet(() -> userRepository.save(User.builder()
                        .email("customer@seatreserve.dev")
                        .passwordHash(passwordEncoder.encode("password123"))
                        .role(User.Role.CUSTOMER)
                        .build()));
        customerDetails = AppUserDetails.from(customer);

        testEvent = eventRepository.save(Event.builder()
                .name("Web UI Test Conference " + UUID.randomUUID())
                .venue("Convention Hall A")
                .startTime(Instant.now().plusSeconds(86400))
                .organizer(organizer)
                .build());

        testSession = sessionRepository.save(Session.builder()
                .event(testEvent)
                .title("Cloud Architecture Workshop")
                .description("Hands-on server-side rendered workshop")
                .startTime(Instant.now().plusSeconds(3600))
                .endTime(Instant.now().plusSeconds(7200))
                .capacity(10)
                .build());

        testSeat = seatRepository.save(Seat.builder()
                .session(testSession)
                .section("A")
                .rowLabel("1")
                .seatNumber(1)
                .status(Seat.SeatStatus.AVAILABLE)
                .build());
    }

    // ==========================================
    // 1. CSRF Token Presence Tests
    // ==========================================

    @Test
    @DisplayName("Rendered login form contains visible CSRF hidden input in HTML source")
    void loginPage_containsCsrfToken() throws Exception {
        MvcResult result = mockMvc.perform(get("/login"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("text/html"))
                .andReturn();

        String html = result.getResponse().getContentAsString();
        assertThat(html).contains("name=\"_csrf\"");
        assertThat(html).contains("type=\"hidden\"");
        assertThat(html).contains("action=\"/login\"");
    }

    @Test
    @DisplayName("Rendered register form contains visible CSRF hidden input in HTML source")
    void registerPage_containsCsrfToken() throws Exception {
        MvcResult result = mockMvc.perform(get("/register"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("text/html"))
                .andReturn();

        String html = result.getResponse().getContentAsString();
        assertThat(html).contains("name=\"_csrf\"");
        assertThat(html).contains("type=\"hidden\"");
        assertThat(html).contains("action=\"/register\"");
    }

    // ==========================================
    // 2. Role-Aware Navigation Bar Tests
    // ==========================================

    @Test
    @DisplayName("Navigation bar displays anonymous options (Sign In, Register) for guest users")
    void navBar_showsAnonymousLinks() throws Exception {
        MvcResult result = mockMvc.perform(get("/events"))
                .andExpect(status().isOk())
                .andReturn();

        String html = result.getResponse().getContentAsString();
        assertThat(html).contains("Sign In");
        assertThat(html).contains("Register");
        assertThat(html).doesNotContain("My Reservations");
        assertThat(html).doesNotContain("Create Event");
    }

    @Test
    @DisplayName("Navigation bar displays Customer options (My Reservations) for CUSTOMER role")
    void navBar_showsCustomerLinks() throws Exception {
        MvcResult result = mockMvc.perform(get("/events")
                        .with(user(customerDetails)))
                .andExpect(status().isOk())
                .andReturn();

        String html = result.getResponse().getContentAsString();
        assertThat(html).contains("My Reservations");
        assertThat(html).contains("Customer");
        assertThat(html).contains(customer.getEmail());
        assertThat(html).doesNotContain("Create Event");
    }

    @Test
    @DisplayName("Navigation bar displays Organizer options (Create Event) for ORGANIZER role")
    void navBar_showsOrganizerLinks() throws Exception {
        MvcResult result = mockMvc.perform(get("/events")
                        .with(user(organizerDetails)))
                .andExpect(status().isOk())
                .andReturn();

        String html = result.getResponse().getContentAsString();
        assertThat(html).contains("Create Event");
        assertThat(html).contains("Organizer");
        assertThat(html).contains(organizer.getEmail());
        assertThat(html).doesNotContain("My Reservations");
    }

    // ==========================================
    // 3. Full End-to-End Browser Flow (Zero JavaScript)
    // ==========================================

    @Test
    @DisplayName("Complete customer journey: Register -> Login -> Browse -> Register Event -> Hold Seat -> Confirm -> Booked")
    void fullCustomerFlow_endToEndWithoutJavaScript() throws Exception {
        String testEmail = "webflow_" + UUID.randomUUID().toString().substring(0, 8) + "@test.com";

        // Step 1: Submit web registration form
        mockMvc.perform(post("/register")
                        .with(csrf())
                        .param("email", testEmail)
                        .param("password", "secretPassword123")
                        .param("role", "CUSTOMER"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login"));

        // Step 2: Form Login
        MvcResult loginResult = mockMvc.perform(post("/login")
                        .with(csrf())
                        .param("username", testEmail)
                        .param("password", "secretPassword123"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/events"))
                .andReturn();

        MockHttpSession session = (MockHttpSession) loginResult.getRequest().getSession();
        assertThat(session).isNotNull();

        // Step 3: Browse Events list
        mockMvc.perform(get("/events").session(session))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString(testEvent.getName())));

        // Step 4: View Event detail
        mockMvc.perform(get("/events/" + testEvent.getId()).session(session))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Register for Event")));

        // Step 5: Register for Event via Form POST
        mockMvc.perform(post("/events/" + testEvent.getId() + "/register")
                        .session(session)
                        .with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/events/" + testEvent.getId()));

        // Step 6: View Session Seat Map (Seat should be AVAILABLE)
        mockMvc.perform(get("/sessions/" + testSession.getId()).session(session))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("seat-available")));

        // Step 7: Form POST to Hold Seat (Simulates clicking seat button in pure HTML)
        MvcResult holdResult = mockMvc.perform(post("/events/" + testEvent.getId() + "/seats/" + testSeat.getId() + "/hold")
                        .session(session)
                        .with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andReturn();

        String redirectedConfirmUrl = holdResult.getResponse().getRedirectedUrl();
        assertThat(redirectedConfirmUrl).startsWith("/reservations/").endsWith("/confirm");

        // Step 8: View Confirmation Ticket Stub
        mockMvc.perform(get(redirectedConfirmUrl).session(session))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Official Conference Pass")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Order summary")));

        // Extract reservation ID from URL
        String resIdStr = redirectedConfirmUrl.replace("/reservations/", "").replace("/confirm", "");
        Long reservationId = Long.parseLong(resIdStr);

        // Step 9: Form POST to Confirm Reservation
        mockMvc.perform(post("/reservations/" + reservationId + "/confirm")
                        .session(session)
                        .with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/reservations/my"));

        // Step 10: View My Reservations (Ticket confirmed)
        mockMvc.perform(get("/reservations/my").session(session))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Confirmed")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString(testEvent.getName())));

        // Step 11: Re-visit Seat Map -> Seat must now be reflected as BOOKED
        mockMvc.perform(get("/sessions/" + testSession.getId()).session(session))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("seat-yours")));

        // Database verification
        Reservation dbReservation = reservationRepository.findById(reservationId).orElseThrow();
        assertThat(dbReservation.getStatus()).isEqualTo(Reservation.Status.CONFIRMED);

        Seat dbSeat = seatRepository.findById(testSeat.getId()).orElseThrow();
        assertThat(dbSeat.getStatus()).isEqualTo(Seat.SeatStatus.BOOKED);
    }

    @Test
    @DisplayName("Reservation ownership: Customer B cannot view or confirm Customer A's held reservation")
    void reservationOwnership_crossUserAttack_isBlocked() throws Exception {
        // Customer A holds a seat
        registrationService.registerForEvent(testEvent.getId(), customer.getId());
        Seat seatForHold = seatRepository.save(Seat.builder()
                .session(testSession)
                .section("B")
                .rowLabel("1")
                .seatNumber(99)
                .status(Seat.SeatStatus.AVAILABLE)
                .build());
        Reservation holdA = reservationService.holdSeat(seatForHold.getId(), customer.getId());

        // Create Customer B
        User customerB = userRepository.findByEmail("customerB@seatreserve.dev")
                .orElseGet(() -> userRepository.save(User.builder()
                        .email("customerB@seatreserve.dev")
                        .passwordHash(passwordEncoder.encode("password123"))
                        .role(User.Role.CUSTOMER)
                        .build()));
        AppUserDetails customerBDetails = AppUserDetails.from(customerB);

        // 1. Customer B attempts GET /reservations/{id}/confirm -> redirected with error
        mockMvc.perform(get("/reservations/" + holdA.getId() + "/confirm")
                        .with(user(customerBDetails)))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/reservations/my"))
                .andExpect(flash().attribute("errorMessage", org.hamcrest.Matchers.containsString("Access denied")));

        // 2. Customer B attempts POST /reservations/{id}/confirm -> blocked and redirected with error
        mockMvc.perform(post("/reservations/" + holdA.getId() + "/confirm")
                        .with(user(customerBDetails))
                        .with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/reservations/my"))
                .andExpect(flash().attribute("errorMessage", org.hamcrest.Matchers.containsString("Access denied")));

        // 3. Customer B attempts REST API POST /api/v1/reservations/{id}/confirm -> 403 Forbidden RFC 9457
        mockMvc.perform(post("/api/v1/reservations/" + holdA.getId() + "/confirm")
                        .header("Idempotency-Key", "attack-key-" + UUID.randomUUID())
                        .with(user(customerBDetails))
                        .with(csrf()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.title").value("Access denied"));

        // Verify Customer A's reservation is still PENDING and seat is still HELD
        Reservation currentRes = reservationRepository.findById(holdA.getId()).orElseThrow();
        assertThat(currentRes.getStatus()).isEqualTo(Reservation.Status.PENDING);
        assertThat(currentRes.getUser().getId()).isEqualTo(customer.getId());

        Seat currentSeat = seatRepository.findById(seatForHold.getId()).orElseThrow();
        assertThat(currentSeat.getStatus()).isEqualTo(Seat.SeatStatus.HELD);
    }

    @Test
    @DisplayName("A missing event renders the HTML 404 page, not a JSON error body")
    void missingEvent_rendersHtmlNotFoundPage() throws Exception {
        mockMvc.perform(get("/events/999999999").with(user(AppUserDetails.from(customer))))
                .andExpect(status().isNotFound())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Page not found")));
    }

    @Test
    @DisplayName("Cancelling a hold marks it CANCELLED and frees the seat immediately")
    void cancelHold_releasesSeat() throws Exception {
        registrationService.registerForEvent(testEvent.getId(), customer.getId());
        Seat seat = seatRepository.save(Seat.builder()
                .session(testSession)
                .section("C")
                .rowLabel("1")
                .seatNumber(7)
                .status(Seat.SeatStatus.AVAILABLE)
                .build());
        Reservation hold = reservationService.holdSeat(seat.getId(), customer.getId());

        mockMvc.perform(post("/reservations/" + hold.getId() + "/cancel")
                        .with(user(AppUserDetails.from(customer)))
                        .with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/reservations/my"));

        assertThat(reservationRepository.findById(hold.getId()).orElseThrow().getStatus())
                .isEqualTo(Reservation.Status.CANCELLED);
        assertThat(seatRepository.findById(seat.getId()).orElseThrow().getStatus())
                .isEqualTo(Seat.SeatStatus.AVAILABLE);
    }

    /** Seats and holds are shared between tests through the one customer account, so start clean. */
    private void releaseLeftoverHolds() {
        for (Reservation r : reservationRepository.findByUserIdOrderByHeldAtDesc(customer.getId())) {
            if (r.getStatus() == Reservation.Status.PENDING) {
                reservationService.cancel(r.getId(), customer.getId());
            }
        }
    }

    private Seat newSeat(int number) {
        return seatRepository.save(Seat.builder()
                .session(testSession)
                .section("M")
                .rowLabel("1")
                .seatNumber(number)
                .status(Seat.SeatStatus.AVAILABLE)
                .build());
    }

    @Test
    @DisplayName("Several seats can be held in one request and all land on the same checkout page")
    void multiSeatHold_holdsEverySeat() throws Exception {
        releaseLeftoverHolds();
        registrationService.registerForEvent(testEvent.getId(), customer.getId());
        Seat a = newSeat(1);
        Seat b = newSeat(2);
        Seat c = newSeat(3);

        mockMvc.perform(post("/reservations/hold")
                        .with(user(customerDetails))
                        .with(csrf())
                        .param("sessionId", testSession.getId().toString())
                        .param("seatId", a.getId().toString(), b.getId().toString(), c.getId().toString()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/reservations/checkout/" + testSession.getId()));

        for (Seat seat : List.of(a, b, c)) {
            assertThat(seatRepository.findById(seat.getId()).orElseThrow().getStatus())
                    .isEqualTo(Seat.SeatStatus.HELD);
        }
        assertThat(reservationRepository.countByUserIdAndStatus(customer.getId(), Reservation.Status.PENDING))
                .isEqualTo(3);

        mockMvc.perform(get("/reservations/checkout/" + testSession.getId()).with(user(customerDetails)))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Order summary")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Seat 3")));
    }

    @Test
    @DisplayName("A multi-seat hold is all or nothing: one taken seat means none are held")
    void multiSeatHold_isAllOrNothing() throws Exception {
        releaseLeftoverHolds();
        registrationService.registerForEvent(testEvent.getId(), customer.getId());
        Seat free = newSeat(1);
        Seat taken = newSeat(2);
        taken.setStatus(Seat.SeatStatus.HELD);
        seatRepository.save(taken);

        mockMvc.perform(post("/reservations/hold")
                        .with(user(customerDetails))
                        .with(csrf())
                        .param("sessionId", testSession.getId().toString())
                        .param("seatId", free.getId().toString(), taken.getId().toString()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/sessions/" + testSession.getId()))
                .andExpect(flash().attributeExists("errorMessage"));

        assertThat(seatRepository.findById(free.getId()).orElseThrow().getStatus())
                .isEqualTo(Seat.SeatStatus.AVAILABLE);
        assertThat(reservationRepository.countByUserIdAndStatus(customer.getId(), Reservation.Status.PENDING))
                .isZero();
    }

    // ==========================================
    // Hosted demo payment gateway
    // ==========================================

    /** Holds two seats for the customer and returns their reservations. */
    private List<Reservation> holdTwoSeats() {
        releaseLeftoverHolds();
        registrationService.registerForEvent(testEvent.getId(), customer.getId());
        Seat a = newSeat(1);
        Seat b = newSeat(2);
        return reservationService.holdSeats(List.of(a.getId(), b.getId()), customer.getId());
    }

    /** Presses Pay on the checkout page and returns the id of the gateway order it opened. */
    private String startGatewayOrder(List<Reservation> holds) throws Exception {
        var request = post("/reservations/checkout/" + testSession.getId())
                .with(user(customerDetails))
                .with(csrf());
        for (Reservation hold : holds) {
            request = request.param("reservationId", hold.getId().toString());
        }
        String redirect = mockMvc.perform(request)
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrlPattern("/gateway/checkout/order_*"))
                .andReturn().getResponse().getRedirectedUrl();
        return redirect.substring(redirect.lastIndexOf('/') + 1);
    }

    private org.springframework.test.web.servlet.ResultActions payAtGateway(String orderId, String... fields) throws Exception {
        var request = post("/gateway/checkout/" + orderId + "/pay")
                .with(user(customerDetails))
                .with(csrf());
        for (int i = 0; i < fields.length; i += 2) {
            request = request.param(fields[i], fields[i + 1]);
        }
        return mockMvc.perform(request);
    }

    private org.springframework.test.web.servlet.ResultActions callback(String orderId, String status, String paymentId, String signature) throws Exception {
        return mockMvc.perform(post("/reservations/checkout/" + testSession.getId() + "/gateway-callback")
                .with(user(customerDetails))
                .with(csrf())
                .param("orderId", orderId)
                .param("status", status)
                .param("gatewayPaymentId", paymentId == null ? "" : paymentId)
                .param("signature", signature == null ? "" : signature));
    }

    private void assertHolds(List<Reservation> holds, Reservation.Status expected) {
        for (Reservation hold : holds) {
            assertThat(reservationRepository.findById(hold.getId()).orElseThrow().getStatus()).isEqualTo(expected);
        }
    }

    @Test
    @DisplayName("Pay opens a gateway order instead of charging straight away")
    void pay_opensGatewayPage() throws Exception {
        List<Reservation> holds = holdTwoSeats();
        String orderId = startGatewayOrder(holds);

        assertHolds(holds, Reservation.Status.PENDING);
        assertThat(gatewayOrderRepository.findById(orderId).orElseThrow().getStatus())
                .isEqualTo(GatewayOrder.Status.CREATED);

        mockMvc.perform(get("/gateway/checkout/" + orderId).with(user(customerDetails)))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Payment options")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString(orderId)));
    }

    @Test
    @DisplayName("Paying with the success UPI id books every seat once the shop verifies the signed result")
    void gateway_successBooksEverySeat() throws Exception {
        List<Reservation> holds = holdTwoSeats();
        String orderId = startGatewayOrder(holds);

        payAtGateway(orderId, "method", "upi", "upiId", "success@demo")
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Payment successful")));

        // Paid at the gateway, but nothing is confirmed until the shop has verified the result.
        assertHolds(holds, Reservation.Status.PENDING);
        GatewayOrder paid = gatewayOrderRepository.findById(orderId).orElseThrow();
        assertThat(paid.getStatus()).isEqualTo(GatewayOrder.Status.PAID);

        callback(orderId, "success", paid.getGatewayPaymentId(), demoGatewayService.signatureFor(paid))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/reservations/my"));

        assertHolds(holds, Reservation.Status.CONFIRMED);
        assertThat(gatewayOrderRepository.findById(orderId).orElseThrow().getStatus())
                .isEqualTo(GatewayOrder.Status.COMPLETED);

        // Sending the same result again changes nothing.
        callback(orderId, "success", paid.getGatewayPaymentId(), demoGatewayService.signatureFor(paid))
                .andExpect(redirectedUrl("/reservations/my"));
        assertHolds(holds, Reservation.Status.CONFIRMED);
    }

    @Test
    @DisplayName("A declined card keeps the order open so the customer can try again")
    void gateway_declinedCardCanRetry() throws Exception {
        List<Reservation> holds = holdTwoSeats();
        String orderId = startGatewayOrder(holds);

        payAtGateway(orderId, "method", "card", "cardNumber", "4000 0000 0000 0002",
                "cardExpiry", "12 / 39", "cardCvv", "123", "cardName", "Test Customer")
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("declined by the bank")));

        GatewayOrder order = gatewayOrderRepository.findById(orderId).orElseThrow();
        assertThat(order.getStatus()).isEqualTo(GatewayOrder.Status.CREATED);
        assertThat(order.getAttempts()).isEqualTo(1);
        assertHolds(holds, Reservation.Status.PENDING);

        payAtGateway(orderId, "method", "card", "cardNumber", "4111 1111 1111 1111",
                "cardExpiry", "12 / 39", "cardCvv", "123", "cardName", "Test Customer")
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Payment successful")));
        assertThat(gatewayOrderRepository.findById(orderId).orElseThrow().getStatus())
                .isEqualTo(GatewayOrder.Status.PAID);
    }

    @Test
    @DisplayName("Only the test values are accepted: a real-looking card number is refused and not recorded as an attempt")
    void gateway_refusesNonTestCard() throws Exception {
        List<Reservation> holds = holdTwoSeats();
        String orderId = startGatewayOrder(holds);

        payAtGateway(orderId, "method", "card", "cardNumber", "4242 4242 4242 4242",
                "cardExpiry", "12 / 39", "cardCvv", "123", "cardName", "Someone")
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("This is a test gateway")));

        GatewayOrder order = gatewayOrderRepository.findById(orderId).orElseThrow();
        assertThat(order.getStatus()).isEqualTo(GatewayOrder.Status.CREATED);
        assertThat(order.getAttempts()).isZero();
        assertHolds(holds, Reservation.Status.PENDING);
    }

    @Test
    @DisplayName("Cancelling at the gateway sends the customer back with the seats still on hold")
    void gateway_cancelKeepsHolds() throws Exception {
        List<Reservation> holds = holdTwoSeats();
        String orderId = startGatewayOrder(holds);

        mockMvc.perform(post("/gateway/checkout/" + orderId + "/cancel").with(user(customerDetails)).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Payment cancelled")));

        callback(orderId, "cancelled", null, null)
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/reservations/checkout/" + testSession.getId()))
                .andExpect(flash().attributeExists("errorMessage"));

        assertHolds(holds, Reservation.Status.PENDING);
        assertThat(gatewayOrderRepository.findById(orderId).orElseThrow().getStatus())
                .isEqualTo(GatewayOrder.Status.CLOSED);
    }

    @Test
    @DisplayName("A forged 'success' callback is rejected and books nothing")
    void gateway_forgedCallbackIsRejected() throws Exception {
        List<Reservation> holds = holdTwoSeats();
        String orderId = startGatewayOrder(holds);

        // The order was never paid.
        callback(orderId, "success", "pay_forged0000000", "not-a-real-signature")
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/reservations/checkout/" + testSession.getId()))
                .andExpect(flash().attributeExists("errorMessage"));
        assertHolds(holds, Reservation.Status.PENDING);

        // The order was paid, but the signature is wrong.
        payAtGateway(orderId, "method", "upi", "upiId", "success@demo").andExpect(status().isOk());
        GatewayOrder paid = gatewayOrderRepository.findById(orderId).orElseThrow();
        callback(orderId, "success", paid.getGatewayPaymentId(), "0".repeat(64))
                .andExpect(redirectedUrl("/reservations/checkout/" + testSession.getId()));
        assertHolds(holds, Reservation.Status.PENDING);
    }

    @Test
    @DisplayName("An order can only be opened by the customer it belongs to")
    void gateway_orderBelongsToOneCustomer() throws Exception {
        List<Reservation> holds = holdTwoSeats();
        String orderId = startGatewayOrder(holds);
        User stranger = newCustomer();

        mockMvc.perform(get("/gateway/checkout/" + orderId).with(user(AppUserDetails.from(stranger))))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/gateway/checkout/" + orderId + "/pay")
                        .with(user(AppUserDetails.from(stranger)))
                        .with(csrf())
                        .param("method", "upi").param("upiId", "success@demo"))
                .andExpect(status().isNotFound());
        assertThat(gatewayOrderRepository.findById(orderId).orElseThrow().getStatus())
                .isEqualTo(GatewayOrder.Status.CREATED);
    }

    @Test
    @DisplayName("If the hold runs out while the customer is paying, the payment is refunded and nothing is booked")
    void gateway_holdExpiresWhilePaying() throws Exception {
        List<Reservation> holds = holdTwoSeats();
        String orderId = startGatewayOrder(holds);
        payAtGateway(orderId, "method", "upi", "upiId", "success@demo").andExpect(status().isOk());
        GatewayOrder paid = gatewayOrderRepository.findById(orderId).orElseThrow();

        for (Reservation hold : holds) {
            Reservation stored = reservationRepository.findById(hold.getId()).orElseThrow();
            stored.setExpiresAt(Instant.now().minusSeconds(5));
            reservationRepository.save(stored);
        }

        callback(orderId, "success", paid.getGatewayPaymentId(), demoGatewayService.signatureFor(paid))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/sessions/" + testSession.getId()))
                .andExpect(flash().attributeExists("errorMessage"));

        for (Reservation hold : holds) {
            assertThat(reservationRepository.findById(hold.getId()).orElseThrow().getStatus())
                    .isNotEqualTo(Reservation.Status.CONFIRMED);
        }
        GatewayOrder closed = gatewayOrderRepository.findById(orderId).orElseThrow();
        assertThat(closed.getStatus()).isEqualTo(GatewayOrder.Status.CLOSED);
        assertThat(closed.getFailureReason()).contains("Refunded");

        // The paid page is not shown again for a refunded order.
        mockMvc.perform(get("/gateway/checkout/" + orderId).with(user(customerDetails)))
                .andExpect(status().is3xxRedirection());
    }

    @Test
    @DisplayName("Opening the notifications page marks everything read, and the header badge reflects it")
    void notificationsPage_marksUnreadAsRead() throws Exception {
        for (int i = 0; i < 3; i++) {
            notificationRepository.save(Notification.builder()
                    .user(customer)
                    .type("SEAT_HELD")
                    .message("Unread test notification " + i)
                    .build());
        }
        assertThat(notificationRepository.countByUserIdAndReadFalse(customer.getId())).isGreaterThanOrEqualTo(3);

        mockMvc.perform(get("/notifications").with(user(customerDetails)))
                .andExpect(status().isOk())
                .andExpect(model().attribute("unreadNotificationCount", 0L))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Unread test notification 0")));

        assertThat(notificationRepository.countByUserIdAndReadFalse(customer.getId())).isZero();

        mockMvc.perform(get("/notifications/unread-count").with(user(customerDetails)))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"count\":0}"));
    }

    // ==========================================
    // Organizer: bookings, notifications, deletion
    // ==========================================

    private Event newEventWithSeat(String namePrefix, Instant start, Instant sessionEnd) {
        Event event = eventRepository.save(Event.builder()
                .name(namePrefix + " " + UUID.randomUUID())
                .venue("Test Hall")
                .startTime(start)
                .organizer(organizer)
                .build());
        Session session = sessionRepository.save(Session.builder()
                .event(event)
                .title("Opening session")
                .startTime(start)
                .endTime(sessionEnd)
                .capacity(1)
                .price(new java.math.BigDecimal("25.00"))
                .build());
        seatRepository.save(Seat.builder()
                .session(session)
                .section("Z")
                .rowLabel("1")
                .seatNumber(1)
                .status(Seat.SeatStatus.AVAILABLE)
                .build());
        return event;
    }

    private Seat firstSeatOf(Event event) {
        Session session = sessionRepository.findByEventId(event.getId()).get(0);
        return seatRepository.findBySessionId(session.getId()).get(0);
    }

    @Test
    @DisplayName("The organizer is notified when a customer registers and when they hold seats")
    void organizerIsNotifiedOfCustomerActivity() throws Exception {
        registrationService.registerForEvent(testEvent.getId(), customer.getId());
        Reservation hold = reservationService.holdSeat(testSeat.getId(), customer.getId());

        java.util.List<Notification> inbox = notificationRepository.findByUserIdOrderByCreatedAtDesc(organizer.getId());
        assertThat(inbox).anyMatch(n -> "ORGANIZER_REGISTRATION".equals(n.getType())
                && n.getMessage().contains(customer.getEmail()) && n.getMessage().contains(testEvent.getName()));
        assertThat(inbox).anyMatch(n -> "ORGANIZER_SEAT_REQUEST".equals(n.getType())
                && n.getMessage().contains(customer.getEmail()));

        reservationService.cancel(hold.getId(), customer.getId());
    }

    @Test
    @DisplayName("The bookings page shows registered customers and what they booked, to the organizer only")
    void bookingsPage_listsCustomers() throws Exception {
        releaseLeftoverHolds();
        registrationService.registerForEvent(testEvent.getId(), customer.getId());
        Reservation hold = reservationService.holdSeat(testSeat.getId(), customer.getId());
        reservationService.confirm(hold.getId(), "confirm-" + UUID.randomUUID(), customer.getId());

        mockMvc.perform(get("/organizer/events/" + testEvent.getId() + "/bookings").with(user(organizerDetails)))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString(customer.getEmail())))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("A-1-1")));

        mockMvc.perform(get("/organizer/events/" + testEvent.getId() + "/bookings").with(user(customerDetails)))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("Deleting an event removes its sessions, seats and bookings, and tells registered customers")
    void organizerDeletesEvent() throws Exception {
        Event event = newEventWithSeat("Delete me", Instant.now().plus(Duration.ofDays(5)), Instant.now().plus(Duration.ofDays(5)).plusSeconds(3600));
        registrationService.registerForEvent(event.getId(), customer.getId());
        Seat seat = firstSeatOf(event);
        Reservation hold = reservationService.holdSeat(seat.getId(), customer.getId());
        reservationService.confirm(hold.getId(), "confirm-" + UUID.randomUUID(), customer.getId());

        mockMvc.perform(post("/organizer/events/" + event.getId() + "/delete")
                        .with(user(organizerDetails))
                        .with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/organizer/events"));

        assertThat(eventRepository.findById(event.getId())).isEmpty();
        assertThat(seatRepository.findById(seat.getId())).isEmpty();
        assertThat(reservationRepository.findById(hold.getId())).isEmpty();
        assertThat(notificationRepository.findByUserIdOrderByCreatedAtDesc(customer.getId()))
                .anyMatch(n -> "EVENT_CANCELLED".equals(n.getType()) && n.getMessage().contains(event.getName()));
    }

    @Test
    @DisplayName("Only the event's own organizer can delete it")
    void deleteEvent_isOwnerOnly() throws Exception {
        User other = userRepository.save(User.builder()
                .email("other-organizer-" + UUID.randomUUID() + "@seatreserve.dev")
                .passwordHash(passwordEncoder.encode("password123"))
                .role(User.Role.ORGANIZER)
                .build());

        mockMvc.perform(post("/organizer/events/" + testEvent.getId() + "/delete")
                        .with(user(AppUserDetails.from(other)))
                        .with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/organizer/events"))
                .andExpect(flash().attributeExists("errorMessage"));
        assertThat(eventRepository.findById(testEvent.getId())).isPresent();

        mockMvc.perform(post("/organizer/events/" + testEvent.getId() + "/delete")
                        .with(user(customerDetails))
                        .with(csrf()))
                .andExpect(status().isForbidden());
        assertThat(eventRepository.findById(testEvent.getId())).isPresent();
    }

    @Test
    @DisplayName("The cleanup removes events that ended before the cutoff and keeps current ones")
    void cleanup_removesOnlyFinishedEvents() {
        Instant threeDaysAgo = Instant.now().minus(Duration.ofDays(3));
        Event finished = newEventWithSeat("Finished", threeDaysAgo, threeDaysAgo.plusSeconds(7200));
        Event upcoming = newEventWithSeat("Upcoming", Instant.now().plus(Duration.ofDays(2)), Instant.now().plus(Duration.ofDays(2)).plusSeconds(7200));
        Seat finishedSeat = firstSeatOf(finished);

        int removed = eventDeletionService.deleteFinishedEvents(Instant.now().minus(Duration.ofDays(1)));

        assertThat(removed).isGreaterThanOrEqualTo(1);
        assertThat(eventRepository.findById(finished.getId())).isEmpty();
        assertThat(seatRepository.findById(finishedSeat.getId())).isEmpty();
        assertThat(eventRepository.findById(upcoming.getId())).isPresent();
    }

    // ==========================================
    // Profile
    // ==========================================

    private User newCustomer() {
        return userRepository.save(User.builder()
                .email("profile-" + UUID.randomUUID() + "@seatreserve.dev")
                .passwordHash(passwordEncoder.encode("password123"))
                .role(User.Role.CUSTOMER)
                .build());
    }

    @Test
    @DisplayName("The profile page loads for customers and organizers")
    void profilePage_loads() throws Exception {
        mockMvc.perform(get("/profile").with(user(customerDetails)))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Tickets booked")));
        mockMvc.perform(get("/profile").with(user(organizerDetails)))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Revenue")));
    }

    @Test
    @DisplayName("Saving the profile stores the name and phone")
    void profile_saves() throws Exception {
        User user = newCustomer();
        mockMvc.perform(post("/profile")
                        .with(user(AppUserDetails.from(user)))
                        .with(csrf())
                        .param("fullName", "  Asha Verma ")
                        .param("phone", "+91 98765 43210")
                        .param("about", "Loves conferences"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/profile"));

        User saved = userRepository.findById(user.getId()).orElseThrow();
        assertThat(saved.getFullName()).isEqualTo("Asha Verma");
        assertThat(saved.getPhone()).isEqualTo("+91 98765 43210");
    }

    @Test
    @DisplayName("Changing the password needs the current one and a matching confirmation")
    void profile_changesPassword() throws Exception {
        User user = newCustomer();

        mockMvc.perform(post("/profile/password")
                        .with(user(AppUserDetails.from(user)))
                        .with(csrf())
                        .param("currentPassword", "wrong-password")
                        .param("newPassword", "brand-new-1")
                        .param("confirmPassword", "brand-new-1"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("current password is incorrect")));

        mockMvc.perform(post("/profile/password")
                        .with(user(AppUserDetails.from(user)))
                        .with(csrf())
                        .param("currentPassword", "password123")
                        .param("newPassword", "brand-new-1")
                        .param("confirmPassword", "different"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("don&#39;t match")));

        mockMvc.perform(post("/profile/password")
                        .with(user(AppUserDetails.from(user)))
                        .with(csrf())
                        .param("currentPassword", "password123")
                        .param("newPassword", "brand-new-1")
                        .param("confirmPassword", "brand-new-1"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/profile"));

        assertThat(passwordEncoder.matches("brand-new-1",
                userRepository.findById(user.getId()).orElseThrow().getPasswordHash())).isTrue();
    }
}
