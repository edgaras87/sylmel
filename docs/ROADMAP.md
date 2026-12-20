# Sylmel — Execution Roadmap (`v1` Active)

> Strategic context, Ubiquitous Language, Context Map, and `v1` / `v2` / `v3` Release Split live in [OVERVIEW.md](OVERVIEW.md).  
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
| **Webhook idempotency** | Deduplicated by PSP `eventId` + state transitions; repeated `Payment Succeeded` / `Payment Failed` webhooks return `200 OK` without duplicate commit or release. | **H7** |
| **Late payment vs. expiry** | **Option A (Strict terminal expiry):** Expired/cancelled reservations & orders never resurrect. A late `Payment Succeeded` webhook triggers an automatic **refund** via the `Payments` ACL. | **H8** |
| **Payment failure** | `Payment Failed` cancels the `Order` and immediately releases the reserved stock back to `availableQuantity`. | **H9** |
| **Scale & concurrency target** | Typical batch: ~200–500 jars. Proof-test burst target: **50–100 concurrent checkout threads** racing for the last 5–10 jars. Safety enforced in **PostgreSQL** (never JVM-only locks). | **H3** |

---

### 2. Design-Level Event Storming (`v1` Core)

*Legend: 🟨 Actor · 🟩 Read Model · 🟦 Command · 🟧 Domain Event · 🟪 Policy · 🟨(thick) Aggregate · 🩷 External System · 🟥 Hotspot*

```mermaid
flowchart LR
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
        EVT7 --> POL4["Auto-Refund\n(Option A)"]:::policy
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

### 3. Tactical Design Decisions (5 Lenses)

#### Lens 1 — Module Boundaries & Coupling
- **Package structure & enforcement:** Single build module with package-per-context (`com.sylmel.{catalog, inventory, ordering, payments}`), private internals under `internal/`, verified automatically by **Spring Modulith** (`ApplicationModules.of(...).verify()`). *(Rejected: multi-module Maven boilerplate in `v1`; convention-only with no automated check.)*
- **Cross-module communication:** Direct Java facade/port calls returning plain DTOs/records for commands/queries (`Ordering → Catalog / Inventory / Payments`), and **in-process Spring Domain Events** (`ApplicationEventPublisher` + `@EventListener`) for reactive notifications (`Inventory → ReservationExpiredEvent → Ordering`, `Payments → PaymentSucceeded/Failed → Ordering`) to prevent dependency-injection cycles.

#### Lens 2 — Transaction & Concurrency Boundaries
- **Checkout tx vs. PSP call (2A):** Split fast PostgreSQL transaction (`BatchSale == OPEN` + `idempotencyKey` + `Inventory.reserveStock()` + `Order(AWAITING_PAYMENT)` → commit) from the external `Payments.initiatePaymentSession()` call so DB connections and row locks are never held across network I/O; compensate (`release` + `cancel`) if PSP initiation fails.
- **Hot-row `Stock` concurrency (2B, H3):** Reject JVM `synchronized` (breaks on >1 instance) and `@Version` optimistic locking (retry storms on 1 hot SKU row). Deliberately defer picking between PostgreSQL **`SELECT ... FOR UPDATE`** vs. **atomic conditional `UPDATE`** to the H3 hardening slice (*naive → failing 50-thread proof test → fix*) and document the 4-option trade-off in a project ADR (`docs/decisions/`).
- **Webhook vs. expiry race (2C, H8):** Serialize `ConfirmOrder` (`PaymentSucceeded`) and `ExpireStaleReservations` on the `Reservation` row in PostgreSQL so only one transition from `ACTIVE` can win; if the webhook loses to `EXPIRED`, trigger the Option A auto-refund.

#### Lens 3 — Domain State & Invariants
- **Stock counter model (3A):** Denormalized **4-bucket accounting** on the per-SKU `stock` row (`total_quantity`, `available_quantity`, `reserved_quantity`, `sold_quantity`) updated atomically on every transition (`reserve`: `available - q, reserved + q`; `commit`: `reserved - q, sold + q`; `release/expire`: `reserved - q, available + q`) with PostgreSQL `CHECK (available + reserved + sold = total)` and all `>= 0`. *(Rejected: `available`-only or `SUM(reservations)` on checkout—slower under contention and cannot catch double-release leaks at the DB layer.)*
- **Defense-in-depth invariants (3B):** Enforce domain rules in **both** Java domain methods (clear business exceptions) and PostgreSQL constraints (`CHECK`, `UNIQUE`, `NOT NULL`) as the unbreakable safety net.
- **Explicit monotonic state machines:**
  - `BatchSale`: `SCHEDULED → OPEN → CLOSED`
  - `Reservation`: `ACTIVE → COMMITTED | RELEASED | EXPIRED` (terminal states immutable)
  - `Order`: `AWAITING_PAYMENT → CONFIRMED | CANCELLED` (terminal states immutable; **H8 Option A**)

#### Lens 4 — API & Idempotency Contracts
- **Checkout idempotency (4A, H5):** Required `Idempotency-Key` header on `POST /api/v1/orders`, backed by a PostgreSQL `UNIQUE (idempotency_key)` constraint + payload comparison (`sku`, `quantity`). Same key + same payload returns the existing `Order`; same key + different payload returns `409 Conflict`; simultaneous double-clicks resolve cleanly via unique-violation catch-and-read. *(Rejected: Java `existsByKey` check without DB `UNIQUE`—vulnerable to simultaneous double-click races.)*
- **`v1` REST surface & errors (4B):** Minimal endpoints (`/api/v1/batch-sales`, `/api/v1/orders`, `/api/v1/webhooks/payments` deduplicated by `pspEventId`) returning Spring Boot's **RFC 7807 `ProblemDetail`** with stable domain error codes (`SALE_NOT_OPEN`, `INSUFFICIENT_STOCK`, `QUANTITY_CAP_EXCEEDED`, `IDEMPOTENCY_CONFLICT`).

#### Lens 5 — Time, Failure & Compensation
- **Testable time & expiry sweep (5A, H6):** Inject `java.time.Clock` (`Clock.systemUTC()` in prod, controllable `Clock` in tests) so 15-minute expiry and late-payment races are tested deterministically in milliseconds with zero `Thread.sleep()`. Run the expiry sweeper via `@Scheduled` in prod (configurable/invocable directly in tests).
- **Failure compensation & stubbed PSP (5B, 2A, H8):** If PSP initiation fails after `ReserveStock + Order` commits, immediately release the reservation and cancel the order (with the 15-min expiry sweep as crash safety net). On late `PaymentSucceeded` after expiry (**H8 Option A**), keep `Order` `CANCELLED`, invoke `Payments.refundPayment(...)` once, and record the refund via our controllable `v1` stubbed `PaymentGateway`.

---

### 4. Tech Stack & Ordered `v1` Vertical Slices

#### Tech Stack (`v1`)
- **Language & Build:** Java 21 + Apache Maven 3.9
- **Framework:** Spring Boot 3.4.x (Web, Validation, Data JPA)
- **Database & Migrations:** PostgreSQL 16 + Flyway (`ddl-auto: validate` — all schema & `CHECK`/`UNIQUE` constraints live in explicit SQL migrations)
- **Modular Monolith Verification:** Spring Modulith (`spring-modulith-starter-test`)
- **Testing & Containers:** JUnit 5, AssertJ, **Testcontainers (PostgreSQL)** via Podman/Docker socket (real PostgreSQL for all persistence, constraint, and concurrency proof tests—no H2)

#### Ordered `v1` Vertical Slices

| Slice | Type | Scope & Hotspots | Done When |
| :--- | :--- | :--- | :--- |
| **[0. Walking Skeleton](specs/slice-0-walking-skeleton.md)** *(Done)* | Capability | Maven + Spring Boot 3 + Flyway + Testcontainers Postgres (Podman socket verified) + `Clock` bean + `ProblemDetail` handler + Spring Modulith boundary test | `mvn test` boots against Testcontainers Postgres and `ApplicationModules.verify()` passes. |
| **[1. Batch Sale & Stock Setup](specs/slice-1-batch-sale-stock.md)** *(Done)* | Capability (**H1**) | `BatchSale` (`SCHEDULED → OPEN → CLOSED`), 4-bucket `Stock` table + DB `CHECK` constraints, operator create/open/close + shopper availability read model | Operator creates & opens `BF-2026-500G`; shopper reads availability; DB rejects negative/unbalanced stock. |
| **[2. Happy-Path Checkout & PSP Stub](specs/slice-2-checkout-psp-stub.md)** *(Done)* | Capability (**H1, H4, 2A**) | `POST /api/v1/orders` with sale-open gate (**H1**), cap `1–6` (**H4**), naive `reserveStock` + `Order` commit in Tx 1, then stubbed PSP initiation **outside** Tx 1 (+ release/cancel compensation on PSP failure) | End-to-end checkout reserves stock & returns payment session; closed sale / `qty > 6` rejected; PSP failure releases stock. |
| **[3. Oversell Concurrency Proof & Fix](specs/slice-3-oversell-concurrency.md)** *(Done)* | **Hardening (H3)** | *Naive → failing 50-thread Testcontainers burst test → PostgreSQL `SELECT ... FOR UPDATE` fix → green* + **[ADR 0001](decisions/0001-stock-concurrency-locking.md)** (4-option lock trade-off table) | 50 threads racing for 5 jars never oversell; `available + reserved + sold == total` holds 100%. |
| **[4. Checkout Idempotency](specs/slice-4-checkout-idempotency.md)** *(Done)* | **Hardening (H5)** | *Failing proof tests (retry, payload mismatch `409`, simultaneous double-click) → PostgreSQL `UNIQUE (idempotency_key)` + catch-and-read fix → green* | Retries & concurrent double-clicks return the same `Order` with zero double-reservations. |
| **[5. Payment Webhooks & Dedup](specs/slice-5-payment-webhooks-dedup.md)** *(Done)* | **Hardening (H7, H9)** | `POST /api/v1/webhooks/payments` (`UNIQUE psp_event_id`), `PaymentSucceeded` → commit (`reserved → sold`) + confirm order; `PaymentFailed` → release (`reserved → available`) + cancel | Duplicate/concurrent webhooks return `200 OK` and commit/release stock **exactly once**. |
| **[6. Expiry Sweep & Late-Payment Race](specs/slice-6-expiry-late-payment.md)** *(Done)* | **Hardening (H6, H8)** | `@Scheduled` expiry sweep (`ReservationExpiredEvent` → cancel order) + on-touch `now < expiresAt` guard via injected `Clock` + **concurrent expiry vs. webhook race** → Option A auto-refund + **[ADR 0002](decisions/0002-late-payment-expiry-policy.md)** + **[EVENTS.md](EVENTS.md)** | Deterministic `Clock` tests prove abandoned holds recycle, and late `PaymentSucceeded` never resurrects expired orders (triggers 1 refund). **Tag `v1.0`**. |

---

## Future Releases *(Placeholders)*

- **`v2` — Multi-SKU, Fulfillment & Reliable Eventing:** Multiple seasonal harvests & jar formats, deadlock-free multi-SKU locking, `Fulfillment` & `Notifications` contexts, shipping fee policy (**H10**), pre-ship cancel/restock (**H11**), transit-damage refund (**H12**), Transactional Outbox + async broker.
- **`v3` — Accounts, Ops & Observability:** Customer accounts & operator auth (cross-order limits), waitlists/pre-orders, stock count adjustments (**H2**), metrics/tracing/dashboards.
