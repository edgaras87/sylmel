# Slice 5 — Payment Webhooks & Dedup

- **Status:** Implemented
- **Branch:** `feat/slice-5-payment-webhooks-dedup`
- **Roadmap ref:** [ROADMAP.md](../ROADMAP.md) (Slice 5; Hotspots **H7** Webhook Idempotency & **H9** Payment Failure Release, **Lens 1 & 4B**)
- **Verified by:** [PaymentWebhookIntegrationTest.java](../../src/test/java/com/sylmel/payments/PaymentWebhookIntegrationTest.java), [PaymentWebhookDedupIntegrationTest.java](../../src/test/java/com/sylmel/payments/PaymentWebhookDedupIntegrationTest.java), [PaymentWebhookConstraintsIntegrationTest.java](../../src/test/java/com/sylmel/payments/PaymentWebhookConstraintsIntegrationTest.java), [StockTest.java](../../src/test/java/com/sylmel/inventory/internal/StockTest.java), [ReservationTest.java](../../src/test/java/com/sylmel/inventory/internal/ReservationTest.java), [OrderTest.java](../../src/test/java/com/sylmel/ordering/internal/OrderTest.java), [ModularityTest.java](../../src/test/java/com/sylmel/ModularityTest.java)

---

## 1. Goal & Scope

- **Goal:** Deliver `POST /api/v1/webhooks/payments` in the `payments` Anti-Corruption Layer (ACL) with shared-secret verification, PostgreSQL-enforced `pspEventId` deduplication, and in-process Spring Domain Events (`PaymentSucceededEvent` / `PaymentFailedEvent`) so `ordering` confirms or cancels orders and `inventory` commits (`reserved → sold`) or releases (`reserved → available`) stock **exactly once**, even under duplicate retries and concurrent webhook bursts.
- **Failure-Mode Progression (`AGENTS.md`):**
  1. Commit this spec on `feat/slice-5-payment-webhooks-dedup`.
  2. Implement the **naive** webhook endpoint (`POST /api/v1/webhooks/payments` without a dedup table or row locks on `Order`), `Inventory.commitReservation`, `Order.confirm`, and Spring Domain Event wiring — happy-path `PaymentSucceeded` / `PaymentFailed` pass.
  3. Commit **failing** Testcontainers PostgreSQL proof tests demonstrating that sequential duplicate webhooks and concurrent same-`pspEventId` bursts break naive handling (errors / state-transition failures or duplicate processing).
  4. Add Flyway `V4` migration (`payment_webhook_events` with `UNIQUE (psp_event_id)`), sync [DATA_MODEL.md](../DATA_MODEL.md), add DB constraint tests, and implement PostgreSQL `ON CONFLICT DO NOTHING` dedup + `Order`/`Reservation` row locking + terminal-state no-op (user's 20% ownership), turning all proof tests green.
  5. Mark this spec `Implemented` and link it from [ROADMAP.md](../ROADMAP.md).
- **Out of Scope:**
  - Timed 15-minute reservation expiry sweep (**H6**) and late `PaymentSucceeded` after expiry triggering Option A auto-refund (**H8**) → **Slice 6**.
  - Cryptographic PSP HMAC signature verification (e.g., Stripe `t=...,v1=...` with replay timestamp window) → **`v2`** (`v1` uses a simple shared secret header `X-Webhook-Secret`).
  - Multi-app shared PSP account ignoring unknown `orderId`s with `200 OK` → **`v2+`** (`v1` returns `404 Not Found` so bad/lost order references fail loudly).
  - Async message broker / Transactional Outbox for cross-service event delivery → **`v2`** (`v1` uses synchronous Spring `@EventListener` in one local ACID transaction).
  - Dedup table TTL / archival cleanup jobs → **`v2+`**.

---

## 2. Contracts & Design

### 2.1 REST API Contract (`POST /api/v1/webhooks/payments`)
- **Required Header:** `X-Webhook-Secret`
  - Validated in constant time (`MessageDigest.isEqual`) against `sylmel.payments.webhook-secret` **before** touching the database.
  - Missing, blank, or mismatched → `401 Unauthorized` (`ProblemDetail` with `code = INVALID_WEBHOOK_SECRET`).
- **Request Body (`PaymentWebhookRequest`):**
  ```json
  {
    "pspEventId": "evt_01J...",
    "orderId": "550e8400-e29b-41d4-a716-446655440000",
    "outcome": "SUCCEEDED"
  }
  ```
  - `pspEventId`: required, non-blank, trimmed length `<= 128`.
  - `orderId`: required `UUID`.
  - `outcome`: required enum (`SUCCEEDED` | `FAILED`).
  - Invalid/missing fields → `400 Bad Request` (`ProblemDetail`).
- **Responses:**
  - `200 OK` (`PaymentWebhookResponse`: `{ "pspEventId": "...", "status": "PROCESSED" | "DUPLICATE" }`):
    - First delivery of `pspEventId` for an existing `Order` (including terminal-order no-op) → `PROCESSED`.
    - Duplicate `pspEventId` (already recorded in `payment_webhook_events`) → `DUPLICATE`.
  - `401 Unauthorized` (`code = INVALID_WEBHOOK_SECRET`) — invalid or missing secret header.
  - `400 Bad Request` — bean validation failure.
  - `404 Not Found` (`code = ORDER_NOT_FOUND`) — `orderId` does not exist; transaction rolls back and **no** dedup row is persisted.

### 2.2 Cross-Module Events & Facades (Lens 1)
To preserve strict acyclic module boundaries (verified by `ModularityTest`):
- **`com.sylmel.payments` (public events):**
  - `PaymentSucceededEvent(String pspEventId, UUID orderId)`
  - `PaymentFailedEvent(String pspEventId, UUID orderId)`
- **`com.sylmel.inventory` (`InventoryFacade`):**
  - Add `ReservationView commitReservation(UUID reservationId)`:
    - `Reservation.commit(Instant now)`: transitions `ACTIVE → COMMITTED` (throws `409 INVALID_STATE_TRANSITION` if not `ACTIVE`).
    - `Stock.commit(int quantity, Instant now)`: `reservedQuantity -= quantity`, `soldQuantity += quantity`, asserts 4-bucket invariant (`available + reserved + sold == total`).
    - Both `commitReservation` and `releaseReservation` lock the `Reservation` row (`SELECT ... FOR UPDATE`) and the `Stock` row (`SELECT ... FOR UPDATE`) consistently.
- **`com.sylmel.ordering` (`Order` + `@EventListener`):**
  - `Order.confirm(Instant now)`: transitions `AWAITING_PAYMENT → CONFIRMED` (throws `409 INVALID_STATE_TRANSITION` if not `AWAITING_PAYMENT`).
  - Synchronous `@EventListener` in `ordering.internal` consumes `PaymentSucceededEvent` and `PaymentFailedEvent`:
    - Locks the `Order` row (`findByIdForUpdate`) so concurrent webhooks with *different* `pspEventId`s for the same order serialize cleanly.
    - If `Order` is not found → throws `DomainException("ORDER_NOT_FOUND", HttpStatus.NOT_FOUND, ...)`.
    - If `Order` is already terminal (`CONFIRMED` or `CANCELLED`) → logs `WARN` when the incoming outcome contradicts the current state (e.g., `PaymentFailed` on `CONFIRMED`, or `PaymentSucceeded` on `CANCELLED`), and returns cleanly without mutating `Order` or calling `InventoryFacade` (`200 OK` no-op).
    - If `Order` is `AWAITING_PAYMENT`:
      - `PaymentSucceededEvent`: calls `inventoryFacade.commitReservation(order.getReservationId())`, then `order.confirm(now)`.
      - `PaymentFailedEvent`: calls `inventoryFacade.releaseReservation(order.getReservationId())`, then `order.cancel(now)`.

### 2.3 Persistence Schema (`V4__create_payment_webhook_events.sql`)
Owned exclusively by the `payments` bounded context (no cross-module DB FKs):

```sql
CREATE TABLE payment_webhook_events (
    id           UUID         PRIMARY KEY,
    psp_event_id VARCHAR(128) NOT NULL,
    order_id     UUID         NOT NULL,
    outcome      VARCHAR(16)  NOT NULL,
    received_at  TIMESTAMPTZ  NOT NULL,

    CONSTRAINT chk_payment_webhook_events_psp_event_id_non_blank
        CHECK (btrim(psp_event_id) <> ''),
    CONSTRAINT chk_payment_webhook_events_outcome
        CHECK (outcome IN ('SUCCEEDED', 'FAILED')),
    CONSTRAINT uq_payment_webhook_events_psp_event_id
        UNIQUE (psp_event_id)
);
```

### 2.4 Transaction & Concurrency Flow (Single Local ACID Tx)
1. **Verify `X-Webhook-Secret`** before entering the DB transaction (`401` on mismatch).
2. **Enter `@Transactional` (`PaymentWebhookService`):**
   - Execute PostgreSQL `INSERT INTO payment_webhook_events (id, psp_event_id, order_id, outcome, received_at) VALUES (...) ON CONFLICT (psp_event_id) DO NOTHING`.
   - If affected rows == `0`: `pspEventId` was already processed (or a concurrent winner just committed it) → return `200 OK` (`DUPLICATE`) immediately without publishing any event.
   - If affected rows == `1`: publish `PaymentSucceededEvent` or `PaymentFailedEvent` via `ApplicationEventPublisher`.
3. **Synchronous `@EventListener` in `ordering`** runs inside the **same** PostgreSQL transaction:
   - Commits/releases stock + updates `Order`, then everything commits atomically.
   - If `Order` is missing (`404`) or an unexpected DB failure occurs, the entire transaction rolls back — including the `payment_webhook_events` insert — so the PSP can safely retry.

---

## 3. Invariants & Edge Cases

1. **Database-enforced event deduplication (`H7`):** `UNIQUE (psp_event_id)` with `ON CONFLICT DO NOTHING` guarantees that under both sequential retries and concurrent multi-threaded webhook bursts for the same `pspEventId`, the domain event is published **at most once**.
2. **All-or-nothing rollback safety:** Because dedup insert, `Order` transition, and `Stock`/`Reservation` mutation share one local ACID transaction, a failure in `ordering` or `inventory` rolls back the dedup row — preventing a lost payment where an event is marked "processed" even though the order stayed `AWAITING_PAYMENT`.
3. **4-bucket stock conservation:** Every `PaymentSucceeded` moves exact `order.quantity` from `reserved → sold`; every `PaymentFailed` moves exact `order.quantity` from `reserved → available`. `available + reserved + sold == total` holds 100% before and after every webhook burst.
4. **Already-terminal orders with a *different* `pspEventId` (`200 OK` no-op):** Returning `200 OK` without mutating stock prevents infinite PSP retry loops while protecting against double-commit or double-release. Contradictory outcomes emit a `WARN` log for operator visibility.
5. **Concurrent conflicting webhooks for the same `Order`:** If `PaymentSucceeded (evt_1)` and `PaymentFailed (evt_2)` arrive simultaneously for the same order, `SELECT ... FOR UPDATE` on `orders` serializes them: the winner transitions the order (`CONFIRMED` or `CANCELLED`) and mutates stock once; the loser sees a terminal order and exits as a `200 OK` no-op.
6. **Unauthorized requests never touch the DB:** Invalid/missing `X-Webhook-Secret` returns `401` before any dedup insert or order lookup.

---

## 4. Acceptance Scenarios (Given / When / Then)

### Scenario 1 — Missing or Invalid Webhook Secret Rejected
- **Given** a valid placed order in `AWAITING_PAYMENT`.
- **When** `POST /api/v1/webhooks/payments` is called without `X-Webhook-Secret` or with a wrong secret.
- **Then** the API returns `401 Unauthorized` (`code = INVALID_WEBHOOK_SECRET`), no row is inserted in `payment_webhook_events`, and `Order` and `Stock` remain unchanged.

### Scenario 2 — `PaymentSucceeded` Happy Path
- **Given** an `OPEN` sale with `Stock (total=10, available=8, reserved=2, sold=0)` and an `AWAITING_PAYMENT` order for 2 jars.
- **When** `POST /api/v1/webhooks/payments` is called with valid `X-Webhook-Secret` and `{ "pspEventId": "evt_ok_1", "orderId": "<id>", "outcome": "SUCCEEDED" }`.
- **Then** the API returns `200 OK` (`status = PROCESSED`), `Order.status == CONFIRMED`, `Reservation.status == COMMITTED`, and `Stock == (total=10, available=8, reserved=0, sold=2)`.

### Scenario 3 — `PaymentFailed` Happy Path (**H9**)
- **Given** an `OPEN` sale with `Stock (total=10, available=8, reserved=2, sold=0)` and an `AWAITING_PAYMENT` order for 2 jars.
- **When** `POST /api/v1/webhooks/payments` is called with valid `X-Webhook-Secret` and `{ "pspEventId": "evt_fail_1", "orderId": "<id>", "outcome": "FAILED" }`.
- **Then** the API returns `200 OK` (`status = PROCESSED`), `Order.status == CANCELLED`, `Reservation.status == RELEASED`, and `Stock == (total=10, available=10, reserved=0, sold=0)`.

### Scenario 4 — Sequential Duplicate Webhook (`PaymentSucceeded` & `PaymentFailed`) (**H7**)
- **Given** a webhook with `pspEventId = "evt_dup_1"` has already been processed for an order.
- **When** the exact same webhook (`pspEventId = "evt_dup_1"`) is sent again.
- **Then** the API returns `200 OK` (`status = DUPLICATE`), `Stock` counters and `Order`/`Reservation` states remain unchanged, and only **1** row exists in `payment_webhook_events` for `evt_dup_1`.

### Scenario 5 — Concurrent Same-`pspEventId` Webhook Race (**H7**)
- **Given** an `AWAITING_PAYMENT` order for 2 jars (`Stock: available=8, reserved=2, sold=0`).
- **When** 10 concurrent HTTP threads simultaneously POST the **same** `pspEventId = "evt_race_1"` (`SUCCEEDED` — and in a second test, `FAILED`) via a `CountDownLatch`.
- **Then** all 10 threads receive `200 OK` (1 `PROCESSED`, 9 `DUPLICATE`), zero `500` errors occur, `Order` and `Reservation` transition **exactly once**, `Stock` is `(available=8, reserved=0, sold=2)` (or `(10, 0, 0)` for `FAILED`), and only **1** row exists in `payment_webhook_events`.

### Scenario 6 — Unknown `orderId` Returns `404` and Rolls Back Dedup Row
- **Given** no order exists with `orderId = <random-uuid>`.
- **When** `POST /api/v1/webhooks/payments` is called with `pspEventId = "evt_unknown_1"` and that unknown `orderId`.
- **Then** the API returns `404 Not Found` (`code = ORDER_NOT_FOUND`), and **zero** rows exist in `payment_webhook_events` for `evt_unknown_1`.

### Scenario 7 — New `pspEventId` on Already-Terminal `Order` (`200 OK` No-Op)
- **Given** an order is already `CONFIRMED` via `evt_1` (`Stock: available=8, reserved=0, sold=2`).
- **When** a webhook arrives with a **new** `pspEventId = "evt_2"` and `outcome = FAILED` (or `SUCCEEDED`) for the same order.
- **Then** the API returns `200 OK` (`status = PROCESSED`), `Order` remains `CONFIRMED`, `Reservation` remains `COMMITTED`, `Stock` stays `(8, 0, 2)`, and `evt_2` is recorded in `payment_webhook_events`.

### Scenario 8 — Database Constraint Defense-in-Depth (`V4`) & Module Boundaries
- **Given** an existing `payment_webhook_events` row with `psp_event_id = 'db-evt-1'`.
- **When** raw JDBC attempts to insert a duplicate `psp_event_id`, a blank `psp_event_id = '   '`, or an invalid `outcome = 'REFUNDED'`.
- **Then** PostgreSQL rejects all three with `DataIntegrityViolationException`, and `ModularityTest` (`ApplicationModules.verify()`) passes with zero cyclic dependencies.

---

## 5. Engineering Ownership Split (80/20)

- **AI (80%):**
  - Draft this spec (`docs/specs/slice-5-payment-webhooks-dedup.md`) and sync [docs/DATA_MODEL.md](../DATA_MODEL.md).
  - Scaffold boilerplate: `PaymentWebhookController`, `PaymentWebhookRequest`/`PaymentWebhookResponse`/`PaymentWebhookOutcome`, `PaymentSucceededEvent`/`PaymentFailedEvent`, `application.yml` webhook secret property, and repository interfaces.
  - Write DB constraint tests (`V4`) and Testcontainers PostgreSQL proof tests (Scenarios 1–8).
- **User (20%):**
  - Write/review Flyway `V4__create_payment_webhook_events.sql` (`UNIQUE`, `CHECK`, `NOT NULL`).
  - Implement core domain transitions: `Stock.commit(...)`, `Reservation.commit(...)`, `Order.confirm(...)`.
  - Implement the core `@Transactional` boundaries & locking/dedup logic: `InventoryService.commitReservation(...)` / `releaseReservation(...)` row locking, `PaymentWebhookService` secret verification + `ON CONFLICT DO NOTHING` dedup + event publication, and `OrderPaymentEventListener` row locking + terminal-state guard.
