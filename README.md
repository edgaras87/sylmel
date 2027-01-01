# Sylmel

Backend for **Sylmel**, a seasonal small-batch honey house selling limited-quantity harvests in EUR. Built as a **Modular Monolith** (Spring Boot + PostgreSQL) focused on oversell safety, checkout & webhook idempotency, timed reservation expiry, and deadlock-free concurrency.

> **Current release:** `v1` — Core Batch Sale & Oversell Safety (see [docs/releases/v1/ROADMAP.md](docs/releases/v1/ROADMAP.md) for scope and [docs/OVERVIEW.md](docs/OVERVIEW.md) for the `v1`–`v3` plan).

---

## Core Flow

1. **Open batch sale:** An operator registers a seasonal harvest (`BatchSale` + initial `Stock`) and opens the sale (`SCHEDULED → OPEN`).
2. **Place order:** A shopper checks out with an `Idempotency-Key` → Sylmel reserves stock for 15 minutes, creates an `AWAITING_PAYMENT` order, and returns a PSP payment redirect session.
3. **Settle or expire:** A verified payment webhook either confirms the order (`reserved → sold`) or releases stock on failure, while a background sweeper expires abandoned holds (and triggers an auto-refund if a late payment arrives).

## Architecture & Modules

Each bounded context exposes its public API (facades, read views, public enums, exceptions, cross-module events) at `com.sylmel.<module>` and hides implementations under `internal/{web, application, domain, gateway}`, enforced automatically by **Spring Modulith** (`ModularityTest`). See [docs/OVERVIEW.md](docs/OVERVIEW.md) for the full business story, Big-Picture Event Storming, and `v1`–`v3` context map.

| Module | Role | Owns |
| :--- | :--- | :--- |
| **`catalog`** | Supporting | Harvest `BatchSale` metadata, EUR pricing, manual `SCHEDULED → OPEN → CLOSED` gate, shopper availability read model. |
| **`inventory`** | **Core** | Per-SKU 4-bucket `Stock` accounting (`total`, `available`, `reserved`, `sold`), timed `Reservation` holds, `FOR UPDATE` locking, `@Scheduled` `FOR UPDATE SKIP LOCKED` expiry sweeper. |
| **`ordering`** | **Core** | `Order` lifecycle (`AWAITING_PAYMENT → CONFIRMED \| CANCELLED`), per-order cap (`1–6`), checkout idempotency (`Idempotency-Key`), split-Tx checkout orchestration, payment/expiry event listeners. |
| **`payments`** | Generic / ACL | Thin Anti-Corruption Layer: outbound PSP gateway (`gateway/` — payment sessions & refunds) and inbound webhook receiver (`web/` — secret check, `psp_event_id` deduplication, domain events). |

## Key Engineering Guarantees

- **Zero oversell under burst traffic:** Denormalized 4-bucket `stocks` counters with PostgreSQL `CHECK` constraints (`available + reserved + sold = total`, all `>= 0`) and `SELECT ... FOR UPDATE` row locking, proven by 50-thread Testcontainers burst tests ([ADR 0001](docs/decisions/0001-stock-concurrency-locking.md)).
- **No DB locks held across external HTTP calls:** Checkout commits `ReserveStock + Order` in a short Tx 1 before calling the PSP gateway, then attaches the session in Tx 2 or compensates (`release` + `cancel`) on failure ([Transaction & Lock Matrix](docs/DATA_MODEL.md#4-transaction--lock-matrix-v1)).
- **End-to-end idempotency:** Checkout requires `Idempotency-Key` (`UNIQUE (idempotency_key)`, `409 Conflict` on payload mismatch, catch-and-read on concurrent double-clicks); webhooks deduplicate via PostgreSQL `INSERT ... ON CONFLICT DO NOTHING` on `psp_event_id` ([Event Catalog](docs/EVENTS.md)).
- **Deadlock-free expiry vs. late-payment race:** Two-layered 15-minute expiry via injected `java.time.Clock` (`@Scheduled` sweeper + on-touch commit guard), strict global lock order (`Reservation → Stock → Order`), and strict terminal expiry with `AFTER_COMMIT` auto-refund ([ADR 0002](docs/decisions/0002-late-payment-expiry-policy.md)).

## Documentation

- **Product & Strategic DDD Map:** [docs/OVERVIEW.md](docs/OVERVIEW.md)
- **Data Model, Constraints & Lock Matrix:** [docs/DATA_MODEL.md](docs/DATA_MODEL.md)
- **Domain Event Catalog:** [docs/EVENTS.md](docs/EVENTS.md)
- **Architecture Decision Records (ADRs):** [docs/decisions/](docs/decisions/)
- **Active `v1` Roadmap:** [docs/releases/v1/ROADMAP.md](docs/releases/v1/ROADMAP.md)
- **Slice Specifications (Historical RFCs):** [docs/releases/v1/specs/](docs/releases/v1/specs/)

---

## Tech Stack

- **Language & Build:** Java 21, Apache Maven 3.9+
- **Framework:** Spring Boot 3.4 (Web, Validation, Data JPA)
- **Database & Migrations:** PostgreSQL 16, Flyway (`ddl-auto: validate`)
- **Modular Boundaries:** Spring Modulith (`ApplicationModules.verify()`)
- **Testing:** JUnit 5, AssertJ, Testcontainers (`postgres:16-alpine`, no H2)

---

## Prerequisites

- OpenJDK 21
- Apache Maven 3.9+
- **Podman** (with rootless socket) or **Docker**

### Podman Setup for Testcontainers

Enable the rootless Podman socket:

```bash
systemctl --user enable --now podman.socket
```

Point Testcontainers at the Podman socket in `~/.testcontainers.properties` (replace `1000` with your `id -u` if different):

```properties
docker.host=unix:///run/user/1000/podman/podman.sock
ryuk.disabled=true
```

*(Alternatively, export `DOCKER_HOST=unix:///run/user/$(id -u)/podman/podman.sock` and `TESTCONTAINERS_RYUK_DISABLED=true` in your shell. Docker users do not need this step.)*

---

## Running Tests

```bash
mvn test
```

Integration tests automatically start an ephemeral `postgres:16-alpine` container via Testcontainers `@ServiceConnection`, run Flyway, validate Hibernate mappings, and verify Spring Modulith module boundaries.

---

## Running Locally

Start a persistent local PostgreSQL 16 instance:

```bash
podman compose up -d
# or: docker compose up -d
```

Run the application with the `local` profile (provides a local-only webhook secret default):

```bash
mvn spring-boot:run -Dspring-boot.run.profiles=local
```

Outside the `local` profile, `SYLMEL_PAYMENTS_WEBHOOK_SECRET` is required at startup (fail-fast). Datasource settings can be overridden via standard Spring environment variables (`SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD`).

---

## Contributing / Fresh Clone

Enable the repository commit-message hook:

```bash
git config core.hooksPath .githooks
```
