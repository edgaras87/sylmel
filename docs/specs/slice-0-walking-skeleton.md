# Slice 0 — Walking Skeleton

- **Status:** Implemented
- **Branch:** `feat/slice-0-walking-skeleton`
- **Roadmap ref:** [ROADMAP.md](../ROADMAP.md) (Slice 0; Technical foundation for `v1`)
- **Verified by:** [SylmelApplicationTest.java](../../src/test/java/com/sylmel/SylmelApplicationTest.java), [GlobalExceptionHandlerTest.java](../../src/test/java/com/sylmel/shared/GlobalExceptionHandlerTest.java), [ModularityTest.java](../../src/test/java/com/sylmel/ModularityTest.java)

---

## 1. Goal & Scope

- **Goal:** Stand up a runnable, test-verified Java 21 / Spring Boot 3.4 Modular Monolith skeleton backed by PostgreSQL 16 (via Testcontainers + Podman), Flyway, an injectable `Clock`, RFC 7807 `ProblemDetail` error handling, and Spring Modulith boundary verification.
- **Out of Scope:** Domain entities, business tables/migrations (`BatchSale`, `Stock`, `Reservation`, `Order`), business REST endpoints, stub PSP implementation, and concurrency/idempotency logic (all start in Slice 1+).

---

## 2. Contracts

### 2.1 Build & Runtime
- **Maven coordinates:** `groupId: com.sylmel`, `artifactId: sylmel`, `version: 0.1.0-SNAPSHOT`
- **Toolchain & Core Dependencies:**
  - Java 21, Apache Maven 3.9+
  - Spring Boot `3.4.x` (`spring-boot-starter-web`, `spring-boot-starter-validation`, `spring-boot-starter-data-jpa`, `spring-boot-starter-test`, `spring-boot-testcontainers`)
  - PostgreSQL JDBC driver (`org.postgresql:postgresql`)
  - Flyway (`flyway-core`, `flyway-database-postgresql`)
  - Spring Modulith (`spring-modulith-starter-core`, `spring-modulith-starter-test`)
  - Testcontainers (`org.testcontainers:junit-jupiter`, `org.testcontainers:postgresql`)

### 2.2 Persistence, Migrations & Local Dev Container
- `spring.jpa.hibernate.ddl-auto=validate` (Hibernate never creates or mutates schema; Flyway owns all DDL).
- `spring.flyway.enabled=true`, migrations loaded from `classpath:db/migration`.
- **12-factor datasource config:** `application.yml` reads `SPRING_DATASOURCE_URL` / `USERNAME` / `PASSWORD` (with local dev defaults targeting `localhost:5432/sylmel`), keeping the app portable across Podman, Docker, CI, and managed cloud Postgres.
- **Local manual run (`compose.yaml`):** Root `compose.yaml` defines a single `postgres:16-alpine` service (standard Compose spec, compatible with `podman compose` and `docker compose`) for manual local runs and DB inspection.
- **Automated tests:** Integration tests run against an ephemeral `postgres:16-alpine` Testcontainer using Spring Boot `@ServiceConnection` (no H2 or in-memory substitutes), verified against the local Podman socket (`/run/user/1000/podman/podman.sock`).
- **Developer onboarding (`README.md`):** Root `README.md` documents prerequisites (Java 21, Maven 3.9+, Podman/Docker), exact Testcontainers + Podman socket setup, local `compose.yaml` startup, and `mvn test` / `mvn spring-boot:run` commands.

### 2.3 Shared Infrastructure Beans
- **Time (`Clock`):** A single `java.time.Clock` Spring bean defaulting to `Clock.systemUTC()` in production, overridable in tests.
- **Error Handling (`ProblemDetail`):**
  - `spring.mvc.problemdetails.enabled=true`
  - Central `@RestControllerAdvice` translating validation errors (`MethodArgumentNotValidException` → `400 Bad Request`, `code: "VALIDATION_ERROR"`) and a base domain exception type (`DomainException` → configured HTTP status + stable `code` property) into RFC 7807 `application/problem+json` responses.

### 2.4 Modular Monolith Package Boundaries
- Application entry point: `com.sylmel.SylmelApplication`
- Top-level bounded-context modules (empty package markers + `internal/` convention ready for Slice 1+):
  - `com.sylmel.catalog`
  - `com.sylmel.inventory`
  - `com.sylmel.ordering`
  - `com.sylmel.payments`
- Shared technical primitives (e.g., `Clock` config, `DomainException`, global `ProblemDetail` handler) live in a dedicated shared/common package (`com.sylmel.shared`, marked `@ApplicationModule(type = Type.OPEN)` if needed by Spring Modulith).

---

## 3. Invariants & Edge Cases

- **No H2 / no auto-DDL:** `ddl-auto` must remain `validate` in both main and test configurations; Flyway is the sole schema authority.
- **No hidden system clock:** Production code injects `Clock` rather than calling `Instant.now()` directly (enforced by convention and enabled by the bean here).
- **Module isolation:** Spring Modulith rejects cyclic dependencies between modules and any cross-module access into another module's `internal` subpackage.
- **Podman compatibility:** Running `mvn test` in a clean shell works reliably against Podman without requiring manual container cleanup.

---

## 4. Acceptance & Proof Scenarios

1. **PostgreSQL 16 Testcontainer & Flyway Boot**
   - *Given* the local Podman socket is available and no H2 dependency exists,
   - *When* the Spring Boot integration test suite runs (`mvn test`),
   - *Then* a `postgres:16-alpine` container starts via `@ServiceConnection`, Flyway runs cleanly against it, Hibernate validates the schema, and the application context boots with a live PostgreSQL connection.
2. **Injectable `Clock` Bean**
   - *Given* the booted application context,
   - *When* a `Clock` bean is resolved from the context,
   - *Then* it is non-null and configured with UTC (`ZoneOffset.UTC`).
3. **RFC 7807 `ProblemDetail` Error Contract**
   - *Given* a test controller or handler throwing a `DomainException` (or failing bean validation),
   - *When* an HTTP request hits it via `MockMvc`,
   - *Then* the response has `Content-Type: application/problem+json`, the expected HTTP status, standard RFC 7807 fields (`title`, `status`, `detail`), and the custom `code` property.
4. **Spring Modulith Boundary Verification**
   - *Given* the `com.sylmel.{catalog,inventory,ordering,payments,shared}` module structure,
   - *When* `ApplicationModules.of(SylmelApplication.class).verify()` executes,
   - *Then* verification succeeds with zero violations.

---

## 5. Ownership Split (80/20)

- **AI scaffolds (80%):** `pom.xml`, `compose.yaml`, `README.md`, `SylmelApplication`, `application.yml`, Testcontainers Postgres base test class + Podman wiring, `ClockConfig`, `DomainException` + `GlobalExceptionHandler`, module `package-info.java` markers, and verification tests.
- **Human reviews & owns (20%):** Approves this spec, verifies `mvn test` passes cleanly in local environment / IntelliJ IDEA, and signs off on `ProblemDetail` error shape and module package layout before Slice 1 domain modeling begins. *(Slice 0 has no domain invariants or SQL constraints yet; hand-written 20% domain/SQL work starts in Slice 1.)*
