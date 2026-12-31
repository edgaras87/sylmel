# Sylmel — Execution Roadmap (`v1` Active)

> Strategic context, Ubiquitous Language, Context Map, and `v1` / `v2` / `v3` Release Split live in [OVERVIEW.md](../../OVERVIEW.md).  
> This document tracks **tactical design and vertical-slice execution for the active release (`v1`)** only.

---

## `v1` — Core Batch Sale & Oversell Safety

**Goal:** Deliver the complete single-SKU (`BF-2026-500G`, 500g jar) batch-sale checkout flow end-to-end as a Modular Monolith (Spring Boot + PostgreSQL only), proving oversell safety, checkout idempotency, timed reservation expiry, and webhook/expiry race handling (**Hotspots H1, H3–H9**).

### 1. Core Business Policies & Operating Assumptions

| Policy / Assumption | `v1` Rule | Hotspot |
| :--- | :--- | :--- |
| **Sale gate** | `BatchSale` lifecycle: `SCHEDULED → OPEN → CLOSED` (manual operator open/close in `v1`). Checkout allowed **only** when `OPEN`; `SCHEDULED` or `CLOSED` rejects immediately. | **H1** |
| **Per-order quantity cap** | `1 <= quantity <= 6` jars per order (single SKU per order in `v1`; cross-order limits wait for `v3` accounts; pre-orders deferred). | **H4** |
| **Pricing & currency** | `EUR` stored in integer **cents** (`unitPriceCents`, `totalCents`). Shipping fees deferred to `v2` (**H10**), so `totalCents = unitPriceCents * quantity`. | — |
| **Reservation TTL & expiry** | **15-minute** hold from reservation creation. Two-layered enforcement: **(1)** timed background sweep expires `ACTIVE` holds where `expires_at <= now` and returns stock; **(2)** on-touch guard on commit checks `status == ACTIVE && now < expires_at`. | **H6** |
| **Checkout idempotency** | Required `Idempotency-Key` header. Same key + same payload → returns existing `Order` without re-reserving. Same key + different payload → `409 Conflict`. | **H5** |
| **Webhook idempotency** | Deduplicated by `psp_event_id` + state transitions; repeated `Payment Succeeded` / `Payment Failed` webhooks return `200 OK` without duplicate commit or release. | **H7** |
| **Late payment vs. expiry** | **Strict terminal expiry + auto-refund:** Expired/cancelled reservations & orders never resurrect. A late `Payment Succeeded` webhook triggers an automatic **refund** via the `Payments` ACL ([ADR 0002](../../decisions/0002-late-payment-expiry-policy.md)). | **H8** |
| **Payment failure** | `Payment Failed` cancels the `Order` and immediately releases the reserved stock back to `availableQuantity`. | **H9** |
| **Scale & concurrency target** | Typical batch: ~200–500 jars. Proof-test burst target: **50–100 concurrent checkout threads** racing for the last 5–10 jars. Safety enforced in **PostgreSQL** (never JVM-only locks). | **H3** |

---

### 2. Design-Level Event Storming (Core Flows)

*Legend: 🟨 Actor · 🟩 Read Model · 🟦 Command · 🟧 Domain Event · 🟪 Policy · 🟨(thick) Aggregate · 🩷 External System · 🟥 Hotspot*

```mermaid
flowchart TB
    subgraph F1["1. Checkout & Reserve (H1, H3, H4, H5)"]
        direction LR
        ACT1["Shopper"]:::actor --> RM1["BatchSaleAvailability\n(status, price, availableQty)"]:::readmodel
        RM1 --> CMD1["PlaceOrder\n(sku, qty, idempotencyKey)"]:::command
        CMD1 --> POL1["Guard: Sale OPEN (H1),\n1<=qty<=6 (H4),\nIdempotencyKey (H5)"]:::policy
        POL1 --> CMD2["ReserveStock"]:::command
        CMD2 --> AGG1[["Stock + Reservation\n(Inventory)"]]:::aggregate
        AGG1 --> EVT1["StockReserved"]:::event
        AGG1 -.-> H3["🔥 H3: Oversell lock"]:::hotspot
        EVT1 --> AGG2[["Order\n(Ordering)"]]:::aggregate
        AGG2 --> EVT2["OrderPlaced\n(AWAITING_PAYMENT)"]:::event
        EVT2 --> POL2["After tx commit:\nInitiatePayment"]:::policy
        POL2 --> EXT1["Payments ACL\n(Stub PSP)"]:::external
        EXT1 --> EVT3["PaymentSessionCreated"]:::event
    end

    subgraph F2["2. Payment Webhook (H7, H8, H9)"]
        direction LR
        EXT2["PSP Webhook\n(eventId, outcome)"]:::external --> POL3["Verify & Dedup\nby eventId (H7)"]:::policy
        POL3 --> EVT4["PaymentSucceeded"]:::event
        POL3 --> EVT5["PaymentFailed"]:::event

        EVT4 --> CMD3["ConfirmOrder"]:::command
        CMD3 --> AGG3[["Order + Reservation"]]:::aggregate
        AGG3 -->|"ACTIVE & < expiresAt"| EVT6["ReservationCommitted\n→ OrderConfirmed"]:::event
        AGG3 -->|"EXPIRED / CANCELLED\n(🔥 H8 Late Payment)"| EVT7["LatePaymentDetected"]:::event
        EVT7 --> POL4["Auto-Refund\n(After Commit)"]:::policy
        POL4 --> EXT3["Payments ACL:\nRefundPayment"]:::external

        EVT5 --> CMD4["CancelOrder (H9)"]:::command
        CMD4 --> AGG4[["Order + Reservation"]]:::aggregate
        AGG4 --> EVT8["ReservationReleased\n→ OrderCancelled"]:::event
    end

    subgraph F3["3. Expiry Sweep (H6, H8)"]
        direction LR
        ACT2["Clock / Scheduler"]:::actor --> CMD5["ExpireStaleReservations"]:::command
        CMD5 --> AGG5[["Stock + Reservation\n(Inventory)"]]:::aggregate
        AGG5 --> EVT9["ReservationExpired"]:::event
        EVT9 --> POL5["Whenever expired:\nCancelExpiredOrder"]:::policy
        POL5 --> AGG6[["Order\n(Ordering)"]]:::aggregate
        AGG6 --> EVT10["OrderCancelled"]:::event
    end

    F1 ~~~ F2 ~~~ F3

    classDef actor fill:#8c6d00,stroke:#ffd54f,color:#ffffff,stroke-width:1.5px
    classDef readmodel fill:#1b5e20,stroke:#66bb6a,color:#ffffff,stroke-width:1.5px
    classDef command fill:#0d47a1,stroke:#42a5f5,color:#ffffff,stroke-width:1.5px
    classDef aggregate fill:#7a5900,stroke:#ffca28,color:#ffffff,stroke-width:3px
    classDef event fill:#b85000,stroke:#ff9800,color:#ffffff,stroke-width:1.5px
    classDef policy fill:#4a148c,stroke:#ab47bc,color:#ffffff,stroke-width:1.5px
    classDef external fill:#880e4f,stroke:#f06292,color:#ffffff,stroke-width:1.5px
    classDef hotspot fill:#a31515,stroke:#ef5350,color:#ffffff,stroke-width:1.5px
```

---

### 3. Tactical Design Summary

> Living persistence/locking truth lives in [DATA_MODEL.md](../../DATA_MODEL.md), event wiring in [EVENTS.md](../../EVENTS.md), and major trade-offs in [docs/decisions/](../../decisions/).

#### Module Boundaries & Events
- **Modular Monolith:** Single Maven module with package-per-context (`com.sylmel.{catalog, inventory, ordering, payments}`), private internals under `internal/`, verified automatically by **Spring Modulith** (`ModularityTest`).
- **Cross-module communication:** Direct facade calls for commands/queries (`Catalog → Inventory`, `Ordering → Catalog / Inventory / Payments`) and in-process Spring Domain Events for reactive notifications ([EVENTS.md](../../EVENTS.md)).

#### Transactions & Concurrency
- **Checkout Tx split:** Commit `ReserveStock + Order(AWAITING_PAYMENT)` in Tx 1, call external PSP initiation outside Tx 1, then attach session in Tx 2 or compensate (`release` + `cancel`) on failure ([Transaction & Lock Matrix](../../DATA_MODEL.md#4-transaction--lock-matrix-v1)).
- **Hot-row `Stock` locking (H3):** PostgreSQL `SELECT ... FOR UPDATE` (`PESSIMISTIC_WRITE`) chosen over JVM locks, `@Version`, and atomic `UPDATE` ([ADR 0001](../../decisions/0001-stock-concurrency-locking.md)).
- **Webhook vs. expiry race (H8):** Global lock order `Reservation → Stock → Order` prevents AB-BA deadlocks; late `PaymentSucceeded` after expiry triggers an `AFTER_COMMIT` auto-refund ([ADR 0002](../../decisions/0002-late-payment-expiry-policy.md)).

#### Domain State & Invariants
- **4-bucket stock accounting:** Denormalized per-SKU `stocks` counters (`total`, `available`, `reserved`, `sold`) updated atomically on every transition with `available + reserved + sold = total` and all `>= 0` ([DATA_MODEL.md](../../DATA_MODEL.md)).
- **Defense-in-depth invariants:** Domain rules enforced in **both** Java domain methods (clear business exceptions) and PostgreSQL constraints (`CHECK`, `UNIQUE`, `NOT NULL`) as the unbreakable safety net.
- **Explicit monotonic state machines:**
  - `BatchSale`: `SCHEDULED → OPEN → CLOSED`
  - `Reservation`: `ACTIVE → COMMITTED | RELEASED | EXPIRED` (terminal states immutable)
  - `Order`: `AWAITING_PAYMENT → CONFIRMED | CANCELLED` (terminal states immutable)

#### API & Idempotency
- **Checkout & webhook idempotency (H5, H7):** Required `Idempotency-Key` header on `POST /api/v1/orders` (`UNIQUE (idempotency_key)` + payload check, `409` on mismatch); webhook dedup via `UNIQUE (psp_event_id)`.
- **Error contract:** Spring Boot RFC 7807 `ProblemDetail` with stable domain error codes (`SALE_NOT_OPEN`, `INSUFFICIENT_STOCK`, `QUANTITY_CAP_EXCEEDED`, `IDEMPOTENCY_CONFLICT`).

#### Time, Expiry & Compensation
- **Testable time & expiry (H6):** Injected `java.time.Clock` (`MutableClock` in tests) drives both the `@Scheduled` `FOR UPDATE SKIP LOCKED` expiry sweeper and the on-touch `now < expiresAt` commit guard.
- **Compensation & stubbed PSP:** Failed PSP initiation releases stock and cancels the order immediately; late-payment refunds run via the controllable `v1` stubbed `PaymentGateway` outside the DB transaction.

---

### 4. Ordered Vertical Slices

*(Tech stack and local run instructions live in [README.md](../../../README.md).)*

| Slice | Type | Scope & Hotspots | Done When |
| :--- | :--- | :--- | :--- |
| **[0. Walking Skeleton](specs/slice-0-walking-skeleton.md)** *(Done)* | Capability | Maven + Spring Boot 3 + Flyway + Testcontainers Postgres (Podman socket verified) + `Clock` bean + `ProblemDetail` handler + Spring Modulith boundary test | `mvn test` boots against Testcontainers Postgres and `ApplicationModules.verify()` passes. |
| **[1. Batch Sale & Stock Setup](specs/slice-1-batch-sale-stock.md)** *(Done)* | Capability (**H1**) | `BatchSale` (`SCHEDULED → OPEN → CLOSED`), 4-bucket `Stock` table + DB `CHECK` constraints, operator create/open/close + shopper availability read model | Operator creates & opens `BF-2026-500G`; shopper reads availability; DB rejects negative/unbalanced stock. |
| **[2. Happy-Path Checkout & PSP Stub](specs/slice-2-checkout-psp-stub.md)** *(Done)* | Capability (**H1, H4**) | `POST /api/v1/orders` with sale-open gate (**H1**), cap `1–6` (**H4**), naive `reserveStock` + `Order` commit in Tx 1, then stubbed PSP initiation **outside** Tx 1 (+ release/cancel compensation on PSP failure) | End-to-end checkout reserves stock & returns payment session; closed sale / `qty > 6` rejected; PSP failure releases stock. |
| **[3. Oversell Concurrency Proof & Fix](specs/slice-3-oversell-concurrency.md)** *(Done)* | **Hardening (H3)** | *Naive → failing 50-thread Testcontainers burst test → PostgreSQL `SELECT ... FOR UPDATE` fix → green* + **[ADR 0001](../../decisions/0001-stock-concurrency-locking.md)** (4-option lock trade-off table) | 50 threads racing for 5 jars never oversell; `available + reserved + sold == total` holds 100%. |
| **[4. Checkout Idempotency](specs/slice-4-checkout-idempotency.md)** *(Done)* | **Hardening (H5)** | *Failing proof tests (retry, payload mismatch `409`, simultaneous double-click) → PostgreSQL `UNIQUE (idempotency_key)` + catch-and-read fix → green* | Retries & concurrent double-clicks return the same `Order` with zero double-reservations. |
| **[5. Payment Webhooks & Dedup](specs/slice-5-payment-webhooks-dedup.md)** *(Done)* | **Hardening (H7, H9)** | `POST /api/v1/webhooks/payments` (`UNIQUE psp_event_id`), `PaymentSucceeded` → commit (`reserved → sold`) + confirm order; `PaymentFailed` → release (`reserved → available`) + cancel | Duplicate/concurrent webhooks return `200 OK` and commit/release stock **exactly once**. |
| **[6. Expiry Sweep & Late-Payment Race](specs/slice-6-expiry-late-payment.md)** *(Done)* | **Hardening (H6, H8)** | `@Scheduled` expiry sweep (`ReservationExpiredEvent` → cancel order) + on-touch `now < expiresAt` guard via injected `Clock` + **concurrent expiry vs. webhook race** → strict terminal expiry & auto-refund + **[ADR 0002](../../decisions/0002-late-payment-expiry-policy.md)** + **[EVENTS.md](../../EVENTS.md)** | Deterministic `Clock` tests prove abandoned holds recycle, and late `PaymentSucceeded` never resurrects expired orders (triggers 1 refund). **Tag `v1.0`**. |
