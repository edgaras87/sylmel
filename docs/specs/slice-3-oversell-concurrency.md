# Slice 3 — Oversell Concurrency Proof & Fix

- **Status:** Implemented
- **Branch:** `feat/slice-3-oversell-concurrency-fix`
- **Roadmap ref:** [ROADMAP.md](../ROADMAP.md) (Slice 3; Hotspot **H3** Oversell Lock, **Lens 2B**, [ADR 0001](../decisions/0001-stock-concurrency-locking.md))
- **Verified by:** [InventoryConcurrencyIntegrationTest.java](../../src/test/java/com/sylmel/inventory/InventoryConcurrencyIntegrationTest.java), [CheckoutConcurrencyIntegrationTest.java](../../src/test/java/com/sylmel/ordering/CheckoutConcurrencyIntegrationTest.java), [InventoryReservationIntegrationTest.java](../../src/test/java/com/sylmel/inventory/InventoryReservationIntegrationTest.java), [ModularityTest.java](../../src/test/java/com/sylmel/ModularityTest.java)

---

## 1. Goal & Scope

- **Goal:** Prove that the naive read-modify-write in `InventoryService.reserveStock(...)` oversells / loses updates under high concurrency against real PostgreSQL, then fix it in PostgreSQL using **`SELECT ... FOR UPDATE`** (`LockModeType.PESSIMISTIC_WRITE`) and document the 4-option trade-off in `docs/decisions/0001-stock-concurrency-locking.md`.
- **Failure-Mode Progression (`AGENTS.md`):**
  1. Commit this spec on `feat/slice-3-oversell-concurrency-fix`.
  2. Commit a **failing** 50-thread Testcontainers PostgreSQL burst test proving the naive `findById` implementation oversells.
  3. Implement the PostgreSQL `SELECT ... FOR UPDATE` fix (user's 20% ownership) turning the proof test green.
  4. Write **ADR 0001** comparing JVM `synchronized`, JPA `@Version`, PostgreSQL `SELECT ... FOR UPDATE`, and atomic conditional `UPDATE`.
- **Out of Scope:**
  - Checkout idempotency (`Idempotency-Key`, `UNIQUE (idempotency_key)`, Slice 4)
  - Payment webhooks & `pspEventId` deduplication (Slice 5)
  - Background expiry sweep, on-touch expiry guard, and late-payment auto-refund (Slice 6)
  - Multi-SKU deadlock-free lock ordering (`v2`)

---

## 2. Contracts & Design

### 2.1 REST API & Persistence Schema
- **No REST API changes** and **no Flyway schema migration** required (`stocks` and `reservations` tables from `V1`–`V2` already have the 4-bucket accounting columns and `CHECK` constraints).

### 2.2 PostgreSQL Row-Locking Design (`com.sylmel.inventory.internal`)
- Add a locked lookup on `StockRepository`:
  ```java
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("SELECT s FROM Stock s WHERE s.sku = :sku")
  Optional<Stock> findBySkuForUpdate(@Param("sku") String sku);
  ```
- Use `findBySkuForUpdate(sku)` in **both** stock-mutating methods of `InventoryService`:
  - `reserveStock(String sku, int quantity)`: locks the `stocks` row (`SELECT ... FOR UPDATE`), validates and decrements via `stock.reserve(quantity, now)`, saves `Stock` and `Reservation`.
  - `releaseReservation(UUID reservationId)`: transitions the reservation to `RELEASED`, locks the `stocks` row (`SELECT ... FOR UPDATE`), restores stock via `stock.release(quantity, now)`, and saves both. *(Prevents lost updates when a compensation release races with concurrent reservations.)*
- Keep read-only `getStock(String sku)` unlocked (`findById`) so shopper availability reads never block on checkout row locks.
- **Synergy with `2A` tx split:** In checkout, `OrderPlacementTx.reserveAndCreateOrder(...)` acquires the row lock inside Tx 1 and releases it immediately upon Tx 1 commit—never across the external PSP call.

---

## 3. Invariants & Edge Cases

1. **Zero oversell under burst contention:** Given `S` initial jars and `N` concurrent threads each requesting `q` jars (`N * q > S`), at most `floor(S / q)` requests succeed; all remaining requests fail cleanly with `DomainException("INSUFFICIENT_STOCK", HttpStatus.CONFLICT)` (zero silent lost updates, zero `500` errors).
2. **4-bucket conservation:** After any concurrent burst, `available_quantity + reserved_quantity + sold_quantity == total_quantity` and all four counters are `>= 0`.
3. **Stock-to-reservation reconciliation:** `SUM(reservations.quantity WHERE sku = :sku AND status = 'ACTIVE') == stock.reserved_quantity`.
4. **Concurrent reserve + release safety:** Releasing a reservation concurrently with incoming reservations never loses an increment or decrement; conservation and reconciliation still hold 100%.
5. **Short lock hold time & pool behavior:** Under a 50-thread burst against default HikariCP (10 connections), threads serialize cleanly through the pool and row lock without connection-timeout failures or deadlocks.

---

## 4. Acceptance Scenarios (Given / When / Then)

### Scenario 1 — 50-Thread Single-Jar Inventory Burst (Primary Oversell Proof)
- **Given** SKU `BF-2026-500G` has `total = 5, available = 5, reserved = 0, sold = 0`.
- **When** 50 concurrent threads simultaneously call `InventoryFacade.reserveStock("BF-2026-500G", 1)` released via a `CountDownLatch`.
- **Then**
  - *(Before fix — naive `findById`):* test **fails** (more than 5 reservations succeed and/or `SUM(active reservations) != stock.reserved_quantity`).
  - *(After fix — `SELECT ... FOR UPDATE`):* exactly **5** calls succeed, **45** fail with `INSUFFICIENT_STOCK`, zero unexpected exceptions occur, `Stock` is `(total=5, available=0, reserved=5, sold=0)`, and exactly 5 `ACTIVE` reservations exist summing to `5`.

### Scenario 2 — 50-Thread Multi-Jar Burst (Remainder Handling)
- **Given** SKU `BF-2026-500G` has `total = 5, available = 5, reserved = 0, sold = 0`.
- **When** 50 concurrent threads simultaneously call `InventoryFacade.reserveStock("BF-2026-500G", 2)`.
- **Then** exactly **2** calls succeed, **48** fail with `INSUFFICIENT_STOCK`, `Stock` is `(total=5, available=1, reserved=4, sold=0)`, and `SUM(active reservations) == 4`.

### Scenario 3 — End-to-End 50-Thread Checkout Burst (`POST /api/v1/orders` / `CheckoutService`)
- **Given** an `OPEN` batch sale for `BF-2026-500G` with `total = 5, available = 5`.
- **When** 50 concurrent threads simultaneously submit `POST /api/v1/orders` for `quantity = 1`.
- **Then** exactly **5** return `201 Created` (`status = AWAITING_PAYMENT`, non-null `paymentSessionId`), **45** return `409 Conflict` (`code = INSUFFICIENT_STOCK`), `Stock` is `(total=5, available=0, reserved=5, sold=0)`, and exactly **5** orders exist in `orders`.

### Scenario 4 — Concurrent Reserve + Release Contention
- **Given** SKU `BF-2026-500G` has `total = 10` with 5 jars already reserved across 5 `ACTIVE` reservations (`available = 5, reserved = 5`).
- **When** 5 threads release those 5 reservations at the same instant that 20 threads each try to reserve 1 jar.
- **Then** all 5 releases succeed, zero unexpected errors occur, `reserveSuccesses + insufficientStock == 20` with `5 <= reserveSuccesses <= 10` (depending on valid serialization order between releases and reserves), `Stock` ends at `(total=10, available=10 - reserveSuccesses, reserved=reserveSuccesses, sold=0)`, `SUM(active reservations) == stock.reservedQuantity`, and `COUNT(RELEASED reservations) == 5`.

---

## 5. Engineering Ownership Split (80/20)

- **AI (80%):**
  - Draft this spec (`docs/specs/slice-3-oversell-concurrency.md`).
  - Write the Testcontainers PostgreSQL concurrency proof tests (`ExecutorService` + `CountDownLatch` harness for Scenarios 1–4).
  - Draft **ADR 0001** (`docs/decisions/0001-stock-concurrency-locking.md`) for user review/refinement.
- **User (20%):**
  - Add the `@Lock(LockModeType.PESSIMISTIC_WRITE)` query in [StockRepository.java](../../src/main/java/com/sylmel/inventory/internal/StockRepository.java).
  - Wire `findBySkuForUpdate(...)` into `reserveStock(...)` and `releaseReservation(...)` in [InventoryService.java](../../src/main/java/com/sylmel/inventory/internal/InventoryService.java) with a 1-line "why" / ADR pointer comment.
