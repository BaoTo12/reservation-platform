# 📋 1. Problem Definition (問題定義)

**Core Problem:** 
Prevent overselling when 10,000+ users simultaneously attempt to purchase tickets for the same event.

**Technical Challenge:**
Coordinate distributed services (Inventory, Booking, Payment) without using distributed transactions (2PC), while maintaining data consistency through eventual consistency patterns.

**Success Criteria:**
- Load test with 10,000 concurrent requests for 500 available tickets.
- **Result:** Exactly 500 successful reservations, 0 overselling.
- Failed payments trigger compensating transactions within 5 seconds.

---

# 📐 2. System Architecture (システムアーキテクチャ)

**Services (4 独立サービス):**

```go
┌─────────────────────────────────────────────────────────┐
│                    API Gateway (Go)                     │
│  - Rate limiting (100 req/sec per IP)                   │
│  - Request ID generation (idempotency)                  │
│  - JWT validation (optional for future)                 │
└────────────┬────────────────────────────────────────────┘
             │
    ┌────────┴────────┬──────────────┬──────────────┐
    │                 │              │              │
    ▼                 ▼              ▼              ▼
┌─────────┐     ┌──────────┐  ┌──────────┐  ┌──────────┐
│Inventory│     │ Booking  │  │ Payment  │  │Notifica- │
│ Service │     │ Service  │  │ Service  │  │   tion   │
│  (Go)   │     │ (Java)   │  │  (Java)    │  │ Service  │
│         │     │          │  │          │  │  (Go)    │
└────┬────┘     └────┬─────┘  └────┬─────┘  └────┬─────┘
     │               │             │             │
     │    ┌──────────┴─────────────┴─────────────┘
     │    │
     ▼    ▼
┌─────────────────────────────────────────────┐
│           Apache Kafka (3 topics)           │
│  - reservation.requested                    │
│  - payment.completed / payment.failed       │
│  - inventory.rollback                       │
└─────────────────────────────────────────────┘
     │
     ▼
┌─────────────────┐         ┌──────────────────┐
│     Redis       │         │   PostgreSQL     │
│  - Inventory    │         │  - Events        │
│  - Locks        │         │  - Reservations  │
└─────────────────┘         │  - Payments      │
                            │  - Saga State    │
                            └──────────────────┘
```

---

# 🗄️ 3. Database Schema (PostgreSQL)

```sql
-- ============================================
-- Events Table (イベント)
-- ============================================
CREATE TABLE events (
    id SERIAL PRIMARY KEY,
    name VARCHAR(255) NOT NULL,
    description TEXT,
    event_date TIMESTAMP NOT NULL,
    venue VARCHAR(255),
    total_tickets INT NOT NULL CHECK (total_tickets > 0),
    price_cents INT NOT NULL CHECK (price_cents > 0),
    created_at TIMESTAMP DEFAULT NOW(),
    updated_at TIMESTAMP DEFAULT NOW()
);

CREATE INDEX idx_events_date ON events(event_date);
CREATE INDEX idx_events_upcoming ON events(event_date) WHERE event_date > NOW();

-- ============================================
-- Reservations Table (予約)
-- ============================================
CREATE TABLE reservations (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    event_id INT NOT NULL REFERENCES events(id),
    user_email VARCHAR(255) NOT NULL,
    quantity INT NOT NULL CHECK (quantity > 0 AND quantity <= 10),
    total_price_cents INT NOT NULL,
    
    -- Status state machine
    status VARCHAR(20) NOT NULL CHECK (
        status IN (
            'PENDING',      -- Inventory reserved, waiting for payment
            'CONFIRMED',    -- Payment succeeded
            'FAILED',       -- Payment failed, inventory rolled back
            'CANCELLED',    -- User cancelled or timeout
            'EXPIRED'       -- TTL exceeded (15 min timeout)
        )
    ),
    
    -- Idempotency key (prevent duplicate reservations)
    idempotency_key VARCHAR(64) UNIQUE,
    
    -- Timestamps
    created_at TIMESTAMP DEFAULT NOW(),
    updated_at TIMESTAMP DEFAULT NOW(),
    expires_at TIMESTAMP, -- Auto-calculate: created_at + 15 minutes
    
    -- Metadata
    user_ip_address INET,
    user_agent TEXT
);

CREATE INDEX idx_reservations_email ON reservations(user_email);
CREATE INDEX idx_reservations_status ON reservations(status);
CREATE INDEX idx_reservations_expires ON reservations(expires_at) WHERE status = 'PENDING';
CREATE INDEX idx_reservations_event ON reservations(event_id);

-- ============================================
-- Payments Table (支払い)
-- ============================================
CREATE TABLE payments (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    reservation_id UUID NOT NULL REFERENCES reservations(id),
    
    -- Payment provider details
    provider VARCHAR(50) NOT NULL, -- 'stripe', 'paypal', 'fake'
    provider_transaction_id VARCHAR(255) UNIQUE, -- Stripe charge ID
    
    amount_cents INT NOT NULL,
    currency VARCHAR(3) DEFAULT 'VND',
    
    status VARCHAR(20) NOT NULL CHECK (
        status IN ('PENDING', 'SUCCESS', 'FAILED', 'REFUNDED')
    ),
    
    failure_reason TEXT,
    
    -- Timestamps
    created_at TIMESTAMP DEFAULT NOW(),
    updated_at TIMESTAMP DEFAULT NOW()
);

CREATE INDEX idx_payments_reservation ON payments(reservation_id);
CREATE INDEX idx_payments_provider_txn ON payments(provider_transaction_id);

-- ============================================
-- Saga State Table (Saga 状態管理)
-- ============================================
CREATE TABLE saga_orchestration (
    saga_id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    reservation_id UUID NOT NULL REFERENCES reservations(id),
    
    -- Current saga step
    current_step VARCHAR(50) NOT NULL CHECK (
        current_step IN (
            'STARTED',
            'INVENTORY_RESERVED',
            'PAYMENT_INITIATED',
            'PAYMENT_COMPLETED',
            'PAYMENT_FAILED',
            'ROLLING_BACK',
            'ROLLBACK_COMPLETED',
            'COMPLETED'
        )
    ),
    
    -- Rollback tracking
    rollback_reason TEXT,
    compensations_executed JSONB DEFAULT '[]'::jsonb,
    
    -- Retry mechanism
    retry_count INT DEFAULT 0,
    max_retries INT DEFAULT 3,
    
    -- Timestamps
    created_at TIMESTAMP DEFAULT NOW(),
    updated_at TIMESTAMP DEFAULT NOW(),
    completed_at TIMESTAMP
);

CREATE INDEX idx_saga_reservation ON saga_orchestration(reservation_id);
CREATE INDEX idx_saga_step ON saga_orchestration(current_step);

-- ============================================
-- Kafka Event Log (イベントログ - Optional)
-- ============================================
-- This table stores a local copy of Kafka events for debugging
CREATE TABLE event_log (
    id BIGSERIAL PRIMARY KEY,
    kafka_topic VARCHAR(100) NOT NULL,
    kafka_partition INT,
    kafka_offset BIGINT,
    event_type VARCHAR(100) NOT NULL,
    aggregate_id UUID, -- reservation_id or event_id
    payload JSONB NOT NULL,
    created_at TIMESTAMP DEFAULT NOW()
);

CREATE INDEX idx_event_log_aggregate ON event_log(aggregate_id);
CREATE INDEX idx_event_log_type ON event_log(event_type);
```

### Key Design Decisions (設計判断):

**Why expires_at in reservations?**
- Background job scans for `status=PENDING` AND `expires_at < NOW()` every 30 seconds.
- Auto-cancels stalled reservations and triggers rollback.
- Prevents inventory lock-up if Payment Service crashes.

**Why idempotency_key?**
- Client generates UUID on first click.
- If user double-clicks "Reserve", second request with same key returns existing reservation.
- Prevents duplicate charges.

**Why saga_orchestration table?**
- Tracks exactly which step failed.
- If rollback crashes mid-way, you know which compensations were executed.
- Essential for debugging distributed failures.

**Why JSONB in compensations_executed?**
Example value:
```json
[
    {"step": "inventory_rollback", "executed_at": "2025-02-12T10:30:00Z", "success": true},
    {"step": "notification_sent", "executed_at": "2025-02-12T10:30:05Z", "success": false}
]
```

---

# 🔴 4. Redis Data Structures (Redis 設計)

## Key Patterns:

```redis
# ============================================
# 1. Ticket Inventory (チケット在庫)
# ============================================
# Key:   event:{event_id}:available_tickets
# Type:  String (integer)
# Value: "500"
# TTL:   None (persistent until event ends)

# Operations:
# - DECR event:1:available_tickets  → Atomic reserve
# - INCR event:1:available_tickets  → Rollback reserve

# ============================================
# 2. Reservation Lock (予約ロック - Idempotency)
# ============================================
# Key:   reservation:lock:{idempotency_key}
# Type:  String
# Value: {reservation_id}
# TTL:   15 minutes

# Purpose: Prevent duplicate payment processing
# Operations:
# - SET reservation:lock:abc123 {res_id} NX EX 900
#   If key exists → return existing reservation
#   If key doesn't exist → proceed with new reservation

# ============================================
# 3. Event Metadata Cache (イベントメタデータ)
# ============================================
# Key:   event:{event_id}:metadata
# Type:  Hash
# Fields:
#   name: "Blackpink Concert"
#   price_cents: "150000"
#   total_tickets: "1000"
#   event_date: "2025-05-01T19:00:00Z"
# TTL:   1 hour

# Purpose: Avoid PostgreSQL query for every event view
# Invalidation: On event update, delete this key

# ============================================
# 4. Rate Limiting (レート制限)
# ============================================
# Key:   ratelimit:{user_ip}:{minute}
# Type:  String (counter)
# Value: "45"  (number of requests this minute)
# TTL:   60 seconds

# Operations:
# - INCR ratelimit:192.168.1.1:202502121030
# - If value > 100 → reject request

# ============================================
# 5. Active Reservations Set (アクティブ予約)
# ============================================
# Key:   event:{event_id}:active_reservations
# Type:  Sorted Set
# Score: Expiration timestamp (Unix epoch)
# Value: {reservation_id}

# Purpose: Fast lookup of reservations about to expire
# Operations:
# - ZADD event:1:active_reservations 1707741000 {res_id}
# - ZRANGEBYSCORE event:1:active_reservations -inf {now} 
#   → Returns all expired reservations
```

### Critical Redis Persistence Config:

```
# redis.conf settings you MUST use:
appendonly yes                    # Enable AOF (Append-Only File)
appendfsync everysec             # Fsync every second (balance durability/performance)
save 900 1                       # Snapshot every 15 min if ≥1 key changed
save 300 10                      # Snapshot every 5 min if ≥10 keys changed
save 60 10000                    # Snapshot every 1 min if ≥10k keys changed
```

**Why this matters:** If Redis crashes, you lose at most 1 second of data. On restart, load from AOF + RDB snapshot, then sync with PostgreSQL.

---

# 📨 5. Kafka Topics & Message Schemas (Kafka 設計)

## Topic Design:

**Topic Name:** `reservation.requested`
- **Partitions:** 10 (distribute load across consumers)
- **Replication Factor:** 3 (fault tolerance)
- **Retention:** 7 days (can replay for debugging)

**Message Schema (JSON):**
```json
{
  "event_id": 1,
  "reservation_id": "a1b2c3-...",
  "saga_id": "d4e5f6-...",
  "idempotency_key": "client-uuid-123",
  "user_email": "bao@example.com",
  "quantity": 2,
  "total_price_cents": 300000,
  "timestamp": "2025-02-12T10:30:00Z",
  "metadata": {
    "user_ip": "192.168.1.1",
    "user_agent": "Mozilla/5.0..."
  }
}
```
- **Partition Key:** `event_id` (ensures all reservations for same event go to same partition → ordering)

---

**Topic Name:** `payment.result`
- **Partitions:** 10
- **Replication Factor:** 3
- **Retention:** 30 days (compliance requirement)

**Message Schema:**
```json
{
  "reservation_id": "a1b2c3-...",
  "saga_id": "d4e5f6-...",
  "payment_id": "pay_xyz123",
  "status": "SUCCESS" | "FAILED",
  "provider": "stripe",
  "provider_transaction_id": "ch_1ABC...",
  "amount_cents": 300000,
  "failure_reason": "card_declined" | null,
  "timestamp": "2025-02-12T10:30:15Z"
}
```
- **Partition Key:** `reservation_id`

---

**Topic Name:** `saga.compensation`
- **Partitions:** 5
- **Replication Factor:** 3
- **Retention:** 7 days

**Message Schema:**
```json
{
  "saga_id": "d4e5f6-...",
  "reservation_id": "a1b2c3-...",
  "compensation_type": "INVENTORY_ROLLBACK" | "REFUND_PAYMENT" | "CANCEL_NOTIFICATION",
  "event_id": 1,
  "quantity": 2,
  "reason": "payment_failed",
  "timestamp": "2025-02-12T10:30:20Z"
}
```
- **Partition Key:** `saga_id`

## Kafka Consumer Groups:
- **Consumer Group:** `booking-service-group`
  - **Subscribes to:** `reservation.requested`, `payment.result`
  - **Instances:** 3 (each consumes subset of partitions)
- **Consumer Group:** `inventory-service-group`
  - **Subscribes to:** `saga.compensation`
  - **Instances:** 2
- **Consumer Group:** `notification-service-group`
  - **Subscribes to:** `payment.result`
  - **Instances:** 1 (emails are not performance-critical)

---

# 🔄 6. Saga Flow (Detailed State Machine)

## Happy Path (成功パス):

1.  User clicks "Reserve Ticket"
2.  API Gateway generates `idempotency_key`, forwards to Booking Service
3.  Booking Service checks Redis: `SET reservation:lock:{key} NX`
    - If exists → return existing reservation (idempotent)
    - If not exists → proceed
4.  Booking Service publishes to Kafka:
    - **Topic:** `reservation.requested`
5.  Inventory Service (Consumer) receives message
    - Executes: `DECR event:{id}:available_tickets`
    - If result < 0:
        - `INCR` (rollback)
        - Publish to `saga.compensation` (type: `RESERVATION_REJECTED`)
    - If result ≥ 0:
        - `INSERT` into `saga_orchestration` (step: `INVENTORY_RESERVED`)
        - Continue
6.  Booking Service (Consumer) receives confirmation
    - `INSERT` into `reservations` (status: `PENDING`)
    - Publishes to internal topic: `payment.initiate`
7.  Payment Service (Consumer) charges Stripe
    - If success:
        - `INSERT` into `payments` (status: `SUCCESS`)
        - Publish to `payment.result` (status: `SUCCESS`)
    - If failure:
        - `INSERT` into `payments` (status: `FAILED`)
        - Publish to `payment.result` (status: `FAILED`)
8.  **SUCCESS PATH:**
    - Booking Service (Consumer) receives `payment.result`
    - `UPDATE` `reservations` SET `status` = `'CONFIRMED'`
    - `UPDATE` `saga_orchestration` SET `current_step` = `'COMPLETED'`
    - Notification Service sends email
9.  **FAILURE PATH:**
    - Booking Service (Consumer) receives `payment.result` (status: `FAILED`)
    - `UPDATE` `reservations` SET `status` = `'FAILED'`
    - Publish to `saga.compensation` (type: `INVENTORY_ROLLBACK`)
    - Inventory Service (Consumer) receives compensation
    - `INCR event:{id}:available_tickets` (restore count)
    - `UPDATE` `saga_orchestration` (compensations_executed: `[...]`)

## Timeout Handling (タイムアウト処理):
Background Job in Booking Service (runs every 30 seconds):
1.  `SELECT * FROM reservations WHERE status = 'PENDING' AND expires_at < NOW()`
2.  For each expired reservation:
    - `UPDATE` status = `'EXPIRED'`
    - Publish to `saga.compensation` (type: `INVENTORY_ROLLBACK`)
    - `UPDATE` `saga_orchestration` (current_step: `ROLLBACK_COMPLETED`)

---

# 🎯 7. API Endpoints (REST API 設計)

## Public Endpoints:

**GET** `/api/events`
- **Response:** List of upcoming events (cached in Redis for 5 min)

**GET** `/api/events/{id}`
- **Response:** Event details + `available_tickets` (from Redis)

**POST** `/api/reservations`
- **Request:**
  ```json
  {
    "event_id": 1,
    "user_email": "bao@example.com",
    "quantity": 2,
    "idempotency_key": "client-uuid-123"
  }
  ```
- **Response:**
  ```json
  {
    "reservation_id": "a1b2c3-...",
    "status": "PENDING",
    "expires_at": "2025-02-12T10:45:00Z",
    "payment_url": "https://checkout.stripe.com/..."
  }
  ```

**POST** `/api/payments/webhook`
- (Stripe webhook for payment confirmation)

**GET** `/api/reservations/{id}`
- **Response:**
  ```json
  {
    "id": "a1b2c3-...",
    "event": {...},
    "status": "CONFIRMED",
    "quantity": 2,
    "total_price_cents": 300000
  }
  ```

## Internal Endpoints (Service-to-Service):

**POST** `/internal/inventory/reserve`
- **Request:**
  ```json
  { "event_id": 1, "quantity": 2 }
  ```
- **Response:**
  ```json
  { "success": true, "remaining": 498 }
  ```

**POST** `/internal/inventory/release`
- **Request:**
  ```json
  { "event_id": 1, "quantity": 2 }
  ```
- **Response:**
  ```json
  { "success": true, "remaining": 500 }
  ```

---

# ⚠️ 8. Critical Failure Scenarios (障害シナリオ)

## Scenario 1: Redis Crashes During High Load

**What Happens:**
- All `DECR` operations fail.
- Inventory Service cannot reserve tickets.
- Users see "Service Unavailable".

**Recovery Plan:**
1.  Redis restarts, loads from AOF + RDB snapshot.
2.  Inventory Service runs sync job:
    ```sql
    FOR each event:
      sold_count = COUNT(*) FROM reservations WHERE event_id = X AND status IN ('PENDING', 'CONFIRMED')
      available = event.total_tickets - sold_count
      SET event:X:available_tickets = available
    ```
3.  Resume normal operations (downtime: ~10 seconds).

**Prevention:**
- Use Redis Sentinel (automatic failover to replica).
- Or Redis Cluster (distributed, no single point of failure).

## Scenario 2: Kafka Partition Leader Fails

**What Happens:**
- Messages to that partition are blocked until new leader is elected.
- Affected reservations stuck in "PENDING" status.

**Recovery Plan:**
- Kafka auto-elects new leader from in-sync replicas (~5 seconds).
- Consumers reconnect and resume processing.
- Background job handles any expired reservations.

**Prevention:**
- Set `min.insync.replicas=2` (require 2 replicas to acknowledge write).
- Use `acks=all` in producer config (wait for all replicas).

## Scenario 3: Payment Service Crashes After Charging Stripe

**What Happens:**
- User's card is charged.
- But Payment Service crashes before publishing `payment.result` to Kafka.
- Reservation stuck in `PENDING`, ticket locked.

**Recovery Plan:**
1.  Payment Service restarts.
2.  On startup, query Stripe API for recent charges.
3.  Compare with local `payments` table.
4.  For any charge in Stripe but not in DB:
    - `INSERT` into `payments` (status: `SUCCESS`)
    - Publish `payment.result` event.
    - Booking Service processes it normally.

**Prevention:**
- Idempotent payment processing (check `provider_transaction_id` before charging).
- Stripe webhooks as backup (async notification of successful charges).

## Scenario 4: Saga Rollback Fails (Inventory INCR Fails)

**What Happens:**
- Payment fails → Saga tries to restore tickets via `INCR`.
- But Redis command fails (network issue, Redis crash).
- Ticket is "lost" (not sold, not available).

**Recovery Plan:**
1.  Background job detects:
    ```sql
    SELECT * FROM saga_orchestration 
    WHERE current_step = 'ROLLING_BACK' 
    AND updated_at < NOW() - INTERVAL '5 minutes'
    ```
2.  For each stuck saga, retry `INCR` operation.
3.  If retry fails 3 times, alert human operator (log to PagerDuty).

**Data Structure to Track This:**
```sql
-- Add to saga_orchestration table
ALTER TABLE saga_orchestration ADD COLUMN rollback_attempts JSONB DEFAULT '[]';

-- Example value:
[
  {"step": "inventory_incr", "attempted_at": "...", "error": "Redis timeout"},
  {"step": "inventory_incr", "attempted_at": "...", "error": "Connection refused"}
]
```
🟦 Booking Service DB
Owns:
reservations
saga_orchestration
event_log (if booking is orchestrator)
🟩 Payment Service DB
Owns:
payments
Only it writes to this table.
Booking learns payment result via:
Kafka event
HTTP callback
Webhook

🟥 Inventory Service DB
If using Redis as primary:
Inventory service owns:
Redis
Maybe small Postgres table for audit/rebuild

🟨 Notification Service
Usually:
No database