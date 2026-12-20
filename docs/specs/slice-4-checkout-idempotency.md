# Slice 4 — Checkout Idempotency

- **Status:** Implemented
- **Branch:** `feat/slice-4-checkout-idempotency`
- **Roadmap ref:** [ROADMAP.md](../ROADMAP.md) (Slice 4; Hotspot **H5** Checkout Idempotency, **Lens 4A**)
- **Verified by:** [CheckoutIdempotencyIntegrationTest.java](../../src/test/java/com/sylmel/ordering/CheckoutIdempotencyIntegrationTest.java), [OrderConstraintsIntegrationTest.java](../../src/test/java/com/sylmel/ordering/OrderConstraintsIntegrationTest.java), [OrderTest.java](../../src/test/java/com/sylmel/ordering/internal/OrderTest.java), [CheckoutIntegrationTest.java](../../src/test/java/com/sylmel/ordering/CheckoutIntegrationTest.java), [CheckoutConcurrencyIntegrationTest.java](../../src/test/java/com/sylmel/ordering/CheckoutConcurrencyIntegrationTest.java), [ModularityTest.java](../../src/test/java/com/sylmel/ModularityTest.java)

---

## 1. Goal & Scope

- **Goal:** Make `POST /api/v1/orders` safely retryable and resilient to simultaneous double-clicks via a required `Idempotency-Key` header backed by a PostgreSQL `UNIQUE (idempotency_key)` constraint, payload comparison (`sku`, `quantity`), and unique-violation catch-and-read recovery.
- **Failure-Mode Progression (`AGENTS.md`):**
  1. Commit this spec on `feat/slice-4-checkout-idempotency`.
  2. Add Flyway `V3` migration (`idempotency_key` + `UNIQUE` + `payment_redirect_url` on `orders`) + sync [DATA_MODEL.md](../DATA_MODEL.md) + DB constraint tests.
  3. Commit **failing** proof tests covering missing/blank header (`400`), sequential retry (`200 OK`, no double reservation), payload mismatch (`409 IDEMPOTENCY_CONFLICT`), `CANCELLED` order replay, and simultaneous double-click race.
  4. Implement the idempotency check, unique-violation catch-and-read, and replay response assembly (user's 20% ownership) turning all proof tests green, and update existing Slice 2/3 checkout tests to pass `Idempotency-Key`.
- **Out of Scope:**
  - Payment webhook delivery & `pspEventId` deduplication (Slice 5, **H7**)
  - Reservation expiry sweep & late-payment auto-refund (Slice 6, **H6, H8**)
  - Idempotency-key TTL / background cleanup jobs
  - Moving `payment_session_id` / `payment_redirect_url` into a dedicated `payments.payment_sessions` table (deferred beyond `v1`)

---

## 2. Contracts & Design

### 2.1 REST API Contract (`POST /api/v1/orders`)
- **Required Header:** `Idempotency-Key` (non-blank string, trimmed, max length `128`).
  - Missing, empty, blank, or `> 128` chars → `400 Bad Request` (`ProblemDetail` with `code = INVALID_IDEMPOTENCY_KEY`).
- **Responses:**
  - **Initial creation (new key):** `201 Created` with `Location: /api/v1/orders/{id}` and `PlaceOrderResponse`.
  - **Idempotent replay (same key + same `sku` and `quantity`):** `200 OK` with the existing order's `PlaceOrderResponse` (same `id`, `reservationId`, `reservationExpiresAt`, `paymentSessionId`, `paymentRedirectUrl`, `status`, `createdAt`) — **zero** new stock reservation, **zero** new PSP call.
  - **Payload conflict (same key + different `sku` or `quantity`):** `409 Conflict` (`ProblemDetail` with `code = IDEMPOTENCY_CONFLICT`).
- **Response Assembly on Replay:**
  - `paymentRedirectUrl` is persisted on `orders` (nullable `VARCHAR(512)`) when Tx 2 attaches the payment session, avoiding any coupling from `ordering` to `payments` URL formatting.
  - `reservationExpiresAt` is read via `InventoryFacade.getReservation(order.getReservationId())`, keeping `inventory` as the single source of truth for reservation expiry.

### 2.2 Persistence Schema (`V3__add_order_idempotency_key.sql`)
- Alter `orders`:
  - Add `idempotency_key VARCHAR(128) NOT NULL`
  - Add `CHECK (btrim(idempotency_key) <> '')` (`chk_orders_idempotency_key_non_blank`)
  - Add `UNIQUE (idempotency_key)` (`uq_orders_idempotency_key`)
  - Add `payment_redirect_url VARCHAR(512)` (nullable; populated in Tx 2 alongside `payment_session_id`)
- *(Note: `orders` is empty in fresh Testcontainers DBs; no backfill needed in `V3`.)*

### 2.3 Idempotency Flow & Concurrency Handling (`CheckoutService` + `OrderPlacementTx`)
1. **Validate header** (`idempotencyKey` non-null, non-blank, trimmed length `<= 128`) before touching DB or stock.
2. **Fast-path lookup (outside / before reserving stock):** Check `orderRepository.findByIdempotencyKey(key)`:
   - If found: compare `(order.getSku(), order.getQuantity())` against `(sku.trim(), quantity)`:
     - Mismatch → throw `DomainException("IDEMPOTENCY_CONFLICT", HttpStatus.CONFLICT, ...)`.
     - Match → build `PlaceOrderResponse` (reading `reservationExpiresAt` via `InventoryFacade.getReservation(order.getReservationId())`) and return `replayed = true` (`200 OK`).
3. **Create path (Tx 1):** Call `orderPlacementTx.reserveAndCreateOrder(sku, quantity, idempotencyKey)`:
   - Reserves stock (under `SELECT ... FOR UPDATE` from Slice 3) and inserts `Order` with `idempotencyKey`.
   - **Simultaneous double-click race:** If two threads both pass step 2 before either commits, PostgreSQL enforces `uq_orders_idempotency_key` on the second thread's insert, throwing `DataIntegrityViolationException` and **rolling back the second thread's Tx 1** (automatically undoing its stock decrement and reservation insert).
   - `CheckoutService` catches `DataIntegrityViolationException`, re-reads `orderRepository.findByIdempotencyKey(key)` (in a clean read), runs the same payload comparison (`409 IDEMPOTENCY_CONFLICT` on mismatch), and returns `replayed = true` (`200 OK`) on match.
4. **External PSP call (outside Tx 1, Lens 2A):** Only runs on the winning initial creation (`replayed = false`). Tx 2 (`attachPaymentSession`) saves both `paymentSessionId` and `paymentRedirectUrl` on the `Order`.

---

## 3. Invariants & Edge Cases

1. **Database-enforced uniqueness:** PostgreSQL `UNIQUE (idempotency_key)` is the ultimate authority—even if two concurrent requests bypass the fast-path `findByIdempotencyKey` check simultaneously, at most **one** `Order` and **one** `Reservation` can commit for a given key.
2. **Zero stock leak on race rollback:** When a racing duplicate hits `uq_orders_idempotency_key` inside Tx 1, PostgreSQL rolls back the entire transaction—including `stocks` decrement and `reservations` insert—preserving 4-bucket conservation (`available + reserved + sold == total`).
3. **Payload comparison scope:** Compare normalized `sku` (`sku.trim()`) and `quantity`. Reusing a key with a different `sku` or `quantity` always returns `409 IDEMPOTENCY_CONFLICT` without modifying the existing order or stock.
4. **`CANCELLED` order replay (immutable idempotency key):** If the initial request failed PSP initiation and compensated (`Order` is `CANCELLED`, reservation `RELEASED`), retrying with the **same** `Idempotency-Key` and same payload returns `200 OK` with that existing `CANCELLED` order (`paymentSessionId = null`, `paymentRedirectUrl = null`) without re-reserving stock. To place a fresh attempt, the client must generate a new `Idempotency-Key`.
5. **Concurrent replay during Tx 1 → Tx 2 window:** In a simultaneous double-click race, the losing thread may read the committed `Order` right after Tx 1 commits and milliseconds before Tx 2 attaches `paymentSessionId` / `paymentRedirectUrl`. In that window, `paymentSessionId` and `paymentRedirectUrl` may still be `null` on the losing thread's immediate `200 OK` response, while `id`, `reservationId`, `sku`, `quantity`, and `totalCents` match 100%; any subsequent retry after Tx 2 commits returns the populated session and redirect URL.
6. **Validation precedence:** Missing/blank `Idempotency-Key` fails fast with `400 INVALID_IDEMPOTENCY_KEY`. For an existing key, payload mismatch returns `409 IDEMPOTENCY_CONFLICT` even if the sale has since closed or stock is now `0`.

---

## 4. Acceptance Scenarios (Given / When / Then)

### Scenario 1 — Missing or Blank `Idempotency-Key` Rejected
- **Given** an `OPEN` batch sale for `BF-2026-500G` with available stock.
- **When** `POST /api/v1/orders` is called without `Idempotency-Key`, or with `Idempotency-Key: "   "`.
- **Then** the API returns `400 Bad Request` (`code = INVALID_IDEMPOTENCY_KEY`), zero orders are created, and `Stock.availableQuantity` is unchanged.

### Scenario 2 — Sequential Retry With Same Key & Same Payload
- **Given** an `OPEN` batch sale for `BF-2026-500G` with `available = 10`.
- **When** `POST /api/v1/orders` is called twice sequentially with `Idempotency-Key: "key-1"` and `{ "sku": "BF-2026-500G", "quantity": 2 }`.
- **Then** the 1st call returns `201 Created`, the 2nd call returns `200 OK` with the **exact same** `id`, `reservationId`, `reservationExpiresAt`, `paymentSessionId`, `paymentRedirectUrl`, and `createdAt`; `Stock` is `(available = 8, reserved = 2)`, only **1** `Order` and **1** `Reservation` exist, and PSP `initiatePaymentSession` was invoked only **once**.

### Scenario 3 — Same Key With Different Payload Returns `409 Conflict`
- **Given** `POST /api/v1/orders` already succeeded with `Idempotency-Key: "key-2"` and `{ "sku": "BF-2026-500G", "quantity": 2 }`.
- **When** `POST /api/v1/orders` is called again with `Idempotency-Key: "key-2"` and `{ "sku": "BF-2026-500G", "quantity": 3 }` (or a different `sku`).
- **Then** the API returns `409 Conflict` (`code = IDEMPOTENCY_CONFLICT`), the original order is unchanged, and `Stock` remains `(available = 8, reserved = 2)`.

### Scenario 4 — Replay After PSP-Failure Compensation (`CANCELLED` Order)
- **Given** `StubPaymentGateway` is configured to fail the next initiation, and `POST /api/v1/orders` with `Idempotency-Key: "key-3"` returns `502 Bad Gateway` (leaving the order `CANCELLED` and stock released).
- **When** the client retries `POST /api/v1/orders` with the same `Idempotency-Key: "key-3"` and same payload.
- **Then** the API returns `200 OK` with the existing `CANCELLED` order (`paymentSessionId = null`, `paymentRedirectUrl = null`), zero new reservations are created, and `Stock.availableQuantity` remains full.

### Scenario 5 — Simultaneous Double-Click Race (Concurrent Same Key)
- **Given** an `OPEN` batch sale for `BF-2026-500G` with `available = 10`.
- **When** 10 concurrent HTTP threads simultaneously fire `POST /api/v1/orders` with the **same** `Idempotency-Key: "key-race"` and `{ "sku": "BF-2026-500G", "quantity": 2 }` via a `CountDownLatch`.
- **Then** exactly **1** thread receives `201 Created`, **9** threads receive `200 OK`, all 10 responses carry the **exact same** `orderId` and `reservationId`, zero `500` errors occur, `Stock` is `(available = 8, reserved = 2)`, and only **1** `Order` and **1** `Reservation` exist in PostgreSQL.

### Scenario 6 — Database Constraint Defense-in-Depth (`V3`)
- **Given** an existing `orders` row with `idempotency_key = 'db-key-1'`.
- **When** raw JDBC attempts to insert another `orders` row with `idempotency_key = 'db-key-1'` or a blank `idempotency_key = '   '`.
- **Then** PostgreSQL rejects both with `DataIntegrityViolationException` (`uq_orders_idempotency_key` and `chk_orders_idempotency_key_non_blank`).

---

## 5. Engineering Ownership Split (80/20)

- **AI (80%):**
  - Draft this spec (`docs/specs/slice-4-checkout-idempotency.md`) and update [docs/DATA_MODEL.md](../DATA_MODEL.md).
  - Write DB constraint tests (`V3`) and the failing Testcontainers PostgreSQL proof tests for Scenarios 1–6 (including updating Slice 2/3 tests to supply `Idempotency-Key`).
  - Handle DTO/controller plumbing (`OrderController` header extraction & `201`/`200` status switch, `CheckoutResult` wrapper record).
- **User (20%):**
  - Write/review Flyway `V3__add_order_idempotency_key.sql` (`NOT NULL`, `CHECK`, `UNIQUE`).
  - Update [Order.java](../../src/main/java/com/sylmel/ordering/internal/Order.java) (`idempotencyKey`, `paymentRedirectUrl`, payload-match helper `matchesRequest(sku, quantity)`).
  - Implement the core idempotency flow & `DataIntegrityViolationException` catch-and-read recovery in [CheckoutService.java](../../src/main/java/com/sylmel/ordering/internal/CheckoutService.java) and [OrderPlacementTx.java](../../src/main/java/com/sylmel/ordering/internal/OrderPlacementTx.java).
