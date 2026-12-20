# Slice 6 — Expiry Sweep & Late-Payment Race

- **Status:** Implemented
- **Branch:** `feat/slice-6-expiry-late-payment`
- **Roadmap ref:** [ROADMAP.md](../ROADMAP.md) (Slice 6; Hotspots **H6** Reservation Expiry & **H8** Late Payment vs. Expiry, **Lens 2C, 5A, 5B** + [ADR 0002](../decisions/0002-late-payment-expiry-policy.md))
- **Verified by:** [ReservationExpiryIntegrationTest.java](../../src/test/java/com/sylmel/inventory/ReservationExpiryIntegrationTest.java), [ExpiryLatePaymentRaceIntegrationTest.java](../../src/test/java/com/sylmel/payments/ExpiryLatePaymentRaceIntegrationTest.java), [ReservationTest.java](../../src/test/java/com/sylmel/inventory/internal/ReservationTest.java), [PaymentWebhookDedupIntegrationTest.java](../../src/test/java/com/sylmel/payments/PaymentWebhookDedupIntegrationTest.java), [ModularityTest.java](../../src/test/java/com/sylmel/ModularityTest.java)

---

## 1. Goal & Scope

- **Goal:** Implement two-layered 15-minute reservation expiry (**H6**: `@Scheduled` background sweep returning abandoned stock + on-touch `now < expiresAt` guard on commit via injected `Clock`), and harden the concurrent expiry-sweep vs. `PaymentSucceeded` webhook race (**H8**) with deadlock-free PostgreSQL row locking and strict terminal expiry + automatic refund (`PaymentsFacade.refundPayment(...)` executed after transaction commit).
- **Failure-Mode Progression (`AGENTS.md`):**
  1. Commit this spec and [ADR 0002](../decisions/0002-late-payment-expiry-policy.md) on `feat/slice-6-expiry-late-payment`.
  2. Add Flyway `V5` partial index migration (`reservations`), sync [DATA_MODEL.md](../DATA_MODEL.md), add controllable `MutableClock` test infrastructure, and implement the `@Scheduled` expiry sweeper (`ReservationExpiredEvent` → `Ordering` cancels order) + basic on-touch `now < expiresAt` guard (while keeping Slice 5's `Order → Reservation → Stock` webhook lock order and no auto-refund yet). Happy-path expiry sweep and deterministic `Clock` tests pass.
  3. Commit **failing** Testcontainers PostgreSQL proof tests (`ExpiryLatePaymentRaceIntegrationTest`) demonstrating that:
     - Late `PaymentSucceeded` after expiry fails to issue an automatic refund (or errors out on expired reservations).
     - Concurrent expiry sweeps racing against `PaymentSucceeded` webhooks for the same expiring reservations trigger AB-BA lock deadlocks (`40P01`) or inconsistent outcomes when lock order diverges (`Order → Reservation` vs. `Reservation → Order`).
  4. Apply the hardened fix (user's 20% ownership): unify lock acquisition to strict **`Reservation → Stock → Order`** order, handle all commit outcomes cleanly without rolling back the webhook transaction, and trigger `PaymentsFacade.refundPayment(...)` via `@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)` on `LatePaymentDetectedEvent`, turning all tests green.
  5. Close out Slice 6: add [EVENTS.md](../EVENTS.md) Event Catalog, optionally inspect Spring Modulith `Documenter` output, mark this spec `Implemented`, link it from [ROADMAP.md](../ROADMAP.md), and prepare tag `v1.0`.
- **Out of Scope:**
  - Transactional Outbox / async broker retry for failed refund calls → **`v2`** (`v1` logs an `ERROR` with `orderId`, `pspEventId`, and `amountCents` if `refundPayment` throws after commit).
  - Multi-SKU expiry and multi-row stock lock sorting → **`v2`**.
  - Customer email/SMS notifications for expired orders or refunds → **`v2`**.
  - Historical archival/partitioning of `EXPIRED` reservations → **`v2+`**.

---

## 2. Contracts & Design

### 2.1 Database Migration (`V5__add_active_reservations_expiry_index.sql`)
Owned exclusively by `inventory`:

```sql
CREATE INDEX idx_reservations_active_expires_at
    ON reservations (expires_at)
    WHERE status = 'ACTIVE';
```

- Partial index keeps the sweeper's hot lookup (`WHERE status = 'ACTIVE' AND expires_at <= :now ORDER BY expires_at ASC LIMIT 50`) fast and compact even as historical `COMMITTED`, `RELEASED`, and `EXPIRED` rows grow.
- No table or column changes are needed (`reservations.status` already permits `EXPIRED` via `V2` `CHECK` constraint).

### 2.2 Two-Layered Expiry Enforcement (**H6**, **Lens 5A**)

#### Layer 1 — Background Expiry Sweeper (`inventory`)
- **Scheduler:** `@Scheduled(fixedDelayString = "${sylmel.inventory.expiry-sweep-delay:PT30S}")` in `inventory.internal` (enabled via `@EnableScheduling`; configurable/disabled or invocable directly in tests via a package/facade entry point `InventoryFacade.expireStaleReservations()`).
- **Batching & Locking:**
  - Processes expired holds in bounded batches (default `LIMIT 50`, configurable via `sylmel.inventory.expiry-sweep-batch-size: 50`).
  - Uses native PostgreSQL `SELECT ... FOR UPDATE SKIP LOCKED`:
    ```sql
    SELECT * FROM reservations
    WHERE status = 'ACTIVE'
      AND expires_at <= :now
    ORDER BY expires_at ASC
    LIMIT :batchSize
    FOR UPDATE SKIP LOCKED
    ```
  - `SKIP LOCKED` ensures overlapping sweeper ticks or multiple app instances never block on rows currently locked by an in-flight webhook or another sweeper.
- **Per-batch transaction (`InventoryService.expireStaleReservations()`):**
  1. Query up to `batchSize` expired `ACTIVE` reservations using `clock.instant()`. If empty, return `0` immediately (0 row locks acquired).
  2. For each locked `Reservation`:
     - Call `reservation.expire(now)` (`ACTIVE → EXPIRED`, requires `!now.isBefore(expiresAt)`).
     - Lock `Stock` (`findBySkuForUpdate`), call `stock.release(reservation.getQuantity(), now)` (`reserved → available`), save both.
     - Publish `ReservationExpiredEvent(UUID reservationId, String sku, int quantity, Instant expiredAt)`.
  3. Synchronous `@EventListener` in `ordering.internal` consumes `ReservationExpiredEvent`:
     - Looks up and locks the `Order` by `reservationId` (`findByReservationIdForUpdate`).
     - If `Order` is `AWAITING_PAYMENT`, calls `order.cancel(now)` and saves.
     - If `Order` is already `CANCELLED`, logs `DEBUG`/`WARN` no-op.

#### Layer 2 — On-Touch Expiry Guard on Commit (`inventory`)
- Even before the periodic sweeper visits a reservation (e.g., at `T = 15m 05s` when the next tick is `15m 30s`), `InventoryFacade.commitReservation(UUID reservationId)` enforces `now < expiresAt` using the injected `Clock`.
- To avoid unchecked exceptions marking the outer webhook `@Transactional` as `rollbackOnly`, `commitReservation` returns a typed `CommitReservationResult(ReservationView reservation, CommitOutcome outcome)` where `CommitOutcome` is:
  - `COMMITTED`: Reservation was `ACTIVE` and `now.isBefore(expiresAt)` → transitioned `ACTIVE → COMMITTED`, `Stock` moved `reserved → sold`.
  - `EXPIRED_ON_TOUCH`: Reservation was `ACTIVE`, **but** `!now.isBefore(expiresAt)` → immediately transitioned `ACTIVE → EXPIRED` and `Stock` moved `reserved → available` inside the same lock.
  - `ALREADY_EXPIRED`: Reservation was already `EXPIRED` (sweeper won earlier).
  - `ALREADY_RELEASED`: Reservation was already `RELEASED` (e.g., prior `PaymentFailed`).
  - `ALREADY_COMMITTED`: Reservation was already `COMMITTED` (idempotent guard).

### 2.3 Deadlock-Free Lock Ordering (**Lens 2C**)
Every transaction that touches both `reservations` and `orders` acquires PostgreSQL row locks in the **strict global order**:

```text
Reservation (FOR UPDATE)  →  Stock (FOR UPDATE)  →  Order (FOR UPDATE)
```

- **Expiry sweep path:** Locks `Reservation` (`FOR UPDATE SKIP LOCKED`) → locks `Stock` (`FOR UPDATE`) → publishes `ReservationExpiredEvent` → listener locks `Order` (`FOR UPDATE`).
- **Payment webhook path (`OrderPaymentEventListener`):**
  1. Reads `Order` **without** a lock (`findById`) solely to verify existence (`404 ORDER_NOT_FOUND` if missing) and read its immutable `reservationId`.
  2. Calls `inventoryFacade.commitReservation(reservationId)` (or `releaseReservation(reservationId)`), which locks **`Reservation` first**, then **`Stock`**.
  3. Locks **`Order`** (`findByIdForUpdate`) and applies the state transition (`confirm` or `cancel`).
- Because `order.reservationId` is immutable (`UNIQUE`, set at creation) and both flows lock `Reservation → Stock → Order`, AB-BA deadlocks between concurrent expiry sweeps and webhooks are eliminated.

### 2.4 Late-Payment Auto-Refund Contract (**H8**, **Lens 2A & 5B**)
- **`PaymentsFacade` (public API):**
  - Add `RefundResult refundPayment(UUID orderId, String pspEventId, int amountCents, String currency)`.
  - `RefundResult(String refundId, UUID orderId, String pspEventId, int amountCents, String currency)`.
- **`PaymentGateway` & `StubPaymentGateway`:**
  - Add `RefundResult refund(UUID orderId, String pspEventId, int amountCents, String currency)`.
  - `StubPaymentGateway` records every issued refund in a thread-safe list (`getRecordedRefunds()`), supports `failNextRefund(String reason)` for failure-handling tests, and clears both in `reset()`.
- **`AFTER_COMMIT` Transaction Boundary (`ordering.internal`):**
  - When `OrderPaymentEventListener.onPaymentSucceeded` receives `EXPIRED_ON_TOUCH`, `ALREADY_EXPIRED`, or `ALREADY_RELEASED`:
    1. Locks `Order` (`findByIdForUpdate`). If still `AWAITING_PAYMENT`, cancels it (`order.cancel(now)`). Never resurrects a `CANCELLED` order.
    2. Logs `WARN` describing the late payment (`pspEventId`, `orderId`, `CommitOutcome`).
    3. Publishes internal `LatePaymentDetectedEvent(UUID orderId, String pspEventId, int amountCents, String currency)`.
  - After the webhook DB transaction **commits** (releasing all DB locks and the connection), `LatePaymentRefundListener` (`@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)` in `ordering.internal`) calls `paymentsFacade.refundPayment(...)`.
  - If `refundPayment(...)` throws `PaymentGatewayException` (or any runtime error), the listener catches and logs an `ERROR` with `orderId`, `pspEventId`, and `amountCents` for ops/manual reconciliation—the webhook still returns `200 OK` and `Order` remains `CANCELLED`.
  - Module dependency stays strictly acyclic (`ordering → payments`, verified by `ModularityTest`).

### 2.5 Deterministic Time in Tests (`MutableClock`, **Lens 5A**)
- Add `MutableClock extends Clock` (backed by `AtomicReference<Instant>`, truncated to microsecond precision to match PostgreSQL `TIMESTAMPTZ` and [ClockConfig.java](../../src/main/java/com/sylmel/shared/ClockConfig.java)) registered as a `@Primary` bean via `@TestConfiguration` for time-sensitive integration tests.
- Tests advance time deterministically (`mutableClock.advance(Duration.ofMinutes(15))`) with zero `Thread.sleep()`, and reset the clock in `@BeforeEach` / `@AfterEach`.

---

## 3. Invariants & Edge Cases

1. **Exact expiry boundary (`now < expiresAt`):**
   - At `now == expiresAt - 1ms`: reservation is still valid → `PaymentSucceeded` commits (`COMMITTED` + `CONFIRMED`, 0 refunds); sweeper does **not** expire it.
   - At `now == expiresAt` (and any `now > expiresAt`): reservation is expired → sweeper expires it (`EXPIRED` + `CANCELLED`, stock returned); on-touch `PaymentSucceeded` rejects commit (`EXPIRED_ON_TOUCH` → `EXPIRED` + `CANCELLED` + 1 refund).
2. **Strict terminal expiry (never resurrect):** Once `Reservation` is `EXPIRED` or `Order` is `CANCELLED`, no subsequent `PaymentSucceeded` can ever transition them to `COMMITTED` or `CONFIRMED`.
3. **Exactly-one refund per late `pspEventId`:** Duplicate deliveries of the same late `pspEventId` are absorbed by `V4` webhook deduplication (`ON CONFLICT DO NOTHING` → `DUPLICATE`), so `LatePaymentDetectedEvent` fires once and `StubPaymentGateway` records **exactly 1 refund**.
4. **No refund on duplicate `PaymentSucceeded` for an already-`CONFIRMED` order:** If `Reservation` is `ALREADY_COMMITTED`, the order was fulfilled—return `200 OK` no-op with **0 refunds**.
5. **4-bucket stock conservation under concurrent expiry + webhook race:** Under any interleaving of expiry sweeps and `PaymentSucceeded` webhooks across multiple orders, every order settles cleanly into **either** `(COMMITTED, CONFIRMED, 0 refunds)` **or** `(EXPIRED, CANCELLED, 1 refund)`, with zero deadlocks (`40P01`), zero `500`s, and `available + reserved + sold == total` holding 100%.
6. **Non-blocking refund failure:** If `PaymentsFacade.refundPayment(...)` fails after commit, the DB state (`Order = CANCELLED`, `Reservation = EXPIRED`, stock returned, webhook dedup recorded) remains intact and an `ERROR` is logged.
7. **Batch bound & `SKIP LOCKED`:** When more than `batchSize` reservations are expired, each sweep expires at most `batchSize` rows and subsequent sweeps drain the rest without double-releasing stock.

---

## 4. Acceptance Scenarios (Given / When / Then)

### Scenario 1 — Abandoned Reservation Expires on Sweep and Recycles Stock (**H6**)
- **Given** an `OPEN` sale with `Stock (total=10, available=8, reserved=2, sold=0)` and an `AWAITING_PAYMENT` order created at `T = 12:00:00` (`expiresAt = 12:15:00`).
- **When** `MutableClock` advances to `12:14:59.999` and the sweeper runs → nothing expires. Then `MutableClock` advances to `12:15:00.000` and the sweeper runs.
- **Then** `Reservation.status == EXPIRED`, `Order.status == CANCELLED`, `Stock == (total=10, available=10, reserved=0, sold=0)`, and another shopper can now reserve all 10 jars.

### Scenario 2 — On-Touch Expiry Guard Catches Late Payment Before Sweeper Runs (**H6, H8**)
- **Given** an `AWAITING_PAYMENT` order for 2 jars (`Stock: available=8, reserved=2, sold=0`, `expiresAt = 12:15:00`).
- **When** `MutableClock` advances to `12:15:01` and `POST /api/v1/webhooks/payments` (`SUCCEEDED`) arrives **before** the sweeper has run.
- **Then** the webhook returns `200 OK`, `Reservation.status == EXPIRED`, `Order.status == CANCELLED`, `Stock == (available=10, reserved=0, sold=0)`, and `StubPaymentGateway` records **exactly 1 refund** for `order.totalCents`.

### Scenario 3 — Late `PaymentSucceeded` After Sweeper Already Expired Order (**H8**)
- **Given** an order already expired by the sweeper (`Reservation = EXPIRED`, `Order = CANCELLED`, `Stock: available=10, reserved=0, sold=0`).
- **When** a late `POST /api/v1/webhooks/payments` (`SUCCEEDED`, `pspEventId = "evt_late_1"`) arrives—and is then retried once with the same `pspEventId`.
- **Then** both calls return `200 OK` (`PROCESSED`, then `DUPLICATE`), `Order` remains `CANCELLED`, `Reservation` remains `EXPIRED`, `Stock` stays `(10, 0, 0)`, and `StubPaymentGateway` records **exactly 1 refund** total.

### Scenario 4 — Concurrent Expiry Sweep vs. `PaymentSucceeded` Webhook Race (**H8, Lens 2C**)
- **Given** 20 `AWAITING_PAYMENT` orders (1 jar each, `Stock: total=20, available=0, reserved=20, sold=0`) whose `expiresAt` is reached (`MutableClock` advanced to `expiresAt`).
- **When** concurrent threads simultaneously invoke `expireStaleReservations()` and `POST /api/v1/webhooks/payments` (`SUCCEEDED`) for all 20 orders via a `CountDownLatch`.
- **Then**:
  - Zero HTTP `500` errors and zero PostgreSQL deadlocks (`40P01`).
  - Every order ends in `(EXPIRED, CANCELLED)` with **1 refund** (since `now >= expiresAt`, on-touch guard and sweeper both enforce strict terminal expiry).
  - `Stock == (total=20, available=20, reserved=0, sold=0)` (4-bucket invariant holds 100%).
- *(And in a second race test with `now < expiresAt` for half the orders and `now >= expiresAt` for the rest, each valid order settles cleanly to `(COMMITTED, CONFIRMED, 0 refunds)` while each expired order settles to `(EXPIRED, CANCELLED, 1 refund)` with zero deadlocks.)*

### Scenario 5 — Refund Gateway Failure Does Not Corrupt DB State (**Lens 5B**)
- **Given** an expired order (`EXPIRED` + `CANCELLED`) and `StubPaymentGateway.failNextRefund("PSP timeout")`.
- **When** a late `PaymentSucceeded` webhook arrives.
- **Then** `Order` remains `CANCELLED`, `Reservation` remains `EXPIRED`, `Stock` remains intact, the webhook dedup row stays committed, and `PaymentGatewayException` is handled cleanly without rolling back the transaction.

### Scenario 6 — Bounded Batch Sweeping (`LIMIT`) & Module Boundaries
- **Given** 5 expired `ACTIVE` reservations and a sweep batch size of `2` (or 60 expired reservations with default batch size `50`).
- **When** `expireStaleReservations()` runs repeatedly until it returns `0`.
- **Then** each call expires at most `batchSize` reservations, all reservations end `EXPIRED` with matching `CANCELLED` orders and full stock restored, and `ModularityTest` (`ApplicationModules.verify()`) passes with zero cyclic dependencies.

---

## 5. Engineering Ownership Split (80/20)

- **AI (80%):**
  - Draft this spec (`docs/specs/slice-6-expiry-late-payment.md`), [ADR 0002](../decisions/0002-late-payment-expiry-policy.md), [EVENTS.md](../EVENTS.md), and sync [DATA_MODEL.md](../DATA_MODEL.md).
  - Scaffold boilerplate: `MutableClock` + `@TestConfiguration`, `ReservationExpiredEvent`, `CommitOutcome` / `CommitReservationResult`, `RefundResult`, `LatePaymentDetectedEvent`, `StubPaymentGateway` refund recording, `application.yml` sweeper properties, and Testcontainers proof tests (Scenarios 1–6).
- **User (20%):**
  - Write/review Flyway `V5__add_active_reservations_expiry_index.sql`.
  - Implement core domain transitions & queries: `Reservation.expire(Instant now)`, `ReservationRepository` `FOR UPDATE SKIP LOCKED` query, and `OrderRepository.findByReservationIdForUpdate(...)`.
  - Implement the core `@Transactional` boundaries & lock ordering: `InventoryService.expireStaleReservations()` + on-touch guard in `commitReservation(...)`, `OrderPaymentEventListener` (`Reservation → Stock → Order` lock order + `LatePaymentDetectedEvent` publication), `OrderReservationEventListener` (`ReservationExpiredEvent`), and `LatePaymentRefundListener` (`@TransactionalEventListener(phase = AFTER_COMMIT)`).
