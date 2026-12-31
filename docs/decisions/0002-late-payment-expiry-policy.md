# ADR 0002: Late-Payment vs. Expiry Policy (Strict Terminal Expiry + After-Commit Auto-Refund)

- **Status:** Accepted
- **Date:** 2026-12-20

## Context

In Sylmel's seasonal batch drops, shoppers receive a 15-minute reservation hold (`ACTIVE`) while completing external payment (**Hotspot H6**). Two real-world failure modes intersect at the 15-minute boundary (**Hotspot H8**):

1. **Abandoned holds:** Shoppers close the payment page without paying, so no webhook ever arrives. Without background expiry, reserved jars stay locked forever.
2. **Late `PaymentSucceeded` race:** A shopper pays right at the 15-minute mark (or a PSP webhook is delayed in transit). By the time `POST /api/v1/webhooks/payments` arrives, the reservation is already past `expires_at`—or the background expiry sweeper has already marked it `EXPIRED`, cancelled the `Order`, and returned the jars to `available_quantity` where another shopper may have already bought them.

Additionally, if the background expiry sweeper (`Reservation → Stock → Order`) and the payment webhook (`Order → Reservation → Stock`) acquire PostgreSQL row locks in opposite orders on the same order, concurrent execution causes AB-BA deadlocks (`40P01`).

We need clear, enforceable policies for:
1. Whether an expired order can ever be resurrected when a late payment succeeds.
2. When the compensating refund call runs relative to the PostgreSQL transaction.
3. How the sweeper and webhook serialize without deadlocks.

## Options Considered

### 1. Late Payment Policy (H8)

| Option | Oversell safety | State machine complexity | Shopper & ops experience |
| :--- | :---: | :--- | :--- |
| **Strict terminal expiry + automatic refund *(Chosen)*** | **Guaranteed (stock already recycled is never re-claimed)** | **Simple & monotonic (`EXPIRED` / `CANCELLED` are strictly terminal)** | **Predictable: shopper is automatically refunded if payment lands after the 15-min hold expires.** |
| **Resurrection (re-reserve stock if still available, else refund)** | Fragile (requires re-checking `BatchSale` open state + re-locking `Stock` + branching between confirm vs. refund) | High (non-monotonic `CANCELLED → CONFIRMED` / `EXPIRED → COMMITTED` transitions; breaks terminal-state invariants) | Slightly fewer refunds when stock remains, but unpredictable during sold-out drops and much harder to reason about and audit. |

### 2. Pre-Sweep Expiry Window (`now >= expiresAt` While Still `ACTIVE`)

| Option | Domain invariant enforcement | Conversion on near-boundary payments | Failure-mode safety |
| :--- | :--- | :--- | :--- |
| **Strict on-touch `now < expiresAt` guard *(Chosen)*** | **Immediate & deterministic via injected `Clock`** (two-layered expiry: on-touch correctness + background stock reclamation) | Slightly lower: a payment at `15m 05s` is refunded even if the sweeper has not yet visited the row | **High:** correctness never depends on `@Scheduled` sweeper tick timing or health; a stalled sweeper cannot let hours-old abandoned orders confirm after a drop closes |
| **Grace-until-swept** *(commit any `ACTIVE` reservation; only refund once sweeper marks `EXPIRED`)* | Coupled to background sweeper tick interval (e.g., randomly `15m 00s`–`15m 29s`) | Slightly higher: accepts payments that arrive before the sweeper releases the held jars (still oversell-safe because jars remain `reserved`) | **Lower:** if the sweeper stalls or pauses during an incident, abandoned orders remain confirmable indefinitely past drop close or shipping cutoffs |

### 3. Refund Execution Boundary

| Option | Holds DB locks over HTTP I/O? | Failure behavior | Complexity in `v1` |
| :--- | :---: | :--- | :---: |
| **`AFTER_COMMIT` listener outside DB tx *(Chosen)*** | **No** | Webhook tx commits (`Order = CANCELLED`, dedup saved); refund failure logs `ERROR` for manual/reconciliation recovery (`v2` upgrades to Outbox) | **Low** |
| **Inside webhook `@Transactional`** | Yes (violates [split-transaction boundary](../DATA_MODEL.md#4-transaction--lock-matrix-v1); risks pool exhaustion under slow PSP) | Rolls back dedup row on error, risking double-refund if PSP succeeded before a network drop | Low |
| **Local `refund_requests` table + retry worker (Outbox)** | No | Survives JVM crash & PSP outage automatically | Medium (explicitly deferred to `v2` Transactional Outbox in `ROADMAP.md`) |

### 4. Concurrency & Deadlock Prevention

- **Sweeper batching:** Bounded `SELECT ... FOR UPDATE SKIP LOCKED` (`LIMIT 50`) backed by a partial index `ON reservations (expires_at) WHERE status = 'ACTIVE'` so overlapping sweepers or in-flight webhooks never stall on locked rows.
- **Application `@Scheduled` + injected `Clock` `:now` (vs. PostgreSQL `pg_cron` + `NOW()`):** Keeping the sweeper in Java preserves Bounded Context boundaries (`inventory` publishes `ReservationExpiredEvent` → `ordering` cancels `orders` without cross-module SQL), keeps domain rules in one place, avoids app-vs-DB clock skew, and enables millisecond deterministic tests via `MutableClock`.
- **Global lock ordering:** Both the expiry sweeper and the payment webhook acquire PostgreSQL row locks in the exact same order: **`Reservation → Stock → Order`** (webhook reads `order.reservationId` via a scalar projection query so `Order` stays out of Hibernate's L1 cache before locking `Reservation`, `Stock`, and finally `Order`).

## Decision

1. **Adopt strict terminal expiry + automatic refund:**
   - `Reservation.EXPIRED` and `Order.CANCELLED` are immutable terminal states and never resurrect.
   - Enforce expiry in two layers using injected `java.time.Clock`: a periodic `@Scheduled` sweeper (`FOR UPDATE SKIP LOCKED`, bounded batch) and an on-touch `now < expiresAt` guard inside `InventoryService.commitReservation(...)`.
2. **Execute `PaymentsFacade.refundPayment(...)` after DB commit:**
   - When `OrderPaymentEventListener` detects a late `PaymentSucceeded` (`EXPIRED_ON_TOUCH`, `ALREADY_EXPIRED`, or `ALREADY_RELEASED`), it ensures `Order` is `CANCELLED` and publishes an internal `LatePaymentDetectedEvent` inside `ordering`.
   - A `@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)` listener in `ordering` invokes `PaymentsFacade.refundPayment(...)` outside the PostgreSQL transaction, preserving strict acyclic module boundaries (`ordering → payments`).
   - If `refundPayment(...)` fails, log an `ERROR` with `orderId`, `pspEventId`, and `amountCents` without rolling back the committed webhook transaction.
3. **Enforce strict global lock order (`Reservation → Stock → Order`):**
   - Eliminates AB-BA deadlocks between concurrent expiry sweeps and payment webhooks.

## Consequences

- **Positive:**
  - Monotonic state machines stay intact (`EXPIRED` and `CANCELLED` are truly terminal), eliminating resurrection edge cases and oversell risk.
  - PostgreSQL connections and row locks are never held across external PSP refund calls (consistent with [checkout Tx 1](../DATA_MODEL.md#4-transaction--lock-matrix-v1)).
  - Concurrent expiry sweeps and payment webhooks serialize cleanly in PostgreSQL with zero AB-BA deadlocks.
  - `V4` webhook deduplication (`UNIQUE (psp_event_id)`) guarantees a retried late webhook triggers **at most 1** refund.
- **Tradeoffs:**
  - A shopper whose card capture completes seconds after the 15-minute window is refunded even if jars happen to remain in stock or the sweeper has not yet visited the row. We accept this to keep the 15-minute rule strictly deterministic in the domain—correctness must never depend on `@Scheduled` sweeper tick timing or health (e.g., a stalled sweeper must never allow a 2-hour-old abandoned order to confirm after a batch sale closes).
  - *Future frontend note (`v2+`):* Keep `DEFAULT_TTL = 15 minutes` in `v1` (backend-only). When a storefront UI is added later, show a slightly shorter countdown than the backend `expires_at` (e.g., 1–2 minute grace buffer for payment-gateway/webhook latency) so shoppers get a soft UX cushion while the backend keeps its strict deterministic `now < expiresAt` guard.
  - In `v1`, if the JVM crashes between DB commit and `AFTER_COMMIT` refund completion (or the PSP is down during the refund call), recovery relies on `ERROR` logs and PSP reconciliation until `v2` introduces a Transactional Outbox with durable retries.
