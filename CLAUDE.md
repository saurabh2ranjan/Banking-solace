# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project Overview. Seven Spring Boot services: an API Gateway (JWT auth, rate limiting, circuit breaking) and a Saga Orchestrator front five domain services that communicate via Solace topics (Spring Cloud Stream / StreamBridge).

| Service | Port | Database | Exposed |
|---------|------|----------|---------|
| api-gateway | 8888 | None | Yes — single entry point |
| saga-orchestrator | 8086 | PostgreSQL (saga_db) | No — called by gateway only |
| account-service | 8081 | PostgreSQL (accounts_db) | No — internal only |
| payment-service | 8082 | PostgreSQL (payments_db) | No — internal only |
| notification-service | 8083 | None (in-memory) | No — internal only |
| audit-service | 8084 | MongoDB (audit_db) | No — internal only |
| routing-service | 8085 | PostgreSQL (routing_db) + Redis | No — internal only |

## Common Commands

### Build
```bash
# Step 1: Install the shared events library into local Maven repo
# In enterprise, this would be published to Nexus/Artifactory and pulled automatically.
# Locally we simulate that by installing it once:
cd banking-events-common && mvn install -DskipTests

# Step 2: Build each service independently (any order after step 1)
cd account-service      && ./mvnw clean package -DskipTests
cd payment-service      && ./mvnw clean package -DskipTests
cd notification-service && ./mvnw clean package -DskipTests
cd audit-service        && ./mvnw clean package -DskipTests
cd routing-service      && ./mvnw clean package -DskipTests
cd saga-orchestrator    && ./mvnw clean package -DskipTests
cd api-gateway          && ./mvnw clean package -DskipTests
```

### Run
```bash
# Full stack (infrastructure + services) — recommended
docker-compose up --build

# Infrastructure only (Solace, PostgreSQL, MongoDB) — for local service development
# Note: do NOT run this alongside docker-compose up --build; they share the same container names and ports
docker-compose -f infra/docker-compose.yml up -d

# Single service locally (after infrastructure is up)
cd account-service && ./mvnw spring-boot:run

# Single service with H2 in-memory DB (no infrastructure needed)
cd account-service && ./mvnw spring-boot:run -Dspring-boot.run.arguments="--spring.profiles.active=h2"
```

### Test
```bash
# Run tests for a single service
cd account-service && ./mvnw test

# Run a single test class
cd account-service && ./mvnw test -Dtest=AccountServiceTest
```

### End-to-end test (manual — full stack must be running)

Works for both Option A (Docker) and Option B (local dev). Gateway is always on port 8888.

Each account has two identifiers: `id` (UUID, used for GET) and `accountNumber` (ACC-XXXXXXXXXX, human-readable). Always capture `.id` — not `.accountId` or `.accountNumber` — for GET requests.

```bash
# 1. Login and capture JWT (requires jq)
TOKEN=$(curl -s -X POST http://localhost:8888/auth/login \
  -H "Content-Type: application/json" \
  -d '{"username":"alice","password":"alice123"}' | jq -r .token)

# 2. Create two accounts — capture UUID (.id) for GET, accountNumber for display
ALICE=$(curl -s -X POST http://localhost:8888/api/accounts \
  -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"customerName":"Alice","email":"alice@bank.com","accountType":"CHECKING","initialBalance":10000}')
ALICE_ID=$(echo $ALICE | jq -r .id)             # UUID — required for GET /api/accounts/{id}
ALICE_ACC=$(echo $ALICE | jq -r .accountNumber) # ACC-XXXXXXXXXX

BOB=$(curl -s -X POST http://localhost:8888/api/accounts \
  -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"customerName":"Bob","email":"bob@bank.com","accountType":"CHECKING","initialBalance":5000}')
BOB_ID=$(echo $BOB | jq -r .id)

# 3. Initiate payment — accepts either UUID or ACC- number for fromAccountId/toAccountId
curl -s -X POST http://localhost:8888/api/payments \
  -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d "{\"fromAccountId\":\"$ALICE_ID\",\"toAccountId\":\"$BOB_ID\",\"amount\":500,\"description\":\"Rent\"}"
# → expect "status":"COMPLETED"

# 4. Verify Alice's balance reduced — use UUID $ALICE_ID (GET looks up by id, not accountNumber)
curl -s http://localhost:8888/api/accounts/$ALICE_ID -H "Authorization: Bearer $TOKEN"
# → balance should be 9500

# 5. Verify notifications received
curl -s http://localhost:8888/api/notifications -H "Authorization: Bearer $TOKEN"

# 6. Verify audit log (MongoDB — no gateway route for audit-service)
docker exec mongo-audit mongosh -u audit_user -p audit_pass \
  --authenticationDatabase admin audit_db \
  --eval "db.audit_logs.find().sort({timestamp:-1}).limit(5).pretty()"

# 7. Close Alice's account
curl -s -X POST http://localhost:8888/api/accounts/$ALICE_ID/close \
  -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"reason":"Customer request"}'
```

**Log tailing:**
- Option A (Docker): `docker logs -f <service-name>`
- Option B (local dev): logs print directly in each service's terminal

## Architecture

### Request Flow (Writes via Saga Orchestrator)

All write requests enter through the API Gateway and are driven by the Saga Orchestrator:

```
Client → api-gateway:8888 (JWT auth, rate limit, circuit breaker)
              │
              ├── POST /api/payments       → saga-orchestrator:8086 → PaymentSaga
              ├── POST /api/accounts       → saga-orchestrator:8086 → AccountCreateSaga
              └── POST /api/accounts/*/close → saga-orchestrator:8086 → AccountCloseSaga
```

### Request Flow (Reads — direct routing)

```
Client → api-gateway:8888
              │
              ├── GET /api/accounts/**     → account-service:8081
              ├── GET /api/payments/**     → payment-service:8082
              └── GET /api/notifications/** → notification-service:8083
```

### Event-Driven Flow (Solace topics)

Domain services communicate only via Solace topics. The saga-orchestrator subscribes to reply events to correlate saga outcomes.

```
banking/v1/account/created      → published by: account-service  → consumed by: notification-service, audit-service, saga-orchestrator
banking/v1/account/updated      → published by: account-service  → consumed by: audit-service
banking/v1/account/closed       → published by: account-service  → consumed by: notification-service, audit-service, saga-orchestrator
banking/v1/payment/initiated    → published by: payment-service  → consumed by: account-service, audit-service
banking/v1/payment/completed    → published by: account-service  → consumed by: payment-service, notification-service, audit-service, saga-orchestrator
banking/v1/payment/failed       → published by: account-service  → consumed by: payment-service, notification-service, audit-service, saga-orchestrator
banking/v1/routing/updated      → published by: routing-service  → consumed by: account-service, payment-service (no consumer group)
banking/v1/routing/bulk-updated → published by: routing-service  → consumed by: account-service, payment-service (no consumer group)
```

**Payment processing sequence (with gateway + saga orchestrator):**
1. Client → `POST /api/payments` → api-gateway:8888 (validates JWT)
2. gateway → saga-orchestrator:8086 (PaymentSaga starts, saga state = INITIATED)
3. saga-orchestrator → HTTP → payment-service (creates payment record, saga state = PROCESSING)
4. payment-service publishes `PaymentInitiatedEvent` → `banking/v1/payment/initiated`
5. account-service validates balance, debits/credits accounts
6. account-service publishes `PaymentCompletedEvent` or `PaymentFailedEvent`
7. saga-orchestrator receives reply via Solace, completes `CompletableFuture`, persists final state
8. saga-orchestrator returns synchronous response to gateway → client
9. notification-service and audit-service also receive the result independently

### Solace Integration Pattern

Each service uses the same pattern:
- **Publishing**: `AccountEventPublisher` / `PaymentEventPublisher` uses `StreamBridge.send(topic, event)`
- **Subscribing**: `SolaceBindingConfig` defines `Consumer<EventType>` beans; bindings in `application.yml` map function names to topics
- **Consumer groups**: Each service has a named group (e.g., `account-service-group`) for durable subscriptions; audit-service uses wildcard `banking/>` to capture all events

### Event Contracts

Canonical event classes live in `banking-events-common/src/main/java/com/banking/events/`:
- `AccountEvents.java` — AccountCreatedEvent, AccountUpdatedEvent, AccountClosedEvent
- `PaymentEvents.java` — PaymentInitiatedEvent, PaymentCompletedEvent, PaymentFailedEvent

All services depend on this shared module. Do not duplicate event classes locally. `docs/EventContracts.java` is a human-readable reference only — the shared module is the authoritative source.

### Key Design Decisions

- **account-service owns payment execution**: Despite payment-service initiating payments, account-service performs the actual debit/credit logic and owns the completion/failure outcome.
- **notification-service is stateless**: Notifications are stored in-memory (`ConcurrentHashMap`) — data is lost on restart. This is intentional for the demo.
- **audit-service subscribes to everything**: Uses MongoDB for immutable audit logs; consumer group ensures at-least-once delivery for compliance.
- **Dynamic topic routing**: Publisher topic strings are not hardcoded. They are resolved at runtime via `TopicRoutingCache` with a 4-layer fallback: L1 in-memory → L2 Redis → L3 file → L4 application.yml defaults.
- **Shared event contracts**: All cross-service event POJOs live in `banking-events-common`. Routing events (RoutingUpdatedEvent, RoutingBulkUpdatedEvent) remain in routing-service as they are internal to that concern.

## Infrastructure

- **API Gateway**: `http://localhost:8888` — single entry point; all client traffic goes here
- **Solace PubSub+**: `tcp://localhost:55556` (host), `tcp://solace:55555` (internal Docker network), VPN: `banking-vpn`, per-service credentials (set via `.env` — copy `.env.example` → `.env` and fill passwords + `JWT_SECRET`)
- **Solace management UI**: `http://localhost:8080` (admin/admin)
- **PostgreSQL accounts**: `localhost:5432`, db: `accounts_db`, user: `accounts_user`, pass: `accounts_pass`
- **PostgreSQL payments**: `localhost:5433`, db: `payments_db`, user: `payments_user`, pass: `payments_pass`
- **PostgreSQL routing**: `localhost:5434`, db: `routing_db`, user: `routing_user`, pass: `routing_pass`
- **PostgreSQL saga**: `localhost:5435`, db: `saga_db`, user: `saga_user`, pass: `saga_pass`
- **MongoDB**: `localhost:27017`, db: `audit_db`, user: `audit_user`, pass: `audit_pass`
- **Redis**: `localhost:6379` — L2 routing cache + gateway rate limiter store
- **Zipkin**: `http://localhost:9411` — distributed tracing UI
- **Adminer (DB UI)**: `http://localhost:8090` — use container name (e.g. `postgres-accounts`) as server when connecting from Adminer
- **Routing API**: `http://localhost:8085/api/routes` (internal only; not exposed via gateway)

## API Testing

All requests go through the gateway on port **8888**. Obtain a JWT first.

A Postman collection is at `docs/Banking-Microservices.postman_collection.json`.

```bash
# Step 1: Login — get JWT
curl -X POST http://localhost:8888/auth/login \
  -H "Content-Type: application/json" \
  -d '{"username":"alice","password":"alice123"}'
# → {"token":"eyJ...","username":"alice","role":"CUSTOMER"}

# Step 2: Create account (triggers AccountCreateSaga)
curl -X POST http://localhost:8888/api/accounts \
  -H "Authorization: Bearer <token>" \
  -H "Content-Type: application/json" \
  -d '{"customerName":"Alice","email":"alice@bank.com","accountType":"CHECKING","initialBalance":10000}'

# Step 3: Initiate payment (triggers PaymentSaga — synchronous response)
# fromAccountId/toAccountId accepts either UUID (id field) or accountNumber (ACC-XXX)
curl -X POST http://localhost:8888/api/payments \
  -H "Authorization: Bearer <token>" \
  -H "Content-Type: application/json" \
  -d '{"fromAccountId":"<uuid-or-ACC-XXX>","toAccountId":"<uuid-or-ACC-XXX>","amount":500,"description":"Rent"}'

# Read account (direct, no orchestrator)
# Must use UUID from the .id field — NOT the ACC- accountNumber
curl http://localhost:8888/api/accounts/<uuid> \
  -H "Authorization: Bearer <token>"

# View notifications
curl http://localhost:8888/api/notifications \
  -H "Authorization: Bearer <token>"

# View audit logs (via MongoDB — internal only, use docker exec)
docker exec mongodb mongosh -u audit_user -p audit_pass \
  --authenticationDatabase admin audit_db \
  --eval "db.audit_logs.find().sort({timestamp:-1}).limit(5).pretty()"
```

## Tech Stack

- **Java 17**, Spring Boot 3.2.5
- **Spring Cloud Gateway** (reactive/WebFlux) — API gateway with JWT auth, rate limiting, circuit breaking
- **Spring Cloud Stream** with Solace binder for messaging
- **Spring Data JPA** (account-service, payment-service, routing-service, saga-orchestrator) / **Spring Data MongoDB** (audit-service)
- **Redis** — L2 routing cache + gateway rate limiter (Redis token bucket)
- **Resilience4j** — circuit breakers on all gateway routes
- **Micrometer + Zipkin** — distributed tracing across gateway and services
- **JJWT 0.12.3** — HS256 JWT issuance and validation in api-gateway
- **Flyway** — schema migrations for routing-service and saga-orchestrator
- **banking-events-common** — shared Maven module containing all cross-service event POJOs; simulates an enterprise Nexus/Artifactory artifact; install once locally with `cd banking-events-common && mvn install -DskipTests`
- **Docker Compose** for local orchestration; each service Dockerfile installs `banking-events-common` as a build step (simulating Nexus pull)
