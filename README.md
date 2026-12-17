# Sylmel

Backend for **Sylmel**, a seasonal small-batch honey brand selling limited-quantity harvests. Built as a **Modular Monolith** (Spring Boot + PostgreSQL) focused on oversell safety, checkout & webhook idempotency, timed reservation expiry, and race-condition resilience.

- **Strategic Overview & Domain Model:** [docs/OVERVIEW.md](docs/OVERVIEW.md)
- **Active `v1` Roadmap & Tactical Design:** [docs/ROADMAP.md](docs/ROADMAP.md)
- **Slice Specifications:** [docs/specs/](docs/specs/)

---

## Tech Stack (`v1`)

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

Run the application:

```bash
mvn spring-boot:run
```

Datasource settings can be overridden via standard Spring environment variables (`SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD`).

---

## Contributing / Fresh Clone

Enable the repository commit-message hook:

```bash
git config core.hooksPath .githooks
```
