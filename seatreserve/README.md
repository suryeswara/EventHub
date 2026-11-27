# EventHub (seat-reserve)

An event booking app where attendees pick their own seat and two people can never end up with the same one. It has a server-rendered web UI (Thymeleaf) and a JSON REST API on top of the same services.

## What it does

- Organizers create events, add sessions, and lay out the seats for each session. They can see who registered and booked what, get notified when customers register, request seats or book, and delete their own events.
- Events that are over are deleted automatically (see `eventhub.cleanup.*` below).
- Customers and organizers each have a profile page with their details, a few account figures and password change.
- Attendees register for an event, choose a seat on the seat map, and pay within the hold window.
- A held seat is kept for 5 minutes, and nothing is booked until payment succeeds. After that a background job releases it.
- Attendees can hold several seats of one session in one step and pay for all of them with a single charge.
- Attendees get in-app notifications, and a ticket email is generated after payment.
- The UI has a light and a dark theme (toggle in the header, follows the system setting by default).

Payments go through a simulated gateway (configurable delay and failure rate). No real card is charged.

## Pages

| Path | Who | What |
|---|---|---|
| `/events` | everyone | Upcoming and past events, with search |
| `/events/{id}` | everyone | Event details, schedule, registration |
| `/sessions/{id}` | everyone | Live seat map; customers tick one or more seats and hold them together |
| `/reservations/checkout/{sessionId}` | customer | One checkout for every seat held in the session: countdown, remove a seat, pay once or release all |
| `/reservations/{id}/confirm` | customer | Checkout for a single held seat (older link, still works) |
| `/reservations/my` | customer | Tickets, holds waiting for payment, expired holds |
| `/notifications` | signed in | Registration, hold and payment updates. Opening the page marks them read |
| `/organizer/events` | organizer | Events you run, with registrations, seats booked and revenue |
| `/organizer/events/{id}/bookings` | organizer | Registered customers, the seats each booked, seats on hold, amount paid |
| `/organizer/events/{id}/delete` | organizer | Confirmation page, then deletes the event and everything under it |
| `/profile` | signed in | Name, phone, organization (organizers), account figures, change password |
| `/organizer/events/new`, `/events/{id}/sessions/new`, `/sessions/{id}/seats/generate` | organizer | Create an event, add a session, generate seats |

The REST API lives under `/api/v1`. Swagger UI is at `/swagger-ui.html`.

## How double booking is prevented

Holding a seat reads the seat row with `SELECT ... FOR UPDATE`. When several requests race for the same seat, Postgres makes the later ones wait. By the time they read the row it is already `HELD`, so they fail with a conflict instead of acting on stale data.

I chose a database row lock over optimistic locking or a Redis lock because the critical section is one short transaction on one table. Optimistic locking would let the losing request do all its work and fail at commit. A Redis lock would add a network hop and a new failure mode for something Postgres already does.

`ConcurrentSeatHoldTest` runs 20 threads at one seat against a real Postgres container and asserts exactly one winner and 19 conflicts. `ConcurrentGeneratedSeatHoldTest` does the same for seats created by the generator.

## Stack

Java 21, Spring Boot 3.3, Spring MVC with Thymeleaf, Spring Security (form login for pages, JWT for `/api`), Spring Data JPA, PostgreSQL, Flyway, springdoc-openapi, JUnit 5 and Testcontainers.

Redis is in the dependencies and `docker-compose.yml`, but the application code does not use it yet.

## Run it

```bash
docker compose up -d          # Postgres on localhost:5433, Redis on 6379
./mvnw spring-boot:run        # Flyway creates the schema and, in the dev profile, seeds demo data
```

Open http://localhost:8080. In the dev profile the sign-in page lists the demo accounts.

Build a jar with `./mvnw clean package -DskipTests` and run `java -jar target/seat-reserve-0.1.0.jar`.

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
| `payment.gateway.delay-ms` / `failure-rate` | `500` / `0.1` | Simulated gateway latency and decline rate |
| `jwt.secret` | dev value | Change it outside local development |

## Tests

```bash
./mvnw test
```

The integration tests expect Postgres on `localhost:5433` (database `seatreserve_test`). The concurrency tests start their own containers, so Docker must be running.

## Notes

- Deleting an event, by hand or through the cleanup, also deletes its bookings and payments. Customers lose those tickets from their reservations page. Registered customers are notified when an upcoming event is deleted by its organizer; cleanup of finished events does not notify.
- The theme is black, white and gold (Playfair Display for headings, Inter for text), with a light and a dark mode.
- Never edit an existing file in `src/main/resources/db/migration`. Flyway checksums them, so change the schema with a new `V<n>__...sql` file.
- JSON errors follow RFC 9457 and apply only to `@RestController` classes. Page controllers render `templates/error/*.html` instead.
- More detail: `docs/logging.md` for logging and `dockersetup.md` for Docker on Windows.
