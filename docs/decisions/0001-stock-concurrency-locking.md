# ADR 0001: Stock Concurrency Locking Strategy (`SELECT ... FOR UPDATE`)

- **Status:** Accepted
- **Date:** 2026-12-18

## Context

Sylmel runs seasonal single-SKU honey drops (e.g., `BF-2026-500G`, ~200–500 jars) where 50–100 concurrent shoppers can race for the last 5–10 jars at the same instant (**Hotspot H3**).

With a plain JPA `findById` read-modify-write in `InventoryService.reserveStock(...)`, PostgreSQL's default `READ COMMITTED` isolation lets concurrent transactions read the same `available_quantity`, decrement it independently in Java, and overwrite each other's updates. Our 50-thread Testcontainers PostgreSQL proof tests (`InventoryConcurrencyIntegrationTest`, `CheckoutConcurrencyIntegrationTest`) demonstrated this directly: 5 jars yielded up to 45 reservations and 30 `201 Created` orders.

We need a concurrency mechanism enforced in **PostgreSQL** so overselling is impossible even across multiple application instances.

## Options Considered

| Option | Multi-instance safe? | Hot-row contention behavior | Schema change? | Domain logic location | Notes |
| :--- | :---: | :--- | :---: | :--- | :--- |
| **1. JVM `synchronized` / `ReentrantLock`** | No | Serializes threads inside 1 JVM only | No | `Stock` entity | Breaks immediately with >1 app instance or background worker; rejected. |
| **2. JPA `@Version` (Optimistic Locking)** | Yes | High failure/retry storms when 50+ threads hit 1 SKU row | Yes (`version` column) | `Stock` entity | Best for low-contention rows; on a single hot SKU, most concurrent buyers hit `OptimisticLockException` and must retry. |
| **3. PostgreSQL `SELECT ... FOR UPDATE` (`PESSIMISTIC_WRITE`)** | **Yes** | **Queues readers cleanly on the row lock until Tx 1 commits** | **No** | **`Stock` entity** | **2 SQL queries (`SELECT ... FOR UPDATE`, `UPDATE`); preserves Java domain methods and `404` vs. `409` clarity.** |
| **4. Atomic conditional `UPDATE`** (`WHERE sku = :sku AND available >= :qty`) | Yes | Shortest lock hold time; 1 SQL round-trip | No | Repository SQL | Highest raw throughput, but bypasses `Stock.reserve()` in Java and requires a second query on `0` rows updated to distinguish `STOCK_NOT_FOUND` vs. `INSUFFICIENT_STOCK`. |

## Decision

Use **PostgreSQL `SELECT ... FOR UPDATE`** via Spring Data JPA `@Lock(LockModeType.PESSIMISTIC_WRITE)` (`StockRepository.findBySkuForUpdate(String sku)`) for all stock-mutating operations:

1. **Mutating paths lock the row:** `InventoryService.reserveStock(...)`, `releaseReservation(...)`, `commitReservation(...)`, and `expireStaleReservations()` acquire `FOR UPDATE` inside their `@Transactional` boundary before invoking `Stock` domain methods.
2. **Read paths stay unlocked:** `InventoryService.getStock(...)` continues using unlocked `findById` so shopper availability reads never block on checkout writes.
3. **Short lock hold time ([checkout Tx split](../DATA_MODEL.md#4-transaction--lock-matrix-v1)):** Because checkout splits Tx 1 (stock reservation + `Order` insert) from external PSP initiation, the `FOR UPDATE` lock is held only for milliseconds of local PostgreSQL work and never across network I/O.

## Consequences

- **Positive:**
  - Enforces zero-oversell and 4-bucket stock conservation in PostgreSQL across any number of app instances (proven by 50-thread burst tests in `InventoryConcurrencyIntegrationTest` and `CheckoutConcurrencyIntegrationTest`).
  - Keeps `Stock.reserve()` / `Stock.release()` as the single source of truth for domain invariants, cleanly distinguishing `STOCK_NOT_FOUND` (`404`) from `INSUFFICIENT_STOCK` (`409`).
  - Requires zero schema migration and aligns with the PostgreSQL row-locking pattern used for `Reservation` transitions during webhook confirmation and expiry sweeps (see [ADR 0002](0002-late-payment-expiry-policy.md) and [Transaction & Lock Matrix](../DATA_MODEL.md#4-transaction--lock-matrix-v1)).
- **Tradeoffs:**
  - Uses 2 SQL round-trips per mutation instead of 1 (unlike an atomic conditional `UPDATE`); acceptable for `v1` batch-drop burst sizes (50–100 concurrent threads). If future throughput demands it, `reserveStock` can be swapped to an atomic `UPDATE ... RETURNING` behind `StockRepository` without changing public facades.
  - Relies strictly on `@Transactional` being active on the caller; calling `findBySkuForUpdate` outside a transaction in autocommit mode would release the lock immediately.
  - When multiple `stocks` rows are locked in one transaction (already possible in `v1` `expireStaleReservations()` when multiple batch sales exist, and later in `v2` multi-SKU orders), locks are acquired in deterministic sorted `sku ASC` order to prevent AB-BA deadlocks.
