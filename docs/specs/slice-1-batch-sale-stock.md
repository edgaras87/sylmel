# Slice 1 — Batch Sale & Stock Setup

- **Status:** Implemented
- **Branch:** `feat/slice-1-batch-sale-stock`
- **Roadmap ref:** [ROADMAP.md](../ROADMAP.md) (Slice 1; Hotspot **H1** — Sale Gate & Stock Setup)
- **Verified by:** [BatchSaleTest.java](../../src/test/java/com/sylmel/catalog/internal/BatchSaleTest.java), [StockTest.java](../../src/test/java/com/sylmel/inventory/internal/StockTest.java), [BatchSaleIntegrationTest.java](../../src/test/java/com/sylmel/catalog/BatchSaleIntegrationTest.java), [StockConstraintsIntegrationTest.java](../../src/test/java/com/sylmel/inventory/StockConstraintsIntegrationTest.java), [ModularityTest.java](../../src/test/java/com/sylmel/ModularityTest.java)

---

## 1. Goal & Scope

- **Goal:** Enable an operator to create, open, and close a `BatchSale` (`SCHEDULED → OPEN → CLOSED`) with 4-bucket `Stock` accounting (`total`, `available`, `reserved`, `sold`) enforced in both Java and PostgreSQL, and expose the shopper `BatchSaleAvailability` read model.
- **Out of Scope:** Checkout / `POST /api/v1/orders`, `Reservation` entity/table, stock reservation/commit/release mutations, concurrency locking (`H3`), checkout idempotency (`H5`), stubbed PSP, and post-creation stock count adjustments (`H2`, `v3`).

---

## 2. Contracts

### 2.1 REST API (`com.sylmel.catalog`)

#### Operator — Create Batch Sale & Initialize Stock
- `POST /api/v1/batch-sales`
- **Request:**
  ```json
  {
    "sku": "BF-2026-500G",
    "name": "2026 Black Forest Fir Honeydew (500g)",
    "unitPriceCents": 1850,
    "initialQuantity": 250
  }
  ```
- **Response (`201 Created`, `Location: /api/v1/batch-sales/{id}`):**
  ```json
  {
    "id": "550e8400-e29b-41d4-a716-446655440000",
    "sku": "BF-2026-500G",
    "name": "2026 Black Forest Fir Honeydew (500g)",
    "unitPriceCents": 1850,
    "currency": "EUR",
    "status": "SCHEDULED",
    "totalQuantity": 250,
    "availableQuantity": 250,
    "createdAt": "2026-12-17T10:00:00Z",
    "openedAt": null,
    "closedAt": null
  }
  ```

#### Operator — Open / Close Batch Sale
- `POST /api/v1/batch-sales/{id}/open` → `200 OK` (`BatchSaleResponse`, `status: "OPEN"`, `openedAt` set)
- `POST /api/v1/batch-sales/{id}/close` → `200 OK` (`BatchSaleResponse`, `status: "CLOSED"`, `closedAt` set)

#### Shopper — Read Availability
- `GET /api/v1/batch-sales/{sku}/availability` → `200 OK`
  ```json
  {
    "batchSaleId": "550e8400-e29b-41d4-a716-446655440000",
    "sku": "BF-2026-500G",
    "name": "2026 Black Forest Fir Honeydew (500g)",
    "status": "OPEN",
    "unitPriceCents": 1850,
    "currency": "EUR",
    "availableQuantity": 250
  }
  ```

### 2.2 Error Contract (RFC 7807 `ProblemDetail`)

| Scenario | HTTP Status | `code` |
| :--- | :--- | :--- |
| Invalid input (`sku`/`name` blank, `unitPriceCents <= 0`, `initialQuantity <= 0`) | `400 Bad Request` | `VALIDATION_ERROR` |
| Unknown batch sale `id` or `sku` | `404 Not Found` | `BATCH_SALE_NOT_FOUND` |
| Duplicate `sku` on `POST /api/v1/batch-sales` | `409 Conflict` | `BATCH_SALE_ALREADY_EXISTS` |
| Illegal state transition (e.g., `SCHEDULED → CLOSED`, `OPEN → OPEN`, `CLOSED → OPEN`) | `409 Conflict` | `INVALID_STATE_TRANSITION` |

### 2.3 Module Boundaries & Public Facades

- **`com.sylmel.inventory`**
  - Public API: `InventoryFacade` (`StockView initializeStock(String sku, int initialQuantity)`, `StockView getStock(String sku)`), `StockView` record (`sku`, `totalQuantity`, `availableQuantity`, `reservedQuantity`, `soldQuantity`).
  - Internals (`com.sylmel.inventory.internal`): `Stock` JPA entity, `StockRepository`, `InventoryService`.
- **`com.sylmel.catalog`**
  - Public API: `CatalogFacade` (`BatchSaleView getBySku(String sku)` — ready for `ordering` in Slice 2), `BatchSaleView` record, `BatchSaleStatus` enum (`SCHEDULED`, `OPEN`, `CLOSED`).
  - Internals (`com.sylmel.catalog.internal`): `BatchSale` JPA entity, `BatchSaleRepository`, `BatchSaleService`, `BatchSaleController`, request/response DTO records.
- **Dependency direction:** `catalog → inventory` (public API only). Acyclic with `ordering → catalog` and `ordering → inventory` in Slice 2+.

### 2.4 Persistence & Flyway Migration (`V1__create_batch_sale_and_stock.sql`)

- **`batch_sales` table:**
  - `id UUID PRIMARY KEY`
  - `sku VARCHAR(64) NOT NULL UNIQUE`
  - `name VARCHAR(255) NOT NULL`
  - `unit_price_cents INTEGER NOT NULL CHECK (unit_price_cents > 0)`
  - `currency CHAR(3) NOT NULL DEFAULT 'EUR' CHECK (currency = 'EUR')`
  - `status VARCHAR(16) NOT NULL CHECK (status IN ('SCHEDULED', 'OPEN', 'CLOSED'))`
  - `created_at TIMESTAMPTZ NOT NULL`
  - `opened_at TIMESTAMPTZ`
  - `closed_at TIMESTAMPTZ`
- **`stocks` table (4-bucket accounting):**
  - `sku VARCHAR(64) PRIMARY KEY`
  - `total_quantity INTEGER NOT NULL CHECK (total_quantity > 0)`
  - `available_quantity INTEGER NOT NULL CHECK (available_quantity >= 0)`
  - `reserved_quantity INTEGER NOT NULL CHECK (reserved_quantity >= 0)`
  - `sold_quantity INTEGER NOT NULL CHECK (sold_quantity >= 0)`
  - `CHECK (available_quantity + reserved_quantity + sold_quantity = total_quantity)`
  - `created_at TIMESTAMPTZ NOT NULL`
  - `updated_at TIMESTAMPTZ NOT NULL`

---

## 3. Invariants & Edge Cases

- **Monotonic `BatchSale` lifecycle:** Only `SCHEDULED → OPEN` and `OPEN → CLOSED` are valid. Skipping (`SCHEDULED → CLOSED`), re-opening (`CLOSED → OPEN`), or repeating (`OPEN → OPEN`, `CLOSED → CLOSED`) is rejected with `409 Conflict` (`INVALID_STATE_TRANSITION`).
- **4-bucket `Stock` conservation (defense in depth):** `available + reserved + sold == total`, `total > 0`, and all buckets `>= 0`. Enforced in both `Stock` domain logic and PostgreSQL `CHECK` constraints.
- **Atomic create:** Creating a `BatchSale` and initializing its `Stock` run in a single `@Transactional` boundary so neither can exist without the other.
- **Injectable `Clock`:** All timestamps (`createdAt`, `openedAt`, `closedAt`, `updatedAt`) come from the injected `java.time.Clock` bean—never `Instant.now()`.
- **Single-SKU uniqueness (`v1`):** One `BatchSale` and one `Stock` row per `sku` (`UNIQUE (sku)` / `PRIMARY KEY (sku)`).

---

## 4. Acceptance & Proof Scenarios

1. **Create Batch Sale & Initialize Stock**
   - *Given* no batch sale exists for `BF-2026-500G`,
   - *When* the operator sends `POST /api/v1/batch-sales` with `unitPriceCents = 1850` and `initialQuantity = 250`,
   - *Then* the API returns `201 Created` with `status = SCHEDULED`, `currency = EUR`, `totalQuantity = 250`, `availableQuantity = 250`, and PostgreSQL contains matching `batch_sales` and `stocks` rows (`250 / 250 / 0 / 0`).
2. **Open & Close Lifecycle**
   - *Given* a `SCHEDULED` batch sale with ID `{id}`,
   - *When* the operator calls `POST /api/v1/batch-sales/{id}/open` and then `POST /api/v1/batch-sales/{id}/close`,
   - *Then* the first call returns `200 OK` with `status = OPEN` and non-null `openedAt`, and the second returns `200 OK` with `status = CLOSED` and non-null `closedAt`.
3. **Shopper Availability Read Model**
   - *Given* `BF-2026-500G` exists in `SCHEDULED`, `OPEN`, or `CLOSED` state,
   - *When* a shopper calls `GET /api/v1/batch-sales/BF-2026-500G/availability`,
   - *Then* the API returns `200 OK` with the current `status`, `unitPriceCents`, `currency`, and `availableQuantity`.
4. **Invalid State Transitions Rejected**
   - *Given* a batch sale in `SCHEDULED`, `OPEN`, or `CLOSED`,
   - *When* an illegal transition (`SCHEDULED → CLOSED`, `OPEN → OPEN`, `CLOSED → OPEN`, `CLOSED → CLOSED`) is requested,
   - *Then* the API returns `409 Conflict` (`application/problem+json`) with `code = INVALID_STATE_TRANSITION` and state remains unchanged.
5. **Duplicate SKU & Not Found Handling**
   - *Given* `BF-2026-500G` already exists,
   - *When* creating another batch sale with `sku = BF-2026-500G`,
   - *Then* the API returns `409 Conflict` with `code = BATCH_SALE_ALREADY_EXISTS`; querying or mutating a non-existent `id`/`sku` returns `404 Not Found` with `code = BATCH_SALE_NOT_FOUND`.
6. **Input Validation**
   - *Given* a create request with blank `sku`, `unitPriceCents <= 0`, or `initialQuantity <= 0`,
   - *When* submitted to `POST /api/v1/batch-sales`,
   - *Then* the API returns `400 Bad Request` with `code = VALIDATION_ERROR` and field errors.
7. **PostgreSQL 4-Bucket `CHECK` Constraint Proof**
   - *Given* a live PostgreSQL 16 Testcontainer migrated with Flyway `V1`,
   - *When* raw SQL attempts to insert/update a `stocks` row with negative `available_quantity`, `total_quantity = 0`, or unbalanced buckets (`available + reserved + sold != total`),
   - *Then* PostgreSQL rejects every violation with a constraint error (`DataIntegrityViolationException`).
8. **Spring Modulith Verification**
   - *Given* `catalog` calls `InventoryFacade` (public API only),
   - *When* `ModularityTest` executes `ApplicationModules.of(SylmelApplication.class).verify()`,
   - *Then* verification passes with zero violations.

---

## 5. Ownership Split (80/20)

- **AI scaffolds (80%):** Public DTO `record`s (`BatchSaleView`, `StockView`), `BatchSaleStatus`, `CatalogFacade` & `InventoryFacade` interfaces, Spring Data JPA repository interfaces, REST controller & request/response DTOs, and unit + Testcontainers integration test suites.
- **Human writes by hand (20%):**
  1. Flyway migration `src/main/resources/db/migration/V1__create_batch_sale_and_stock.sql` (DDL + `CHECK`/`UNIQUE` constraints).
  2. `BatchSale` entity state transitions (`open(Instant)`, `close(Instant)`) and domain invariants.
  3. `Stock` entity 4-bucket initialization and invariant guards.
  4. `@Transactional` service boundary for atomic `BatchSale` + `Stock` creation.
