<div align="center">

# SeatPulse

### Hold. Pay. Sit.

Event ticketing where two people never get the same seat.

[**Live demo**](https://seat-pulse.vercel.app)

![Java](https://img.shields.io/badge/Java-21-f89820?style=flat-square)
![Spring Boot](https://img.shields.io/badge/Spring_Boot-3.5-6db33f?style=flat-square)
![RabbitMQ](https://img.shields.io/badge/RabbitMQ-ff6600?style=flat-square)
![Redis](https://img.shields.io/badge/Redis-dc382d?style=flat-square)
![MySQL](https://img.shields.io/badge/MySQL-4479a1?style=flat-square)
![React](https://img.shields.io/badge/React-61dafb?style=flat-square&logoColor=black)

</div>

<!-- Add a demo GIF here once you have one: save it as docs/demo.gif, then use
     ![demo](docs/demo.gif) -->

---

## What makes it tick

| | |
|---|---|
| **Race-proof seats** | Optimistic locking (`@Version`). If two users grab one seat, the loser gets a `409` |
| **Self-healing holds** | A seat held for 5 minutes goes back on sale on its own, using a RabbitMQ TTL queue |
| **Fast seat maps** | Cached in Redis, refreshed only when a seat changes |
| **Fair access** | Bucket4j limits each user to 5 seat holds per minute |
| **Non-blocking emails** | Tickets, OTPs and cancellations are sent by queue workers |
| **Real logout** | Revoked JWTs are blacklisted in Redis until they expire |
| **Door-ready tickets** | QR codes are scanned by organizers, and a ticket can only be used once |

## Architecture

```mermaid
flowchart TD

subgraph group_client["Ticketing client"]
  node_app["Route application"]
  node_discovery["Event discovery"]
  node_event_details["Event details"]
  node_checkout["Checkout"]
  node_bookings_ui["My bookings"]
  node_admin_ui["Admin tools"]
  node_api["API client"]
end

subgraph group_events["Events and seating"]
  node_event_controller["Event endpoints"]
  node_event_service["Event management"]
  node_event_store[("Event records")]
  node_admin_service["Admin reporting"]
end

subgraph group_booking["Booking and payment"]
  node_seat_controller["Seat endpoints"]
  node_seat_service["Seat and booking logic"]
  node_seat_store[("Seat records")]
  node_payment_controller["Payment endpoints"]
end

subgraph group_identity["Identity and access"]
  node_auth_store["Session state"]
  node_user_controller["User endpoints"]
  node_user_service["Registration and login"]
  node_user_store[("User records")]
end

subgraph group_async["Async operations"]
  node_notifications["Notification workers"]
  node_seat_lock_queue["Seat lock expiry"]
end

node_visitor(("Attendee / organizer"))
node_razorpay["Razorpay"]
node_rabbit["RabbitMQ"]

node_visitor -->|"uses"| node_app
node_app -->|"routes to"| node_discovery
node_app -->|"routes to"| node_event_details
node_app -->|"routes to"| node_checkout
node_app -->|"routes to"| node_bookings_ui
node_app -->|"routes to"| node_admin_ui
node_discovery -.->|"requests data"| node_api
node_event_details -.->|"requests data"| node_api
node_checkout -.->|"submits booking"| node_api
node_bookings_ui -.->|"loads bookings"| node_api
node_admin_ui -.->|"admin requests"| node_api
node_api -.->|"HTTP requests"| node_event_controller
node_api -.->|"HTTP requests"| node_seat_controller
node_api -.->|"HTTP requests"| node_payment_controller
node_api -.->|"HTTP requests"| node_user_controller
node_api -->|"uses session"| node_auth_store
node_event_controller -->|"delegates"| node_event_service
node_event_service -->|"queries and saves"| node_event_store
node_event_service -->|"generates seats"| node_seat_service
node_event_controller -->|"seat operations"| node_seat_service
node_seat_controller -->|"delegates"| node_seat_service
node_seat_service -->|"reads and writes"| node_seat_store
node_seat_service -->|"refunds payments"| node_razorpay
node_payment_controller -.->|"confirms booking"| node_seat_service
node_payment_controller -.->|"verifies payment"| node_razorpay
node_user_controller -->|"delegates"| node_user_service
node_user_service -->|"reads and saves"| node_user_store
node_user_service -.->|"issues session token"| node_auth_store
node_seat_service -.->|"schedules expiry"| node_seat_lock_queue
node_seat_lock_queue -.->|"queues expiry"| node_rabbit
node_event_service -->|"sends cancellations"| node_rabbit
node_rabbit -.->|"delivers messages"| node_notifications
node_seat_controller -.->|"requests statistics"| node_admin_service
node_admin_service -->|"aggregates bookings"| node_seat_store
node_admin_service -->|"counts events"| node_event_store

classDef toneBlue fill:#dbeafe,stroke:#2563eb,stroke-width:1.5px,color:#172554
classDef toneAmber fill:#fef3c7,stroke:#d97706,stroke-width:1.5px,color:#78350f
classDef toneMint fill:#dcfce7,stroke:#16a34a,stroke-width:1.5px,color:#14532d
classDef toneRose fill:#ffe4e6,stroke:#e11d48,stroke-width:1.5px,color:#881337
classDef toneIndigo fill:#e0e7ff,stroke:#4f46e5,stroke-width:1.5px,color:#312e81
class node_app,node_discovery,node_event_details,node_checkout,node_bookings_ui,node_admin_ui,node_api toneBlue
class node_event_controller,node_event_service,node_event_store,node_admin_service toneAmber
class node_seat_controller,node_seat_service,node_seat_store,node_payment_controller toneMint
class node_auth_store,node_user_controller,node_user_service,node_user_store toneRose
class node_notifications,node_seat_lock_queue,node_visitor,node_razorpay,node_rabbit toneIndigo
```

## How a seat moves

```mermaid
stateDiagram-v2
    [*] --> AVAILABLE
    AVAILABLE --> LOCKED : user holds seat
    LOCKED --> AVAILABLE : 5 minutes pass
    LOCKED --> BOOKED : order confirmed
    BOOKED --> AVAILABLE : ticket cancelled
    BOOKED --> CHECKED_IN : scanned at entry


## Features

- **Attendees:** browse by city and category, pick seats, pay with Razorpay (test mode), get a QR ticket by email, cancel up to 48 hours before the event, reset a password with an email OTP
- **Organizers:** build seat maps with aisles and price tiers, see sales and revenue, scan tickets at the door, cancel an event with refunds and emails to everyone affected

## API at a glance

| Area | Endpoints |
|---|---|
| Auth | `POST /api/auth/register` · `login` · `logout` · `forgot-password/send-otp` · `verify-otp` · `reset` |
| Events | `GET /api/events/search` · `GET /api/events/event/{id}` · `POST /api/events/addEvent` · `POST /api/events/{id}/seats` · `POST /api/events/{id}/cancel` |
| Seats | `POST /api/seat/lock` · `GET /api/seat/available` · `GET /api/seat/me` · `POST /api/seat/cancel` · `POST /api/seat/confirm-order` |
| Payment | `POST /api/payment/create-order` · `POST /api/payment/verify` |
| Admin | `GET /api/admin/stats` · `POST /api/admin/scan-ticket` |

Full interactive docs are served by Swagger when you run the backend.

## Project layout

```text
seatpulse/
├── Seat_Pulse/          Spring Boot backend
│   └── src/main/java/project/Seat_Pulse/
│       ├── config/      security, JWT filter, Redis, RabbitMQ, rate limit
│       ├── controller/  REST endpoints
│       ├── service/     booking logic, queue producers and consumers
│       ├── repository/  Spring Data JPA
│       └── Entity/      Event, Seat, User
└── seatpulse-ui/        React + TypeScript frontend
```

## Run it locally

You need Java 21, Node 20, Docker and a MySQL database.

```bash
git clone https://github.com/ashwinmahendran-ece/seatpulse.git
cd seatpulse/Seat_Pulse
```

Create `Seat_Pulse/.env`:

```env
DB_URL="jdbc:mysql://localhost:3306/seatpulse"
DB_USERNAME=your_user
DB_PASSWORD=your_password
REDIS_URL=redis://localhost:6379
RABBITMQ_URL=amqp://guest:guest@localhost:5672
JWT_SECRET=base64_string_of_at_least_32_bytes
RAZORPAY_KEY_ID=rzp_test_xxx
RAZORPAY_KEY_SECRET=xxx
BREVO_API_KEY=xxx
MAIL_FROM=you@example.com
MAIL_USERNAME=you@example.com
MAIL_PASSWORD=xxx
```

Backend (macOS, Linux, WSL or Git Bash):

```bash
docker compose up -d redis rabbitmq
set -a; source .env; set +a
./mvnw spring-boot:run -Dmaven.test.skip=true
```

Frontend, in a second terminal:

```bash
cd seatpulse/seatpulse-ui
printf "VITE_API_BASE_URL=http://localhost:8080\nVITE_RAZORPAY_KEY_ID=rzp_test_xxx\n" > .env
npm install && npm run dev
```

Open `http://localhost:5173`. API docs are at `http://localhost:8080/swagger-ui.html`.
For organizer features, register a user, then set `role` to `ADMIN` in the database.

## Tech

Java 21 · Spring Boot 3.5 · Spring Security · JPA · MySQL · Redis · RabbitMQ · Razorpay · Brevo · React · TypeScript · Vite · Tailwind · Docker · Render · Vercel

The frontend was built with AI assistance. The backend is my focus.

## Roadmap

- [ ] Confirm bookings only after server-side Razorpay signature verification
- [ ] Calculate the payment amount on the server
- [ ] Let only an event's own organizer edit or cancel it
- [ ] Limit OTP attempts
- [ ] Refresh the tests and run them in CI
- [ ] Publish a load test of concurrent seat locking

## Contributing

Issues and pull requests are welcome. The roadmap is a good place to start.

---

<div align="center">

Built by [Ashwin M P](https://github.com/ashwinmahendran-ece)

If this helped you understand seat locking or message queues, a ⭐ helps others find it.

</div>
