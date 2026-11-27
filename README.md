<h1 align="center">EventHub</h1>

<p align="center">
  Event booking with a live seat map, concurrency-safe seat holds and a single checkout for several seats.
</p>

<p align="center">
  <img alt="Java 21" src="https://img.shields.io/badge/Java-21-orange?logo=openjdk&logoColor=white">
  <img alt="Spring Boot 3.3" src="https://img.shields.io/badge/Spring%20Boot-3.3-6DB33F?logo=springboot&logoColor=white">
  <img alt="PostgreSQL 16" src="https://img.shields.io/badge/PostgreSQL-16-4169E1?logo=postgresql&logoColor=white">
  <img alt="Thymeleaf" src="https://img.shields.io/badge/Thymeleaf-server--rendered-005F0F?logo=thymeleaf&logoColor=white">
  <img alt="Flyway" src="https://img.shields.io/badge/Flyway-V1%E2%80%93V9-CC0200?logo=flyway&logoColor=white">
</p>

---

## Table of contents

1. [Overview](#overview)
2. [Features](#features)
3. [Tech stack](#tech-stack)
4. [Architecture](#architecture)
5. [Backend components](#backend-components)
6. [Booking a ticket: end-to-end lifecycle](#booking-a-ticket-end-to-end-lifecycle)
7. [How double booking is prevented](#how-double-booking-is-prevented)
8. [Data model](#data-model)
9. [Roles and security](#roles-and-security)
10. [Web pages](#web-pages)
11. [REST API](#rest-api)
12. [Notifications](#notifications)
13. [Background jobs](#background-jobs)
14. [Getting started](#getting-started)
15. [Configuration](#configuration)
16. [Testing](#testing)
17. [Project structure](#project-structure)
18. [Design notes](#design-notes)
19. [Known limitations](#known-limitations)

---

## Overview

EventHub lets organizers publish events with sessions and seating, and lets attendees register, choose their own seats on a live seat map, and pay. The hard part is the moment several people click the same seat at once. A seat is never given to two people.

The app has two front doors on top of the same services:

- a **server-rendered web UI** (Spring MVC + Thymeleaf) in a black, white and gold theme with light and dark modes;
- a **JSON REST API** under `/api/v1`, documented with Swagger UI.

> [!NOTE]
> Payments go through a **simulated gateway** (configurable delay and decline rate). No real card is ever charged.

## Features

**Customers**

- Browse upcoming and past events, with search.
- Register for an event, then pick **one or more seats** from the seat map.
- Hold several seats in one step and pay for all of them with **one charge**.
- See a live countdown on the hold, remove a seat, add more, or release everything.
- View tickets, holds waiting for payment, and expired or cancelled holds.
- In-app notifications; opening the page marks them read and the header badge updates.
- Profile page: name, phone, account figures, change password.

**Organizers**

- Create events, add sessions, and generate seat layouts with several sections.
- Dashboard with registrations, seats booked and revenue for each event.
- **Bookings page** per event: who registered, which seats each person booked, seats on hold, amount paid.
- Notified when customers register, request seats (hold) and complete a booking.
- Delete their own events, with a confirmation page that shows what will be removed.
- Profile page with organization and "about" details.

**Platform**

- All-or-nothing multi-seat holds with a per-user cap.
- Hold expiry sweep and automatic cleanup of finished events.
- Ticket email generation after payment (written to disk in development).
- Light and dark themes (black, white and gold), responsive layout.

## Tech stack

| Layer | Technology |
|---|---|
| Language / runtime | Java 21 |
| Framework | Spring Boot 3.3.4 (Web MVC, Validation, Actuator) |
| Views | Thymeleaf, plain CSS and a small amount of vanilla JavaScript |
| Security | Spring Security: form login and CSRF cookie for pages, JWT for `/api` |
| Persistence | Spring Data JPA (Hibernate), PostgreSQL 16 |
| Migrations | Flyway (`V1` to `V9`) |
| API docs | springdoc-openapi (Swagger UI) |
| Tests | JUnit 5, Mockito, Spring Test (MockMvc), Testcontainers |
| Local infrastructure | Docker Compose (PostgreSQL 16, Redis 7) |

Redis is provisioned in `docker-compose.yml` and on the classpath, but no application code uses it yet.

## Architecture

```mermaid
flowchart TB
    subgraph Clients
        B["Browser<br/>Thymeleaf pages"]
        A["API client<br/>JSON + JWT"]
    end

    subgraph App["Spring Boot application"]
        SEC["Spring Security<br/>form login + CSRF for pages, JWT on /api"]
        WC["Page controllers<br/>com.seatreserve.web"]
        RC["REST controllers<br/>/api/v1"]
        SVC["Services<br/>event, session, registration,<br/>reservation, payment, organizer, profile"]
        REPO["Spring Data JPA repositories"]
        EVT["Domain events<br/>published, handled after commit"]
        LST["Listeners<br/>notifications, organizer alerts, ticket email"]
        JOB["Scheduled jobs<br/>hold sweep, event cleanup"]
    end

    DB[("PostgreSQL 16<br/>schema owned by Flyway")]
    GW["Payment gateway<br/>simulated"]
    MAIL["target/generated-emails<br/>ticket HTML"]
    REDIS[("Redis<br/>provisioned, unused")]

    B --> SEC
    A --> SEC
    SEC --> WC
    SEC --> RC
    WC --> SVC
    RC --> SVC
    SVC --> REPO --> DB
    SVC -- "called outside any transaction" --> GW
    SVC --> EVT --> LST
    LST --> REPO
    LST --> MAIL
    JOB --> SVC

    style REDIS stroke-dasharray: 5 5
```

Key points:

- Page controllers and REST controllers are thin. Both call the same services, so every rule lives in one place.
- Controllers never expose JPA entities; the API uses DTOs and the pages use small view models.
- Notifications and emails are triggered by domain events **after the transaction commits**, so a mail or notification failure can never undo a payment.
- The payment gateway is called between two short transactions, never inside one that holds a seat lock.

## Backend components

```mermaid
flowchart LR
    subgraph Web["Web layer"]
        WE["WebEventController"]
        WS["WebSessionController"]
        WK["WebCheckoutController"]
        WR["WebReservationController"]
        WO["WebOrganizerController"]
        WP["WebProfileController"]
        WN["WebNotificationController"]
        WA["WebAuthController"]
    end

    subgraph Services["Services"]
        ES["EventService"]
        EC["EventCatalogService"]
        OS["OrganizerService"]
        ED["EventDeletionService"]
        SS["SessionService"]
        RG["RegistrationService"]
        RS["ReservationService"]
        PS["PaymentService"]
        PG["PaymentGatewayService"]
        PF["ProfileService"]
        US["UserService"]
    end

    subgraph Async["Event handlers and jobs"]
        NL["NotificationListener"]
        ON["OrganizerNotificationListener"]
        EM["EmailService"]
        HS["HoldExpirySweepService"]
        EX["EventCleanupService"]
    end

    DB[("PostgreSQL")]

    WE --> ES & EC & SS & RG & OS
    WS --> SS & RG
    WK --> RS & PS
    WR --> RS & PS
    WO --> OS & ED
    WP --> PF & EC & OS
    WA --> US
    WN --> DB

    RS --> RG
    PS --> RS
    PS --> PG
    RS -. "SeatHeld, ReservationConfirmed, HoldExpired" .-> NL
    RG -. "RegistrationCreated" .-> NL
    PS -. "PaymentSucceeded, PaymentFailed" .-> NL
    PS -. "PaymentSucceeded" .-> EM
    RS -. "SeatHeld" .-> ON
    RG -. "RegistrationCreated" .-> ON
    PS -. "PaymentSucceeded" .-> ON
    HS --> RS
    EX --> ED

    ES & EC & SS & RG & RS & PS & OS & ED & PF & US --> DB
    NL & ON --> DB
```

| Package | Responsibility |
|---|---|
| `event` | Events, the list/read model (`EventCatalogService`), organizer stats and booking list (`OrganizerService`), deletion (`EventDeletionService`) |
| `session` | Sessions and seat generation |
| `seat` | Seat entity and the row-locking queries |
| `registration` | Registering a customer for an event (required before any hold) |
| `reservation` | Holds, multi-seat holds, cancel, confirm, expiry |
| `payment` | Single and combined checkout, the simulated gateway |
| `notification` | Stored notifications and the listeners that create them |
| `mail` | Ticket email generation |
| `user` | Users, authentication lookups, profile |
| `security` | JWT handling, user details, entry-point and access-denied handlers |
| `web` | Thymeleaf controllers, forms, `ViewFormatter` (dates, money) and HTML error pages |
| `common` | Shared exceptions and JSON error handling for the REST controllers |
| `scheduling` | Hold-expiry sweep and finished-event cleanup |
| `config` | Security, OpenAPI and other configuration |

## Booking a ticket: end-to-end lifecycle

### The full flow

```mermaid
sequenceDiagram
    autonumber
    actor C as Customer
    actor O as Organizer
    participant W as Web controllers
    participant R as ReservationService
    participant P as PaymentService
    participant DB as PostgreSQL
    participant G as Payment gateway
    participant L as Listeners

    Note over C,L: 1. Register for the event
    C->>W: Register
    W->>DB: Save registration
    DB-->>L: RegistrationCreated (after commit)
    L-->>C: Notification: you are registered
    L-->>O: Notification: new registration

    Note over C,L: 2. Hold seats (all or nothing)
    C->>W: Tick seats on the map, press Hold
    W->>R: holdSeats(seat ids)
    R->>DB: For each seat in id order: SELECT ... FOR UPDATE
    alt every seat is AVAILABLE
        R->>DB: Seats become HELD, reservations PENDING (expire in 5 min)
        DB-->>L: SeatHeld (after commit)
        L-->>C: Notification: seats on hold
        L-->>O: Notification: seats requested
        W-->>C: Checkout page with countdown
    else any seat is taken
        R-->>W: Conflict, nothing was held
        W-->>C: Pick again
    end

    Note over C,L: 3. Pay once for every held seat
    C->>W: Pay
    W->>P: initiateCheckout(reservation ids)
    P->>DB: Transaction 1: validate, create PENDING payments
    P->>G: One charge for the total (no transaction open)
    alt payment approved
        P->>DB: Transaction 2: payments SUCCEEDED, reservations CONFIRMED, seats BOOKED
        DB-->>L: PaymentSucceeded (after commit)
        L-->>C: Notification and ticket email
        L-->>O: Notification: customer booked seats
        W-->>C: Tickets under My Reservations
    else payment declined
        P->>DB: Payments FAILED, holds stay PENDING
        W-->>C: Try again before the timer ends
    end

    Note over C,L: 4. If nobody pays in time
    R->>DB: Sweep job (every 30 s): reservation EXPIRED, seat AVAILABLE
    DB-->>L: HoldExpired (after commit)
    L-->>C: Notification: hold expired
```

### What changes at each step

| Step | Seat | Reservation | Payment |
|---|---|---|---|
| Register | none | none | none |
| Hold | `AVAILABLE` to `HELD` | created as `PENDING`, expires in 5 minutes | none |
| Open checkout | no change | no change | none |
| Pay, approved | `HELD` to `BOOKED` | `PENDING` to `CONFIRMED` | `PENDING` to `SUCCEEDED` |
| Pay, declined | stays `HELD` | stays `PENDING` | `PENDING` to `FAILED` (reset on retry) |
| Release | `HELD` to `AVAILABLE` | `PENDING` to `CANCELLED` | none |
| Hold runs out | `HELD` to `AVAILABLE` | `PENDING` to `EXPIRED` | none |

> [!IMPORTANT]
> Holding a seat only **reserves it for a few minutes**. A seat becomes booked only after payment succeeds. If you hold seats and never pay, the sweep job frees them.

### State machines

```mermaid
stateDiagram-v2
    direction LR

    state "Seat" as S {
        [*] --> AVAILABLE
        AVAILABLE --> HELD: hold
        HELD --> BOOKED: payment succeeds
        HELD --> AVAILABLE: released or expired
    }
```

```mermaid
stateDiagram-v2
    direction LR

    state "Reservation" as RV {
        [*] --> PENDING: seat held
        PENDING --> CONFIRMED: payment succeeds
        PENDING --> EXPIRED: hold runs out
        PENDING --> CANCELLED: user releases
    }
```

```mermaid
stateDiagram-v2
    direction LR

    state "Payment" as PY {
        [*] --> PENDING: checkout starts
        PENDING --> SUCCEEDED: gateway approves
        PENDING --> FAILED: gateway declines
        FAILED --> PENDING: user retries
    }
```

### Multi-seat rules

- Up to **8 seats** per user at a time (`reservation.max-seats-per-booking`), counting seats already on hold.
- All seats in one hold request belong to one session.
- The hold is **all or nothing**: if one seat was just taken, none are held.
- One payment covers every seat. The schema keeps one `payment` row per reservation, but the gateway is called once for the total, and either every seat is confirmed or none are.

## How double booking is prevented

Holding a seat reads the seat row with `SELECT ... FOR UPDATE`. When several requests race for the same seat, PostgreSQL makes the later ones wait. By the time they read the row, the seat is already `HELD`, so they fail with a conflict instead of acting on stale data.

```mermaid
sequenceDiagram
    participant A as Customer A
    participant B as Customer B
    participant DB as PostgreSQL

    A->>DB: Lock seat 42 (FOR UPDATE)
    B->>DB: Lock seat 42 (FOR UPDATE)
    Note over B,DB: B waits for A's transaction
    DB-->>A: Seat is AVAILABLE
    A->>DB: Set HELD, insert reservation, commit
    DB-->>B: Lock released, seat is now HELD
    B-->>B: Conflict, hold rejected
```

Why a row lock and not something else:

- **Optimistic locking** would let the losing request do all its work and fail only at commit.
- **A Redis lock** would add a network hop and a new failure mode for something PostgreSQL already does well.
- The critical section is one short transaction on one table.

For multi-seat holds, seats are locked in **ascending id order**, so two people grabbing overlapping seats cannot deadlock each other. `Seat` and `Reservation` also carry a `@Version` column as a second line of defence.

## Data model

```mermaid
erDiagram
    app_user ||--o{ event : organizes
    event ||--o{ session : has
    session ||--o{ seat : contains
    app_user ||--o{ attendee_registration : registers
    event ||--o{ attendee_registration : receives
    app_user ||--o{ reservation : holds
    seat ||--o{ reservation : reserved_by
    reservation ||--o| payment : paid_by
    app_user ||--o{ notification : receives

    app_user {
        bigint id PK
        string email
        string password_hash
        string role
        string full_name
        string phone
        string organization
        string about
        timestamp created_at
    }
    event {
        bigint id PK
        bigint organizer_id FK
        string name
        string venue
        timestamp start_time
    }
    session {
        bigint id PK
        bigint event_id FK
        string title
        string description
        timestamp start_time
        timestamp end_time
        int capacity
        decimal price
    }
    seat {
        bigint id PK
        bigint session_id FK
        string section
        string row_label
        int seat_number
        string status
        bigint version
    }
    attendee_registration {
        bigint id PK
        bigint event_id FK
        bigint user_id FK
        timestamp registered_at
    }
    reservation {
        bigint id PK
        bigint user_id FK
        bigint seat_id FK
        string status
        timestamp held_at
        timestamp expires_at
        string idempotency_key
        bigint version
    }
    payment {
        bigint id PK
        bigint reservation_id FK
        decimal amount
        string currency
        string status
        string idempotency_key
        timestamp created_at
        timestamp completed_at
    }
    notification {
        bigint id PK
        bigint user_id FK
        string type
        string message
        boolean read
        timestamp created_at
    }
```

Foreign keys cascade from `event` to `session`, `seat` and `attendee_registration`, and from `reservation` to `payment`. `reservation.seat_id` has **no** cascade, so deleting an event removes its reservations first (see [Background jobs](#background-jobs)).

## Roles and security

| Role | Can do |
|---|---|
| Anonymous | Browse events, sessions and seat maps |
| Customer | Register for events, hold seats, pay, see their tickets, notifications and profile |
| Organizer | Create events and sessions, generate seats, see bookings, delete own events, notifications and profile |

- Pages use **form login with a session and a CSRF cookie**. The REST API uses **JWT**.
- Route rules are in `SecurityConfig`; organizer-only pages live under `/organizer/**`.
- Ownership is checked in the service layer, not only by role: an organizer can only manage their own events.
- Passwords are stored with BCrypt.
- Page errors render HTML (`templates/error/*.html`); REST errors return RFC 9457 problem JSON.

## Web pages

| Path | Who | What |
|---|---|---|
| `/events` | everyone | Upcoming and past events, with search |
| `/events/{id}` | everyone | Event details, schedule, registration |
| `/sessions/{id}` | everyone | Live seat map; customers tick seats and hold them together |
| `/reservations/checkout/{sessionId}` | customer | One checkout for every seat held in the session |
| `/reservations/{id}/confirm` | customer | Checkout for a single held seat (older link, still works) |
| `/reservations/my` | customer | Tickets, holds waiting for payment, expired or cancelled holds |
| `/notifications` | signed in | Updates; opening the page marks them read |
| `/profile` | signed in | Details, account figures, change password |
| `/organizer/events` | organizer | Own events with registrations, seats booked, revenue |
| `/organizer/events/new` | organizer | Create an event |
| `/organizer/events/{id}/bookings` | organizer | Registered customers and what each booked |
| `/organizer/events/{id}/delete` | organizer | Confirmation, then delete |
| `/events/{id}/sessions/new` | organizer | Add a session |
| `/sessions/{id}/seats/generate` | organizer | Lay out seats in one or more sections |

## REST API

Base path `/api/v1`. Swagger UI: `http://localhost:8080/swagger-ui.html`.

| Method and path | Who | Purpose |
|---|---|---|
| `POST /auth/register`, `/auth/login`, `/auth/logout` | public | Account and session |
| `GET /auth/me` | signed in | Current user |
| `GET /events`, `GET /events/{eventId}` | public | List and read events |
| `POST /events` | organizer | Create an event |
| `POST /events/{eventId}/register` | customer | Register for an event |
| `GET /events/{eventId}/sessions`, `GET /sessions/{sessionId}` | public | Sessions |
| `POST /events/{eventId}/sessions` | organizer | Create a session |
| `POST /sessions/{sessionId}/seats/generate` | organizer | Generate seats |
| `GET /sessions/{sessionId}/seats` | public | Seats of a session |
| `GET /events/{eventId}/seats` | public | Seats across all sessions (kept for older clients; seat coordinates are only unique per session) |
| `POST /events/{eventId}/seats/{seatId}/hold` | customer | Hold one seat |
| `POST /reservations/{id}/pay` | customer | Pay; `200` on success, `402` if declined |
| `POST /reservations/{id}/confirm` | customer | Pay and return the reservation; fails if declined |

`pay` and `confirm` accept an optional `Idempotency-Key` header. Multi-seat holds and the combined checkout are currently available through the web UI.

## Notifications

| Type | Sent to | When |
|---|---|---|
| `REGISTRATION_CREATED` | customer | Registered for an event |
| `SEAT_HELD` | customer | Seats put on hold (one message listing every seat) |
| `PAYMENT_SUCCEEDED` | customer | Payment received |
| `PAYMENT_FAILED` | customer | Payment declined |
| `RESERVATION_CONFIRMED` | customer | A reservation was confirmed |
| `HOLD_EXPIRED` | customer | A hold ran out |
| `EVENT_CANCELLED` | customer | The organizer deleted an upcoming event |
| `ORGANIZER_REGISTRATION` | organizer | A customer registered |
| `ORGANIZER_SEAT_REQUEST` | organizer | A customer held seats |
| `ORGANIZER_BOOKING` | organizer | A customer completed a booking |

The header badge shows the unread count and refreshes every 30 seconds. Opening `/notifications` marks everything read, and the badge on that same page already shows the new count.

## Background jobs

| Job | Default | What it does |
|---|---|---|
| `HoldExpirySweepService` | every 30 s | Marks `PENDING` reservations past their expiry as `EXPIRED` and frees their seats |
| `EventCleanupService` | hourly, first run after 5 min | Deletes events that are over: last session (or start time if none) ended more than `retention-days` ago |

**Deleting an event**, by an organizer or by the cleanup, removes its sessions, seats, registrations, reservations and payments. Customers lose those tickets from their reservations page. When an organizer deletes an event that has not finished, every registered customer gets an `EVENT_CANCELLED` notification; the automatic cleanup does not notify.

## Getting started

### Prerequisites

- JDK 21
- Docker (for PostgreSQL and Redis)

### Run

```bash
docker compose up -d          # PostgreSQL on localhost:5433, Redis on 6379
./mvnw spring-boot:run        # Flyway creates the schema and, in the dev profile, seeds demo data
```

Open <http://localhost:8080>.

In the dev profile the sign-in page lists these demo accounts:

| Role | Email | Password |
|---|---|---|
| Organizer | `organizer@seatreserve.dev` | `password123` |
| Customer | `customer@seatreserve.dev` | `password123` |

### Build a jar

```bash
./mvnw clean package -DskipTests
java -jar target/seat-reserve-0.1.0.jar
```

### Try the whole flow

1. Sign in as the **customer** and open **DevCon 2026**.
2. Click **Register for Event**, then open a session.
3. Tick two or three seats and press **Hold**.
4. On the checkout page, press **Pay**. The simulated gateway declines about 10% of payments, so try again if it does.
5. Sign in as the **organizer**, open **My Events**, then **Bookings** to see the customer and their seats, and check **Notifications**.

## Configuration

| Property | Default | Purpose |
|---|---|---|
| `reservation.hold-ttl-seconds` | `300` | How long a held seat is kept |
| `reservation.sweep-interval-ms` | `30000` | How often expired holds are released |
| `reservation.max-seats-per-booking` | `8` | Most seats one user can hold at the same time |
| `eventhub.timezone` | `UTC` | Zone for displayed times and for the date fields on organizer forms |
| `eventhub.cleanup.enabled` | `true` | Delete events once they are over |
| `eventhub.cleanup.retention-days` | `1` | Days to keep an event after its last session ended (`0` deletes right away) |
| `eventhub.cleanup.interval-ms` | `3600000` | How often finished events are looked for |
| `payment.gateway.delay-ms` | `500` | Simulated gateway latency |
| `payment.gateway.failure-rate` | `0.1` | Share of payments the simulated gateway declines |
| `jwt.secret` | dev value | **Change it** outside local development |

## Testing

```bash
./mvnw test
```

The integration tests expect PostgreSQL on `localhost:5433` (database `seatreserve_test`). The concurrency tests start their own containers, so Docker must be running.

| Test | Covers |
|---|---|
| `ConcurrentSeatHoldTest`, `ConcurrentGeneratedSeatHoldTest` | 20 threads racing for one seat: exactly one winner |
| `ReservationServiceTest`, `RegistrationPrerequisiteTest` | Hold rules, including the registration requirement |
| `PaymentServiceTest` | Payment success, decline and idempotency |
| `HoldExpirySweepIntegrationTest` | Expired holds are released |
| `SecurityAuthIntegrationTest` | Role rules and authentication |
| `SessionServiceTest`, `SeatGenerationControllerTest` | Sessions and seat generation |
| `WebFrontendIntegrationTest` | Page flows: browsing, holds, multi-seat checkout, cancel, notifications, organizer bookings and deletion, cleanup, profile |
| `EmailServiceTest`, `ObservabilityAndLoggingIntegrationTest` | Ticket email and logging |

## Project structure

```text
seatreserve/
├── docker-compose.yml
├── pom.xml
├── docs/logging.md
├── dockersetup.md                  Docker notes for Windows
├── skills/                         Learning notes kept alongside the code
└── src/
    ├── main/
    │   ├── java/com/seatreserve/
    │   │   ├── event/              events, catalog read model, organizer stats, deletion
    │   │   ├── session/            sessions, seat generation
    │   │   ├── seat/               seat entity and locking queries
    │   │   ├── registration/
    │   │   ├── reservation/        holds, cancel, confirm
    │   │   ├── payment/            checkout and simulated gateway
    │   │   ├── notification/       notifications and listeners
    │   │   ├── mail/               ticket email
    │   │   ├── user/               users and profile
    │   │   ├── security/           JWT, user details, handlers
    │   │   ├── web/                Thymeleaf controllers and forms
    │   │   ├── scheduling/         expiry sweep, event cleanup
    │   │   ├── config/
    │   │   └── common/             exceptions, REST error handling, domain events
    │   └── resources/
    │       ├── db/migration/       V1 to V9
    │       ├── templates/          Thymeleaf pages, error pages, email
    │       ├── static/css, js/
    │       └── application.yml
    └── test/java/com/seatreserve/  unit, integration and concurrency tests
```

## Design notes

- **Migrations are append-only.** Never edit an existing file in `db/migration`; Flyway checksums them. Change the schema with a new `V<n>__description.sql`.
- **Hibernate only validates the schema** (`ddl-auto: validate`) and `open-in-view` is off, so the database schema belongs to Flyway and lazy loading never leaks into views.
- **Times** are stored as UTC instants. `ViewFormatter` is the single place that decides which zone people see, and organizer forms read dates in that same zone.
- **Errors**: `GlobalExceptionHandler` returns JSON only for `@RestController` classes; `WebExceptionHandler` renders HTML error pages for the page controllers.
- **Idempotency**: holds carry a generated key; payments accept an `Idempotency-Key`, and a repeated checkout submit returns the earlier result.

## Known limitations

- Payments are simulated. A real gateway would need refunds, and today a hold that expires in the short window between gateway approval and confirmation rolls back the confirmation.
- No mail server is configured; ticket emails are written to `target/generated-emails/`.
- Redis is provisioned but not used.
- `/events` loads and filters events in memory, which is fine at this scale but not for thousands of events.
- Anyone can pick the Organizer role when registering, which suits a demo but not production.
- Deleting an event is a hard delete. There is no history or undo.
- Multi-seat holds and the combined checkout are not exposed through the REST API yet.
