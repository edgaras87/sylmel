# Sylmel — Data Model (`v1`)

> Living overview of table ownership, schema boundaries, and entity relationships across bounded contexts.  
> Exact column types, indexes, and `CHECK`/`UNIQUE` constraints live in [src/main/resources/db/migration/](../src/main/resources/db/migration/) (single source of truth).  
> **Keep updated whenever a Flyway migration adds or alters tables or relations.**

---

## 1. Bounded Context Ownership

| Bounded Context | Tables Owned | Cross-Module DB FKs |
| :--- | :--- | :--- |
| `catalog` | `batch_sales` | None |
| `inventory` | `stocks`, `reservations` | None (intra-module FK `reservations.sku → stocks.sku`) |
| `ordering` | `orders` | None (`sku` and `reservation_id` are logical references only) |
| `payments` | `payment_webhook_events` | None (`order_id` is a logical reference only) |

---

## 2. Entity-Relationship Diagram (`V1`–`V5`)

*Solid lines = enforced PostgreSQL foreign keys (intra-module only). Dashed lines = logical cross-module references (no DB FK).*
*Key performance indexes: `V5` adds partial index `idx_reservations_active_expires_at` on `reservations (expires_at) WHERE status = 'ACTIVE'` for bounded expiry sweeps.*

```mermaid
erDiagram
    BATCH_SALES {
        uuid id PK
        varchar sku UK
        varchar name
        int unit_price_cents
        char currency "EUR"
        varchar status "SCHEDULED|OPEN|CLOSED"
        timestamptz created_at
        timestamptz opened_at
        timestamptz closed_at
    }

    STOCKS {
        varchar sku PK
        int total_quantity "> 0"
        int available_quantity ">= 0"
        int reserved_quantity ">= 0"
        int sold_quantity ">= 0"
        timestamptz created_at
        timestamptz updated_at
    }

    RESERVATIONS {
        uuid id PK
        varchar sku FK "-> stocks.sku"
        int quantity "> 0"
        varchar status "ACTIVE|COMMITTED|RELEASED|EXPIRED"
        timestamptz created_at
        timestamptz expires_at "> created_at"
        timestamptz updated_at
    }

    ORDERS {
        uuid id PK
        varchar sku "logical ref (no FK)"
        uuid reservation_id UK "logical ref (no FK)"
        varchar idempotency_key UK "non-blank, <=128"
        int quantity "1..6"
        int unit_price_cents "> 0"
        int total_cents "= unit_price * qty"
        char currency "EUR"
        varchar status "AWAITING_PAYMENT|CONFIRMED|CANCELLED"
        varchar payment_session_id "nullable"
        varchar payment_redirect_url "nullable"
        timestamptz created_at
        timestamptz updated_at
    }

    PAYMENT_WEBHOOK_EVENTS {
        uuid id PK
        varchar psp_event_id UK "non-blank, <=128"
        uuid order_id "logical ref (no FK)"
        varchar outcome "SUCCEEDED|FAILED"
        timestamptz received_at
    }

    STOCKS ||--o{ RESERVATIONS : "FK by sku"
    BATCH_SALES ||..|| STOCKS : "logical ref by sku"
    ORDERS ||..|| RESERVATIONS : "logical ref by reservation_id"
    PAYMENT_WEBHOOK_EVENTS }o..|| ORDERS : "logical ref by order_id"
```

---

## 3. Why This Boundary Pattern

- **One PostgreSQL database, strictly separate tables per bounded context:** Each module only reads and writes its own tables through its `internal/` repositories (enforced by Spring Modulith). No cross-module FKs and no cross-module SQL joins mean any module can be extracted into its own database/service later without untangling schema coupling.
- **Local ACID without premature distributed-systems tax:** Sharing one Postgres instance in `v1` keeps a single Flyway migration pipeline, a single connection pool, and local ACID transactions where needed (e.g., atomic `BatchSale` + `Stock` creation, or `ReserveStock` + `Order` in checkout Tx 1).
- **Intra-module FKs are encouraged:** Tables inside the same bounded context (like `reservations.sku → stocks.sku` inside `inventory`) *should* use real foreign keys for referential integrity.
- **Future escalation path:** If DB-level permission isolation is ever needed inside the monolith, move each context into its own PostgreSQL `SCHEMA` (`inventory.stocks`, `ordering.orders`). Only split into physically separate databases if a context is extracted into an independently deployed service.

---

## 4. Transaction & Lock Matrix (`v1`)

To prevent AB-BA deadlocks (SQLSTATE `40P01`) across concurrent flows, every multi-table transaction acquires locks **strictly left-to-right** in one global order: **`1. reservations → 2. stocks → 3. orders`** (see [ADR 0001](decisions/0001-stock-concurrency-locking.md) and [ADR 0002](decisions/0002-late-payment-expiry-policy.md)). All locking queries are named `*ForUpdate*`.

**Legend:**
- 🟥 **Row-locked (`FOR UPDATE` / `FOR UPDATE SKIP LOCKED`)**
- 🟦 **Unlocked write (`INSERT` new / plain `UPDATE`)**
- 🟪 **External PSP call** *(outside DB transaction, after `COMMIT`)*

```mermaid
flowchart TB
    subgraph Checkout["Place Order (Tx 1 -> PSP -> Tx 2)"]
        direction LR
        P1["2. stocks: FOR UPDATE"]:::lock --> P2["reservations + orders: INSERT new"]:::write
        P2 -. "COMMIT" .-> P3(["External PSP: createSession"]):::external
        P3 -. "Tx 2" .-> P4["3. orders: UPDATE unlocked"]:::write
    end

    subgraph Compensate["Compensate PSP Failure"]
        direction LR
        C1["1. reservations: FOR UPDATE"]:::lock --> C2["2. stocks: FOR UPDATE"]:::lock --> C3["3. orders: FOR UPDATE"]:::lock
    end

    subgraph Webhook["Payment Webhook (dedup ON CONFLICT)"]
        direction LR
        W1["1. reservations: FOR UPDATE"]:::lock --> W2["2. stocks: FOR UPDATE"]:::lock --> W3["3. orders: FOR UPDATE"]:::lock
        W3 -. "COMMIT (late payment)" .-> W4(["External PSP: auto-refund"]):::external
    end

    subgraph Expiry["Expiry Sweep"]
        direction LR
        E1["1. reservations: FOR UPDATE SKIP LOCKED"]:::lock --> E2["2. stocks: FOR UPDATE (sorted sku)"]:::lock --> E3["3. orders: FOR UPDATE"]:::lock
    end

    Checkout ~~~ Compensate ~~~ Webhook ~~~ Expiry

    classDef lock fill:#880808,stroke:#ef9a9a,color:#ffffff,stroke-width:1.5px
    classDef write fill:#1565c0,stroke:#64b5f6,color:#ffffff,stroke-width:1.5px
    classDef external fill:#4a148c,stroke:#ab47bc,color:#ffffff,stroke-width:1.5px
```

| Write Flow | Transaction Owner *(+ sync listeners)* | `1. reservations` | `2. stocks` | `3. orders` | External Calls (Outside Transaction) |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **Place order (Tx 1)** | `OrderPlacementTx` | `INSERT` *(new)* | `FOR UPDATE` | `INSERT` *(`UNIQUE` key)* | PSP session — after Tx 1 commits (`CheckoutService`) |
| **Attach payment session (Tx 2)** | `OrderPlacementTx` | — | — | `UPDATE` *(unlocked)* | None |
| **Compensate PSP failure** | `OrderPlacementTx` | `FOR UPDATE` | `FOR UPDATE` | `FOR UPDATE` | None |
| **Payment webhook** | `PaymentWebhookService` + `OrderPaymentEventListener` | `FOR UPDATE` | `FOR UPDATE` | `FOR UPDATE` | PSP auto-refund — after commit (`@TransactionalEventListener`) |
| **Expiry sweep** | `InventoryService` + `OrderReservationEventListener` | `FOR UPDATE SKIP LOCKED` | `FOR UPDATE` *(sorted `sku`)* | `FOR UPDATE` | None |

- **Checkout two-transaction split (`Tx 1 → PSP → Tx 2`):** `CheckoutService.placeOrder` is non-transactional—it commits **Tx 1** (reserve stock + create order) before calling the external PSP, then commits **Tx 2** (save payment session) or runs **Compensate PSP failure**, so PostgreSQL locks and connections are never held across network calls.
- **Multi-SKU expiry sweep lock order:** `FOR UPDATE SKIP LOCKED` partitions `reservations` across overlapping sweepers, while pre-locking distinct `stocks` rows in ascending `sku` order prevents AB-BA deadlocks when a batch spans multiple SKUs (since PostgreSQL holds row locks until transaction commit).
- **Single-table `BatchSale` transitions:** `BatchSaleService.openBatchSale` and `closeBatchSale` acquire `SELECT ... FOR UPDATE` on `batch_sales` (`findByIdForUpdate`) so concurrent transitions serialize under `READ COMMITTED` and a delayed `open` cannot reopen a `CLOSED` sale.
- **Webhook deduplication:** `payment_webhook_events` runs `INSERT ... ON CONFLICT (psp_event_id) DO NOTHING` at the start of the webhook transaction (serialized by its `UNIQUE` index, no `FOR UPDATE`).
- **Pure reads** (`getStock`, `getAvailability`, `getOrder`, `getReservation`) acquire **zero** row locks (PostgreSQL MVCC).
