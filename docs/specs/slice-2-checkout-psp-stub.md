# Slice 2 — Happy-Path Checkout & PSP Stub

- **Status:** Implemented
- **Branch:** `feat/slice-2-checkout-psp-stub`
- **Roadmap ref:** [ROADMAP.md](../ROADMAP.md) (Slice 2; Hotspots **H1** Sale Gate, **H4** Per-Order Quantity Cap, **2A** Checkout Tx Split & PSP Compensation)
- **Verified by:** [StockTest.java](../../src/test/java/com/sylmel/inventory/internal/StockTest.java), [ReservationTest.java](../../src/test/java/com/sylmel/inventory/internal/ReservationTest.java), [InventoryReservationIntegrationTest.java](../../src/test/java/com/sylmel/inventory/InventoryReservationIntegrationTest.java), [ReservationConstraintsIntegrationTest.java](../../src/test/java/com/sylmel/inventory/ReservationConstraintsIntegrationTest.java), [PaymentsServiceTest.java](../../src/test/java/com/sylmel/payments/internal/PaymentsServiceTest.java), [OrderTest.java](../../src/test/java/com/sylmel/ordering/internal/OrderTest.java), [OrderConstraintsIntegrationTest.java](../../src/test/java/com/sylmel/ordering/OrderConstraintsIntegrationTest.java), [CheckoutIntegrationTest.java](../../src/test/java/com/sylmel/ordering/CheckoutIntegrationTest.java), [ModularityTest.java](../../src/test/java/com/sylmel/ModularityTest.java)

---

## 1. Goal & Scope

- **Goal:** Deliver the end-to-end single-SKU checkout flow (`POST /api/v1/orders` and `GET /api/v1/orders/{id}`) across `catalog`, `inventory`, `payments`, and `ordering`, enforcing the sale-open gate (`H1`), the per-order quantity cap `1 <= quantity <= 6` (`H4`), and the `2A` transaction boundary split (commit stock reservation + `Order` in Tx 1, then call the stubbed `Payments` ACL outside Tx 1 with release + cancel compensation on PSP failure).
- **Deliberate Slice 2 Constraint (for Slice 3 `H3`):** `InventoryFacade.reserveStock(...)` MUST remain a **naive read-modify-write** (no PostgreSQL row lock `FOR UPDATE` and no atomic conditional `UPDATE`) so Slice 3 can demonstrate *naive → failing 50-thread oversell proof test → PostgreSQL fix*.
- **Out of Scope:**
  - Concurrency locking / oversell fix (`H3`, Slice 3)
  - `Idempotency-Key` header & `UNIQUE (idempotency_key)` enforcement (`H5`, Slice 4)
  - Payment webhooks & `pspEventId` deduplication (`H7`, `H9`, Slice 5)
  - Background expiry sweep, on-touch expiry commit guard, and late-payment auto-refund (`H6`, `H8`, Slice 6)

---

## 2. Contracts

### 2.1 REST API (`com.sylmel.ordering`)

#### Shopper — Place Order
- `POST /api/v1/orders`
- **Request:**
  ```json
  {
    "sku": "BF-2026-500G",
    "quantity": 2
  }
  ```
- **Response (`201 Created`, `Location: /api/v1/orders/{id}`):**
  ```json
  {
    "id": "660e8400-e29b-41d4-a716-446655440001",
    "sku": "BF-2026-500G",
    "quantity": 2,
    "unitPriceCents": 1850,
    "totalCents": 3700,
    "currency": "EUR",
    "status": "AWAITING_PAYMENT",
    "reservationId": "770e8400-e29b-41d4-a716-446655440002",
    "reservationExpiresAt": "2026-12-17T10:15:00Z",
    "paymentSessionId": "psp_sess_880e8400e29b41d4a716446655440003",
    "paymentRedirectUrl": "https://stub-psp.sylmel.local/pay/psp_sess_880e8400e29b41d4a716446655440003",
    "createdAt": "2026-12-17T10:00:00Z"
  }
  ```

#### Shopper — Get Order
- `GET /api/v1/orders/{id}` → `200 OK`
  ```json
  {
    "id": "660e8400-e29b-41d4-a716-446655440001",
    "sku": "BF-2026-500G",
    "quantity": 2,
    "unitPriceCents": 1850,
    "totalCents": 3700,
    "currency": "EUR",
    "status": "AWAITING_PAYMENT",
    "reservationId": "770e8400-e29b-41d4-a716-446655440002",
    "paymentSessionId": "psp_sess_880e8400e29b41d4a716446655440003",
    "createdAt": "2026-12-17T10:00:00Z",
    "updatedAt": "2026-12-17T10:00:00Z"
  }
  ```

### 2.2 Error Contract (RFC 7807 `ProblemDetail`)

| Scenario | HTTP Status | `code` |
| :--- | :--- | :--- |
| Invalid input (`sku` blank, `quantity` null or `< 1`) | `400 Bad Request` | `VALIDATION_ERROR` |
| Per-order quantity cap exceeded (`quantity > 6`, **H4**) | `400 Bad Request` | `QUANTITY_CAP_EXCEEDED` |
| Unknown `sku` (from `CatalogFacade`) | `404 Not Found` | `BATCH_SALE_NOT_FOUND` |
| Unknown order `id` on `GET /api/v1/orders/{id}` | `404 Not Found` | `ORDER_NOT_FOUND` |
| Batch sale is `SCHEDULED` or `CLOSED` (**H1**) | `409 Conflict` | `SALE_NOT_OPEN` |
| Requested `quantity > availableQuantity` | `409 Conflict` | `INSUFFICIENT_STOCK` |
| Illegal `Order` or `Reservation` state transition | `409 Conflict` | `INVALID_STATE_TRANSITION` |
| Stub PSP fails during payment session initiation (**2A**) | `502 Bad Gateway` | `PAYMENT_GATEWAY_ERROR` |

### 2.3 Module Boundaries & Public Facades

- **`com.sylmel.inventory`** (extended from Slice 1)
  - Public API additions:
    - `InventoryFacade`:
      - `ReservationView reserveStock(String sku, int quantity)`
      - `ReservationView releaseReservation(UUID reservationId)`
      - `ReservationView getReservation(UUID reservationId)`
    - `ReservationStatus` enum (`ACTIVE`, `COMMITTED`, `RELEASED`, `EXPIRED`)
    - `ReservationView` record (`id`, `sku`, `quantity`, `status`, `createdAt`, `expiresAt`, `updatedAt`)
  - Internals (`com.sylmel.inventory.internal`): `Reservation` JPA entity, `ReservationRepository`, `Stock.reserve(int, Instant)` & `Stock.release(int, Instant)`, updated `InventoryService`.
- **`com.sylmel.payments`** (new)
  - Public API:
    - `PaymentsFacade`:
      - `PaymentSession initiatePaymentSession(UUID orderId, int amountCents, String currency)`
    - `PaymentSession` record (`sessionId`, `redirectUrl`)
    - `PaymentGatewayException` (unchecked exception for PSP initiation failures, caught by `ordering` to trigger `2A` compensation)
  - Internals (`com.sylmel.payments.internal`): `PaymentGateway` interface, `StubPaymentGateway` controllable stub (default succeeds; configurable to fail next/all calls for `2A` tests), `PaymentsService`.
- **`com.sylmel.ordering`** (new)
  - Public API: `OrderStatus` enum (`AWAITING_PAYMENT`, `CONFIRMED`, `CANCELLED`).
  - Internals (`com.sylmel.ordering.internal`): `Order` JPA entity, `OrderRepository`, `OrderPlacementTx` (holds Tx 1, Tx 2 attach-session, and compensation Tx so Spring AOP proxies transaction boundaries cleanly), `CheckoutService` (non-transactional orchestrator implementing `2A`), `OrderController`, request/response DTO records.
- **Dependency direction:** `ordering → catalog`, `ordering → inventory`, `ordering → payments` (public APIs only); `catalog → inventory` (existing). Strictly acyclic and verified by `ModularityTest`.

### 2.4 Persistence & Flyway Migration (`V2__create_reservations_and_orders.sql`)

- **`reservations` table** (owned by `inventory`):
  - `id UUID PRIMARY KEY`
  - `sku VARCHAR(64) NOT NULL` — intra-module FK `CONSTRAINT fk_reservations_sku REFERENCES stocks(sku)`
  - `quantity INTEGER NOT NULL CHECK (quantity > 0)`
  - `status VARCHAR(16) NOT NULL CHECK (status IN ('ACTIVE', 'COMMITTED', 'RELEASED', 'EXPIRED'))`
  - `created_at TIMESTAMPTZ NOT NULL`
  - `expires_at TIMESTAMPTZ NOT NULL`
  - `updated_at TIMESTAMPTZ NOT NULL`
  - `CONSTRAINT chk_reservations_expires_after_created CHECK (expires_at > created_at)`
- **`orders` table** (owned by `ordering` — no cross-module FK to `reservations` or `batch_sales`):
  - `id UUID PRIMARY KEY`
  - `sku VARCHAR(64) NOT NULL`
  - `quantity INTEGER NOT NULL CHECK (quantity >= 1 AND quantity <= 6)`
  - `unit_price_cents INTEGER NOT NULL CHECK (unit_price_cents > 0)`
  - `total_cents INTEGER NOT NULL CHECK (total_cents = unit_price_cents * quantity)`
  - `currency CHAR(3) NOT NULL DEFAULT 'EUR' CHECK (currency = 'EUR')`
  - `status VARCHAR(20) NOT NULL CHECK (status IN ('AWAITING_PAYMENT', 'CONFIRMED', 'CANCELLED'))`
  - `reservation_id UUID NOT NULL` (`CONSTRAINT uq_orders_reservation_id UNIQUE (reservation_id)`)
  - `payment_session_id VARCHAR(128)` *(nullable until PSP session is initiated outside Tx 1)*
  - `created_at TIMESTAMPTZ NOT NULL`
  - `updated_at TIMESTAMPTZ NOT NULL`

---

## 3. Invariants & Edge Cases

- **Sale gate (`H1`):** Checkout is permitted **only** when `BatchSale.status == OPEN`. `SCHEDULED` or `CLOSED` fails immediately with `409 SALE_NOT_OPEN` without mutating stock.
- **Per-order quantity cap (`H4`):** `1 <= quantity <= 6` enforced in both Java (`Order.place(...)` / checkout validation returning `400 QUANTITY_CAP_EXCEEDED` for `> 6`) and PostgreSQL `CHECK (quantity >= 1 AND quantity <= 6)`.
- **4-bucket `Stock` conservation:** `reserve(q)` transitions `available - q, reserved + q` (rejects with `409 INSUFFICIENT_STOCK` if `available < q`); `release(q)` transitions `reserved - q, available + q`. `Stock.assertInvariants()` and PostgreSQL `CHECK` constraints enforce conservation on every write.
- **Monotonic `Reservation` & `Order` lifecycles:**
  - `Reservation`: `ACTIVE → RELEASED` (plus `COMMITTED` / `EXPIRED` in Slices 5–6). Terminal states reject further transitions (`409 INVALID_STATE_TRANSITION`).
  - `Order`: `AWAITING_PAYMENT → CANCELLED` (plus `CONFIRMED` in Slice 5). Terminal states reject further transitions (`409 INVALID_STATE_TRANSITION`).
- **15-minute reservation TTL:** `expiresAt = now.plus(Duration.ofMinutes(15))` using the injected `Clock` bean.
- **Transaction split & compensation (`2A`):**
  - `CheckoutService.placeOrder(...)` is **not** `@Transactional`.
  - Tx 1 (`OrderPlacementTx.reserveAndCreateOrder`) commits stock reservation + `Order (AWAITING_PAYMENT)` before `PaymentsFacade.initiatePaymentSession(...)` is invoked.
  - On PSP success, Tx 2 (`OrderPlacementTx.attachPaymentSession`) saves `paymentSessionId` on `Order`.
  - On PSP failure (`PaymentGatewayException`), a separate compensation transaction (`OrderPlacementTx.compensateFailedPaymentInitiation`) releases the `Reservation` (`ACTIVE → RELEASED`, restoring `availableQuantity`) and cancels the `Order` (`AWAITING_PAYMENT → CANCELLED`), then throws `DomainException("PAYMENT_GATEWAY_ERROR", HttpStatus.BAD_GATEWAY, ...)`.

---

## 4. Acceptance & Proof Scenarios

1. **Happy-Path Checkout**
   - *Given* `BF-2026-500G` is `OPEN` with `unitPriceCents = 1850` and `availableQuantity = 250`,
   - *When* a shopper sends `POST /api/v1/orders` with `{ "sku": "BF-2026-500G", "quantity": 2 }`,
   - *Then* the API returns `201 Created` with `status = AWAITING_PAYMENT`, `totalCents = 3700`, `currency = EUR`, `reservationExpiresAt = now + 15m`, and non-null `paymentSessionId` + `paymentRedirectUrl`; `GET /api/v1/orders/{id}` returns the persisted order with `paymentSessionId`; and PostgreSQL `stocks` shows `available = 248, reserved = 2, sold = 0`.
2. **Sale Not Open Rejected (`H1`)**
   - *Given* `BF-2026-500G` is `SCHEDULED` or `CLOSED`,
   - *When* a shopper sends `POST /api/v1/orders`,
   - *Then* the API returns `409 Conflict` with `code = SALE_NOT_OPEN`, and no `Reservation` or `Order` is created.
3. **Per-Order Quantity Cap Enforced (`H4`)**
   - *Given* `BF-2026-500G` is `OPEN` with sufficient stock,
   - *When* a shopper requests `quantity = 7`,
   - *Then* the API returns `400 Bad Request` with `code = QUANTITY_CAP_EXCEEDED` and stock is unchanged; requesting `quantity = 0` or negative returns `400 Bad Request` with `code = VALIDATION_ERROR`.
4. **Insufficient Stock Rejected**
   - *Given* `BF-2026-500G` is `OPEN` with `availableQuantity = 3`,
   - *When* a shopper requests `quantity = 4`,
   - *Then* the API returns `409 Conflict` with `code = INSUFFICIENT_STOCK` and stock remains `available = 3, reserved = 0`.
5. **PSP Initiation Failure Triggers `2A` Compensation Outside Tx 1**
   - *Given* `BF-2026-500G` is `OPEN` with `availableQuantity = 10` and the stubbed `PaymentGateway` is configured to fail initiation,
   - *When* a shopper sends `POST /api/v1/orders` with `quantity = 2`,
   - *Then* the API returns `502 Bad Gateway` with `code = PAYMENT_GATEWAY_ERROR`, the persisted `Order` is `CANCELLED`, the persisted `Reservation` is `RELEASED`, and `stocks` is restored to `available = 10, reserved = 0` (proving Tx 1 committed before the PSP call and compensation ran afterwards).
6. **PostgreSQL `V2` Constraint Proof**
   - *Given* a live PostgreSQL 16 Testcontainer migrated with Flyway `V1` + `V2`,
   - *When* raw SQL attempts to insert a reservation with an unknown `sku` (FK violation), `quantity <= 0`, `expires_at <= created_at`, or an order with `quantity = 7`, `total_cents != unit_price_cents * quantity`, or duplicate `reservation_id`,
   - *Then* PostgreSQL rejects every violation with `DataIntegrityViolationException`.
7. **Spring Modulith Verification**
   - *Given* `ordering` depends only on `CatalogFacade`, `InventoryFacade`, and `PaymentsFacade` (and `catalog` on `InventoryFacade`),
   - *When* `ModularityTest` executes `ApplicationModules.of(SylmelApplication.class).verify()`,
   - *Then* verification passes with zero violations.

---

## 5. Ownership Split (80/20)

- **AI scaffolds (80%):** Public DTO `record`s & enums (`ReservationStatus`, `ReservationView`, `PaymentSession`, `OrderStatus`), `PaymentsFacade` / `PaymentGateway` / `StubPaymentGateway` / `PaymentsService`, Spring Data JPA repository interfaces, REST `OrderController` & request/response DTOs, and unit + Testcontainers integration test suites.
- **Human writes by hand (20%):**
  1. Flyway migration `src/main/resources/db/migration/V2__create_reservations_and_orders.sql` (DDL + intra-module FK + `CHECK`/`UNIQUE` constraints).
  2. `Stock.reserve(...)` / `Stock.release(...)` 4-bucket mutations and `Reservation` entity state transitions (`ACTIVE → RELEASED`).
  3. `Order` entity invariants (`1 <= quantity <= 6`, `totalCents = unitPriceCents * quantity`, `AWAITING_PAYMENT → CANCELLED`).
  4. `OrderPlacementTx` & `CheckoutService` (`2A` transaction boundary split: Tx 1 commit → external PSP call → Tx 2 attach session or compensation Tx).
