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

    STOCKS ||--o{ RESERVATIONS : "FK (inventory)"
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
