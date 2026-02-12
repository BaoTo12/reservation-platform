# High-Concurrency Reservation Platform — Overview

> **One-line:** Portfolio project demonstrating a distributed, high-concurrency reservation system that prevents overselling under heavy load.

---

## 🎯 Core Objective

Design and implement a robust reservation platform capable of handling **10,000+ concurrent booking attempts** for a limited resource (e.g., 500 tickets) while guaranteeing **zero oversell** and timely compensation when payments fail.

**Success criteria:**
- Load test with 10,000 concurrent requests for 500 tickets.
- Exactly **500** successful reservations, **0** overselling.
- Failed payments trigger compensating transactions within **5 seconds**.

---

## 🏗 High-level Architecture (summary)

- **API Gateway (Go)** — rate-limiting, idempotency, request routing
- **Booking Service (Java / Spring Boot)** — orchestration, reservation lifecycle, saga orchestration, persistence
- **Inventory Service (Go)** — ultra-low-latency ticket counter using Redis (DECR/INCR), locks for holds
- **Payment Service (Java)** — integrate with Stripe, idempotent payment handling
- **Notification Service (Go)** — async emails, QR generation
- **Event Bus:** Apache Kafka (topics: reservation.requested, payment.result, saga.compensation)
- **Stores:** Redis (fast counters, locks, caches) + PostgreSQL / Aurora (events, reservations, payments, saga state)

(Design emphasizes separation of concerns — ultra-fast inventory path in Go + strong consistency in DB for historical truth.)

---

## ⚙️ Key Components & Responsibilities

- **Redis**: single-digit-ms atomic counter (DECR/INCR), reservation locks (TTL 15m), active-reservations sorted sets.
- **PostgreSQL**: source of truth for events, reservations, payments, and saga orchestration. Stores audit logs and enables reconciliation.
- **Kafka**: durable event bus for orchestration and compensations. Partitioning strategy ensures ordering per event.
- **Saga Pattern**: distributed compensation (inventory rollback) when payments fail or time out.
- **Background Jobs**: expiration scanner (every 30s) to detect PENDING reservations past TTL and issue rollbacks.

---

## 🔁 Core Flows (concise)

**Happy path:**
1. Client POST `/api/reservations` with idempotency key.
2. Booking service creates idempotency lock in Redis, publishes `reservation.requested`.
3. Inventory service `DECR` in Redis; if OK, saga state created; booking enters `PENDING` with `expires_at`.
4. Payment completed (sync or webhook) → publish `payment.result` SUCCESS.
5. Booking service marks reservation `CONFIRMED`, saga `COMPLETED`; Notification service sends email.

**Failure path:**
- Payment fails → `payment.result` FAILED → Booking publishes `saga.compensation` → Inventory service `INCR` to restore tickets; saga updated.
- Expired reservations processed by background job and similarly rolled back.

---

## 📋 Core Functional Requirements (high level)

- Event browsing & detail endpoints with real-time availability (FR-1)
- Create reservation: atomic inventory hold, idempotency, 15-min TTL (FR-2.1)
- View reservation details (FR-2.2)
- Cancel reservation (optional) (FR-2.3)
- Payment processing with idempotency and webhooks (FR-3)
- Automatic compensating rollback within 5s (FR-4)
- Notification emails for success/failure/expiration (FR-5)
- Health checks & metrics for monitoring (FR-6)

---

## 🛡️ Fault Tolerance & Persistence Strategy

- **Redis durability:** AOF (appendonly yes, appendfsync everysec) + RDB snapshots. Plan for at-most-1s data loss on crash; reconciliation with Postgres on restart.
- **Reconciliation:** After Redis failover/restart, run a sync job: `available = total_tickets - SUM(reservations WHERE status IN ('PENDING','CONFIRMED'))` to rebuild counters.
- **Kafka:** replication factor ≥ 3, `acks=all`, `min.insync.replicas=2` for durability and fast failover.
- **Payment crash recovery:** reconcile with Stripe on startup and re-publish missing `payment.result` events.

---

## 🔬 Testing & Benchmarks

- **Load testing tools:** k6 (recommended) or JMeter
- **Target scenario:** 10,000 concurrent virtual users hitting `/api/reservations` for the same `event_id` with realistic idempotency behavior.
- **Metrics to collect:** success count, oversell count, P95/P99 latency, Kafka consumer lag, Redis latency, DB locks and connection saturation.

---

## 📈 Monitoring & Observability

- **Metrics:** P50/P95/P99 latency, request rate, error rate, active reservations, available tickets, Kafka lag, Redis hit/miss.
- **Tools:** Prometheus + Grafana, ELK or Loki for logs, PagerDuty for critical alerts (stuck rollbacks, high compensation retries).
- **Health checks:** `/health` exposing dependency statuses.

---

## 🛣 Roadmap (6–8 weeks suggested)

**Phase 0 (Design):** finalize schema, message contracts, simple sequence diagrams.
**Phase 1 (MVP - 2 weeks):** monolith Booking service (Spring Boot) + Redis + Postgres + basic reservation flow (no Kafka). Add load tests.
**Phase 2 (Separation & Events - 2 weeks):** split Inventory into Go service, add Kafka events, implement saga table and compensations.
**Phase 3 (Resilience - 2 weeks):** add Redis AOF tuning, failover scripts, Kafka replication tuning, payment provider integration & webhooks.
**Phase 4 (Polish & Metrics - 1–2 weeks):** dashboards, smoke tests, README and resume-friendly results (benchmarks).

---

## 📝 Resume-Friendly Summary

- *Designed and implemented a high-concurrency reservation platform capable of handling 10,000 concurrent booking attempts while guaranteeing zero oversell using Redis atomic counters, Kafka-driven saga orchestration, and PostgreSQL reconciliation.*

---

## ✅ Next steps I can help with

- Produce README-style `.md` with architecture diagram images
- Draft sequence diagrams (Mermaid)
- Generate SQL migration files and example API controllers
- Create k6 load test script targeting the 10k concurrent scenario

---

*End of overview.*

