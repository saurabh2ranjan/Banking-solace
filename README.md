# Banking Microservices with Solace PubSub+

## Architecture Overview

```
         Client (browser / app / curl)
                      │
                      ▼
        ┌─────────────────────────┐
        │      api-gateway :8888  │  JWT auth · rate limit · circuit breaker · Zipkin
        └──────┬──────────────────┘
               │
       ┌───────┴──────────────────────────────┐
       │ POST (writes)            GET (reads)  │
       ▼                                       │
┌─────────────────┐              ┌─────────────▼────────────────────┐
│ saga-orchestrator│              │  account-service / payment-service│
│    :8086        │              │  notification-service             │
│ PaymentSaga     │              └───────────────────────────────────┘
│ AccountCreateSaga│
│ AccountCloseSaga │
└────────┬────────┘
         │  HTTP calls          ┌──────────────────────────────────────────┐
         ├─► account-service    │           Solace PubSub+  banking-vpn    │
         └─► payment-service    │  banking/v1/account/{created,updated,closed} │
                                │  banking/v1/payment/{initiated,completed,failed}│
                                │  banking/v1/routing/{updated,bulk-updated}     │
                                └──────┬───────────────────────────────────┘
                                       │ events fan out to all subscribers
                          ┌────────────┼───────────────┐
                     ┌────▼────┐  ┌────▼────┐   ┌──────▼──────┐
                     │Notific- │  │  Audit  │   │   routing   │
                     │ ation   │  │ Service │   │  -service   │
                     │  :8083  │  │  :8084  │   │   :8085     │
                     └─────────┘  └─────────┘   └─────────────┘
```

## Services

| Service              | Port | Exposed | Description                                              |
|----------------------|------|---------|----------------------------------------------------------|
| API Gateway          | 8888 | Yes     | Single entry point — JWT auth, rate limiting, circuit breaker |
| Saga Orchestrator    | 8086 | No      | Drives multi-step write workflows (payment, account create/close) |
| Account Service      | 8081 | No      | Manages bank accounts (create, update, close)            |
| Payment Service      | 8082 | No      | Processes payments & transfers                           |
| Notification Service | 8083 | No      | Sends notifications (email/SMS/push)                     |
| Audit Service        | 8084 | No      | Subscribes to ALL events via wildcard topic              |
| Routing Service      | 8085 | No      | Owns topic routing rules — REST API + Redis + audit log  |

## Pub/Sub Event Flow

1. **Account Created** → Account Service publishes `banking/v1/account/created`
   - Notification Service subscribes → sends welcome notification
   - Audit Service subscribes → logs audit trail

2. **Payment Initiated** → Payment Service publishes `banking/v1/payment/initiated`
   - Account Service subscribes → validates & debits account
   - Audit Service subscribes → logs audit trail

3. **Payment Completed** → Account Service publishes `banking/v1/payment/completed`
   - Notification Service subscribes → sends payment confirmation
   - Audit Service subscribes → logs audit trail

4. **Audit Wildcard** → Audit Service subscribes to `banking/v1/>`
   - Captures ALL banking events for compliance

5. **Account Closed** → Account Service publishes `banking/v1/account/closed`
   - Notification Service subscribes → sends closure notification (email includes final balance)
   - Audit Service subscribes → logs immutable audit entry

6. **Route Changed** → Routing Service publishes `banking/v1/routing/updated`
   - Account Service and Payment Service subscribe → update L1 cache + rewrite L3 file

7. **Bulk Route Changed** → Routing Service publishes `banking/v1/routing/bulk-updated`
   - Account Service and Payment Service subscribe → apply all changes via `refreshAll()`, L3 file written once

## Running

### Option A — Full stack (recommended)

Starts all services + infrastructure in one command:

```bash
# One-time setup: create your .env file with Solace passwords and JWT secret
cp .env.example .env
# Edit .env — set a password for each SOLACE_*_PASSWORD variable
# and set JWT_SECRET to a random string of at least 32 characters

docker-compose up --build
```

### Option B — Infrastructure + local services

Run infrastructure first, then each service locally (useful for development and debugging).

> **macOS Sequoia note:** Port 55555 is reserved by the OS. `infra/docker-compose.yml` maps Solace SMF to host port `55556`. The local `application.yml` for each service already uses `tcp://localhost:55556`.

```bash
# ── One-time setup ───────────────────────────────────────────────────────────
# Install the shared events library into local Maven repo.
# In enterprise this would live in Nexus/Artifactory; locally we install it once:
cd banking-events-common && mvn install -DskipTests && cd ..

# Build all services (run from project root, after banking-events-common is installed)
for svc in routing-service account-service payment-service notification-service \
           audit-service saga-orchestrator api-gateway; do
  cd $svc && ./mvnw clean package -DskipTests -q && cd ..
done

# ── Every run ────────────────────────────────────────────────────────────────
# Step 1: Start infrastructure (Solace, PostgreSQL x4, MongoDB, Redis)
docker-compose -f infra/docker-compose.yml up -d

# Step 2: Start routing-service first — publishers resolve topics from it
# (open a new terminal for each service below)
cd routing-service    && ./mvnw spring-boot:run

# Step 3: Start domain services (one terminal each)
cd account-service      && ./mvnw spring-boot:run
cd payment-service      && ./mvnw spring-boot:run
cd notification-service && ./mvnw spring-boot:run
cd audit-service        && ./mvnw spring-boot:run

# Step 4: Start saga-orchestrator (after account-service and payment-service are up)
cd saga-orchestrator    && ./mvnw spring-boot:run

# Step 5: Start api-gateway last (after saga-orchestrator and Redis are ready)
cd api-gateway          && ./mvnw spring-boot:run
```

Wait for each service to log `Started <ServiceName> in X seconds` before starting the next.

> **Note:** Do not run Option A and Option B at the same time — the infra containers share the same names and ports and will conflict.

## Infrastructure & Ports

| Service               | Host Port | Notes                                             |
|-----------------------|-----------|---------------------------------------------------|
| **API Gateway**       | **8888**  | **Single entry point — all client traffic here**  |
| Zipkin (tracing UI)   | 9411      | http://localhost:9411                             |
| Solace Management UI  | 8080      | http://localhost:8080 (admin/admin)               |
| Solace SMF            | 55556     | Mapped from internal port 55555                   |
| PostgreSQL (accounts) | 5432      | accounts_db                                       |
| PostgreSQL (payments) | 5433      | payments_db                                       |
| PostgreSQL (routing)  | 5434      | routing_db                                        |
| PostgreSQL (saga)     | 5435      | saga_db — saga state persistence                  |
| MongoDB (audit)       | 27017     | audit_db                                          |
| Redis                 | 6379      | Routing L2 cache + gateway rate limiter           |
| Routing Service       | 8085      | Internal only — http://localhost:8085/api/routes  |
| Adminer (DB UI)       | 8090      | http://localhost:8090                             |

> account-service (8081), payment-service (8082), notification-service (8083), audit-service (8084), and saga-orchestrator (8086) have **no host port** — they are reachable only within the Docker network via the gateway.

> **macOS note:** Port 55555 is reserved by the OS on macOS Sequoia. The host-side mapping is `55556:55555`. All inter-service communication inside Docker still uses port 55555 — no config changes needed.

## Dynamic Topic Routing

Topic destinations are managed centrally by `routing-service` — no hardcoded topic strings in publisher code.

### How it works

```
Publisher (account-service / payment-service)
  │
  └─► topicRoutingCache.get("ACCOUNT_CREATED")
            │
       L1: in-memory ConcurrentHashMap   ← nanoseconds
            │ miss
       L2: Redis hash routing:rules      ← milliseconds, shared across instances
            │ miss / Redis down
       L3: local JSON file cache         ← always available, survives Redis outage
            │ not found
       L4: application.yml defaults      ← hardcoded last resort, logs ERROR
```

### Routing API

```bash
# View all active routing rules
curl http://localhost:8085/api/routes | python3 -m json.tool

# View a single rule
curl http://localhost:8085/api/routes/ACCOUNT_CREATED

# Update a topic (triggers Redis update + cache invalidation event)
curl -X PUT http://localhost:8085/api/routes/ACCOUNT_CREATED \
  -H "Content-Type: application/json" \
  -d '{"topic":"banking/v2/account/created","changedBy":"ops-team","reason":"v2 migration"}'

# Bulk update multiple routes in one atomic transaction
curl -X PUT http://localhost:8085/api/routes/bulk \
  -H "Content-Type: application/json" \
  -d '{
    "routes": [
      { "eventType": "PAYMENT_COMPLETED", "topic": "banking/v2/payment/completed" },
      { "eventType": "PAYMENT_FAILED",    "topic": "banking/v2/payment/failed" }
    ],
    "changedBy": "ops-team",
    "reason": "v2 migration"
  }'

# View full audit history of route changes
curl http://localhost:8085/api/routes/audit | python3 -m json.tool
```

### Cache invalidation flow

When a route is updated via `PUT /api/routes/{eventType}`:
1. routing-service updates `routing_db` (PostgreSQL)
2. routing-service updates `routing:rules` Redis hash
3. routing-service publishes `RoutingUpdatedEvent` → `banking/v1/routing/updated`
4. account-service and payment-service receive the event → update L1 cache + rewrite L3 file

When routes are bulk-updated via `PUT /api/routes/bulk`:
1–3. Same as above for each changed route (skips no-ops where topic is unchanged)
4. routing-service publishes one `RoutingBulkUpdatedEvent` → `banking/v1/routing/bulk-updated`
5. account-service and payment-service call `refreshAll()` → L3 file written exactly once regardless of batch size

### Routing database (PostgreSQL)

| Field    | Value          |
|----------|----------------|
| Host     | `127.0.0.1`    |
| Port     | `5434`         |
| Database | `routing_db`   |
| Username | `routing_user` |
| Password | `routing_pass` |

```bash
# View all routing rules directly
docker exec postgres-routing psql -U routing_user -d routing_db \
  -c "SELECT event_type, topic, owner_service FROM routing_rules ORDER BY event_type;"

# View audit log
docker exec postgres-routing psql -U routing_user -d routing_db \
  -c "SELECT * FROM routing_audit_log ORDER BY changed_at DESC;"
```

### Redis routing cache

```bash
# View all cached routing rules
docker exec redis redis-cli HGETALL routing:rules

# Check a single entry
docker exec redis redis-cli HGET routing:rules ACCOUNT_CREATED
```

## Database Configuration

### PostgreSQL — Account Service

| Field    | Value           |
|----------|-----------------|
| Host     | `127.0.0.1`     |
| Port     | `5432`          |
| Database | `accounts_db`   |
| Username | `accounts_user` |
| Password | `accounts_pass` |

### PostgreSQL — Payment Service

| Field    | Value           |
|----------|-----------------|
| Host     | `127.0.0.1`     |
| Port     | `5433`          |
| Database | `payments_db`   |
| Username | `payments_user` |
| Password | `payments_pass` |

### MongoDB — Audit Service

| Field    | Value                                                        |
|----------|--------------------------------------------------------------|
| Host     | `127.0.0.1`                                                  |
| Port     | `27017`                                                      |
| Database | `audit_db`                                                   |
| URI      | `mongodb://audit_user:audit_pass@localhost:27017/audit_db?authSource=admin` |

### Adminer (Browser DB UI)

Open `http://localhost:8090` and log in:

| Field    | accounts DB         | payments DB         | routing DB         | saga DB         |
|----------|---------------------|---------------------|--------------------|-----------------|
| System   | PostgreSQL          | PostgreSQL          | PostgreSQL         | PostgreSQL      |
| Server   | `postgres-accounts` | `postgres-payments` | `postgres-routing` | `postgres-saga` |
| Port     | 5432                | 5432                | 5432               | 5432            |
| Username | `accounts_user`     | `payments_user`     | `routing_user`     | `saga_user`     |
| Password | `accounts_pass`     | `payments_pass`     | `routing_pass`     | `saga_pass`     |
| Database | `accounts_db`       | `payments_db`       | `routing_db`       | `saga_db`       |

> **Important:** Use the container name (e.g. `postgres-accounts`) as the server — **not** `localhost`. Adminer runs inside Docker so `localhost` resolves to the Adminer container itself, not your Mac. The port is always `5432` here (the 5432–5435 host ports only apply when connecting from your Mac directly).

### TablePlus / pgAdmin (Desktop) — PostgreSQL

Use `127.0.0.1` as the host and set SSL mode to **Disable**.

### TablePlus — MongoDB (Audit Service)

| Field       | Value                                                                        |
|-------------|------------------------------------------------------------------------------|
| Type        | MongoDB                                                                      |
| Name        | `audit-db (local)`                                                           |
| Host        | `127.0.0.1`                                                                  |
| Port        | `27017`                                                                      |
| User        | `audit_user`                                                                 |
| Password    | `audit_pass`                                                                 |
| Database    | `audit_db`                                                                   |
| Auth Source | `admin`                                                                      |
| URL         | `mongodb://audit_user:audit_pass@127.0.0.1:27017/audit_db?authSource=admin` |

> In TablePlus: New Connection → MongoDB → fill fields above or use **Import from URL**.

## Testing the Flow

All write requests go through **api-gateway → saga-orchestrator → service**. Read requests go directly via the gateway to the service. The gateway is always at `http://localhost:8888`.

The steps below work for both Option A (Docker full stack) and Option B (local dev) — the gateway URL is the same in both cases. The only difference is **where to tail logs** (see note at the end of each section).

### Step 1 — Login and capture JWT

```bash
# Requires: jq (brew install jq) for automatic token extraction
TOKEN=$(curl -s -X POST http://localhost:8888/auth/login \
  -H "Content-Type: application/json" \
  -d '{"username":"alice","password":"alice123"}' | jq -r .token)

echo $TOKEN   # should print eyJ...
```

Demo users (defined in `api-gateway/src/main/resources/application.yml`):

| Username | Password   | Role     |
|----------|------------|----------|
| alice    | alice123   | CUSTOMER |
| admin    | admin123   | ADMIN    |

### Step 2 — Create accounts

Each account response contains two identifiers — keep both:

| Field | Format | Used for |
|---|---|---|
| `id` | UUID (`a3f1c2d4-...`) | `GET /api/accounts/{id}` |
| `accountNumber` | `ACC-XXXXXXXXXX` | Display; also accepted by payment API |

```bash
# Create Alice's account (triggers AccountCreateSaga)
ALICE=$(curl -s -X POST http://localhost:8888/api/accounts \
  -H "Authorization: Bearer $TOKEN" \
  -H "Content-Type: application/json" \
  -d '{"customerName":"Alice","email":"alice@bank.com","accountType":"CHECKING","initialBalance":10000}')
echo $ALICE
ALICE_ID=$(echo $ALICE | jq -r .id)            # UUID — use for GET /api/accounts/{id}
ALICE_ACC=$(echo $ALICE | jq -r .accountNumber) # ACC-XXXXXXXXXX — human-readable

# Create Bob's account (payment destination)
BOB=$(curl -s -X POST http://localhost:8888/api/accounts \
  -H "Authorization: Bearer $TOKEN" \
  -H "Content-Type: application/json" \
  -d '{"customerName":"Bob","email":"bob@bank.com","accountType":"CHECKING","initialBalance":5000}')
BOB_ID=$(echo $BOB | jq -r .id)
BOB_ACC=$(echo $BOB | jq -r .accountNumber)

echo "Alice UUID=$ALICE_ID  ACC=$ALICE_ACC"
echo "Bob   UUID=$BOB_ID    ACC=$BOB_ACC"
```

The response is **synchronous** — the saga completed before the HTTP call returned. Expected response includes `"status":"COMPLETED"`.

### Step 3 — Initiate a payment

The payment API accepts either the UUID `id` or the `accountNumber` (ACC-XXX) for `fromAccountId`/`toAccountId`. Using `$ALICE_ID` (UUID) is fine:

```bash
# PaymentSaga: gateway → orchestrator → payment-service → Solace → account-service → Solace reply
curl -s -X POST http://localhost:8888/api/payments \
  -H "Authorization: Bearer $TOKEN" \
  -H "Content-Type: application/json" \
  -d "{\"fromAccountId\":\"$ALICE_ID\",\"toAccountId\":\"$BOB_ID\",\"amount\":500,\"description\":\"Rent\"}"
```

The response is synchronous and will be `COMPLETED` or `FAILED`. This is the full saga loop: the gateway blocks until account-service publishes `banking/v1/payment/completed` and the saga-orchestrator's `CompletableFuture` resolves.

### Step 4 — Read account (direct route)

```bash
# GET routes bypass the orchestrator — direct gateway → service
# Must use UUID $ALICE_ID (.id field) — GET /api/accounts/{id} looks up by UUID, not ACC- number
curl -s http://localhost:8888/api/accounts/$ALICE_ID \
  -H "Authorization: Bearer $TOKEN"

# Alice's balance should be 9500 (10000 - 500)
```

### Step 5 — View notifications and audit logs

```bash
# Notifications (in-memory, reset on restart)
curl -s http://localhost:8888/api/notifications \
  -H "Authorization: Bearer $TOKEN"

# Saga state (check COMPLETED / FAILED entries)
curl -s http://localhost:8888/api/payments \
  -H "Authorization: Bearer $TOKEN"
```

**Audit logs are in MongoDB — no gateway route for audit-service.** Access via Docker:

```bash
# Option A (Docker full stack) or Option B (local dev — container is still running)
docker exec mongo-audit mongosh -u audit_user -p audit_pass \
  --authenticationDatabase admin audit_db \
  --eval "db.audit_logs.find().sort({timestamp:-1}).limit(5).pretty()"
```

### Step 6 — Close an account

```bash
curl -s -X POST http://localhost:8888/api/accounts/$ALICE_ID/close \
  -H "Authorization: Bearer $TOKEN" \
  -H "Content-Type: application/json" \
  -d '{"reason":"Customer request"}'
```

### Step 7 — Verify blocked direct access

```bash
# Option A: no host port mapped — connection refused
curl http://localhost:8081/api/accounts   # → curl: (7) Failed to connect

# Option B (local dev): services listen on host directly — use gateway anyway for realistic test
```

### Step 8 — Zipkin traces

```bash
open http://localhost:9411   # Option A only — Zipkin not started in infra/docker-compose.yml
```

---

### Tailing logs

| Scenario | Command |
|----------|---------|
| Option A — any service | `docker logs -f account-service` |
| Option A — multiple | `docker logs -f notification-service & docker logs -f audit-service` |
| Option B — local dev | logs print directly to each service's terminal |

## Verify Data in PostgreSQL

```bash
# Query accounts directly via Docker
docker exec postgres-accounts psql -U accounts_user -d accounts_db -c "SELECT * FROM accounts;"

# Query payments
docker exec postgres-payments psql -U payments_user -d payments_db -c "SELECT * FROM payments;"
```

## Verify Audit Logs in MongoDB

Audit-service is internal — no host port is mapped in either Docker option. Use `docker exec` or a desktop tool (TablePlus, Compass).

### Via MongoDB shell (interactive)
```bash
docker exec -it mongodb mongosh -u audit_user -p audit_pass \
  --authenticationDatabase admin audit_db
```

Useful queries inside the shell:
```js
// All audit logs
db.audit_logs.find().pretty()

// Count total logs
db.audit_logs.countDocuments()

// Filter by event type
db.audit_logs.find({ eventType: "ACCOUNT_CREATED" }).pretty()
db.audit_logs.find({ eventType: "PAYMENT_COMPLETED" }).pretty()
db.audit_logs.find({ eventType: "PAYMENT_FAILED" }).pretty()

// Filter by severity
db.audit_logs.find({ severity: "WARN" }).pretty()

// Most recent 5 logs
db.audit_logs.find().sort({ timestamp: -1 }).limit(5).pretty()

// Exit
exit
```

### Via single Docker command (non-interactive)
```bash
# All audit logs
docker exec mongodb mongosh -u audit_user -p audit_pass \
  --authenticationDatabase admin audit_db \
  --eval "db.audit_logs.find().pretty()"

# Only failed payments
docker exec mongodb mongosh -u audit_user -p audit_pass \
  --authenticationDatabase admin audit_db \
  --eval "db.audit_logs.find({ eventType: 'PAYMENT_FAILED' }).pretty()"
```

## Observing Events via Logs

### Account Created — expected log output

**notification-service**
```
▸ [Solace] Received AccountCreatedEvent: customer=Alice
━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
📧 SENDING WELCOME NOTIFICATION
   To:      Alice <alice@bank.com>
   Account: ACC-2711941835 (CHECKING)
   Balance: $10000.00
━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
✅ Welcome notification dispatched: id=<uuid>
```

**audit-service**
```
▸ [AUDIT] Received AccountCreatedEvent from Solace
┌─────────────────────────────────────────────────────────┐
│ 📋 AUDIT LOG RECORDED                                  │
│ ID:       <mongo-id>
│ Type:     ACCOUNT_CREATED
│ Topic:    banking/v1/account/created
│ Source:   account-service
│ Severity: INFO
│ Summary:  <description>
└─────────────────────────────────────────────────────────┘
```

### Payment Completed — expected log output

**notification-service**
```
📧 SENDING PAYMENT CONFIRMATION
   Payment:     <payment-id>
   From:        ACC-XXX → To: ACC-YYY
   Amount:      $500.00
   New Balance: $9500.00 (sender)
✅ Payment confirmation dispatched: sender=..., receiver=...
```

**audit-service**
```
│ Type:     PAYMENT_COMPLETED
│ Topic:    banking/v1/payment/completed
│ Source:   account-service
│ Severity: INFO
```

### Payment Failed — expected log output

**notification-service**
```
🚨 SENDING PAYMENT FAILURE ALERT
   Payment: <payment-id>
   From:    ACC-XXX → To: ACC-YYY
   Amount:  $500.00
   Reason:  Insufficient funds
✅ Payment failure alert dispatched: id=<uuid>
```

**audit-service**
```
│ Type:     PAYMENT_FAILED
│ Topic:    banking/v1/payment/failed
│ Source:   account-service
│ Severity: WARN
```
