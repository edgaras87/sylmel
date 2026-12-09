# Spring Boot Backend Portfolio Playbook

## 1. Core Mindset: Proof of Judgment, Not Typing

Hiring managers see hundreds of identical CRUD apps and already assume you used AI. Your repository code no longer proves you typed it—it serves as **the syllabus for your technical interview**. A tightly scoped backend service that solves a real failure mode and proves the fix with automated tests gets interviews; surviving the technical interrogation gets the offer.

**Three ways you prove engineering ownership:**
* **Survive "two layers deep" questions:** Be ready to defend any choice when constraints change live (e.g., pessimistic locking throughput under heavy contention vs. optimistic locking with retries).
* **Leave "scar tissue" in Git history:** Show real engineering progression instead of a single polished commit:
  1. Commit 1: Naive implementation.
  2. Commit 2: Integration test that reliably fails and reproduces the bug.
  3. Commit 3: The fix that turns the test green.
* **Document rejected alternatives:** Explain *what you chose not to do and why* (e.g., PostgreSQL row locks vs. Redis distributed locks).

---

## 2. Choosing & Scoping Your Project

Do not brainstorm "app ideas." Brainstorm **backend failure modes** first, then wrap the smallest, most boring domain around them.

**The 3-Step Filter:**
1. **Pick one hard backend guarantee** that breaks easily under real-world pressure.
2. **Wrap it in a boring, familiar domain** (inventory, bookings, orders, ledgers) so interviewers understand the business rules in 5 seconds and focus on your engineering.
3. **Cut everything outside that bounded context.** No auth/JWT, no admin dashboards, no email notifications, no frontend. Target a **1–2 week** build window.

> **The Litmus Test:** *"Can I write an automated test that breaks a naive Spring Boot implementation?"* If not, pick a harder problem.

| Backend Failure Mode | Project Idea | The Automated Proof Test |
| :--- | :--- | :--- |
| **Concurrency & Race Conditions** | **Inventory Reservation Service** | Fire 50 concurrent threads at the last 5 items; prove stock never drops below zero and expired holds auto-release. |
| **Network Retries & Duplicates** | **Idempotent Order / Payment API** | Replay the exact same request with an `Idempotency-Key` concurrently; prove only one order/charge is created and the original response is returned. |
| **Invalid State Transitions** | **Order Fulfillment State Machine** | Enforce strict state transitions (never `CANCELLED` -> `SHIPPED`) under concurrent updates using optimistic locking (`@Version`). |
| **Traffic Spikes & Abuse** | **API Rate Limiter / Quota Service** | Implement a token-bucket or sliding-window limiter and prove it rejects excess bursts accurately under concurrency. |

---

## 3. Working With AI Without Losing Ownership

Do not let an AI agent build the project so you can "study it afterward." Reading clean, finished code creates the **illusion of competence**—the real mental model is built in the friction of reproducing bugs, reading database logs, and fixing broken transactions yourself.

Apply an **80/20 split**: write the critical 20% by hand and delegate the repetitive 80%.

| You Own & Write by Hand (Critical 20%) | AI Accelerates (Boring 80%) |
| :--- | :--- |
| **Domain invariants & failure modes:** Deciding what must never happen and how transactions behave. | **Boilerplate:** Maven `pom.xml`, Testcontainers setup, Java `record` DTOs, Flyway templates, and test data builders. |
| **Core implementation:** SQL schema/constraints, business logic, `@Transactional` boundaries, and locking queries. | **Trade-off sparring:** Comparing locking strategies, isolation levels, and schema designs before coding. |
| **Verification & debugging:** Writing failure-mode tests, reading stack traces/SQL logs, and verifying bugs fail before fixing them. | **Adversarial review:** Hunting for N+1 queries, race conditions, and missing edge cases in code you already wrote. |

**Operating Rules:**
* Ask AI to explain *why* a test failed rather than clicking "apply fix."
* Use a **throwaway sandbox** if you need an agent to build a full working example of an unfamiliar tool—then close it and write the real version in your repo by hand.
* **Golden Rule:** Never commit code you could not rewrite and defend on a whiteboard without notes.

---

## 4. Deriving & Enforcing Invariants

Invariants come from **real-world constraints**, not frameworks. Almost every backend invariant falls into four sources:
* **Physical / Resource Limits:** You cannot allocate more than exists (e.g., stock $\ge 0$).
* **Money & Customer Trust:** Network retries must not double-charge or double-book.
* **Causality (Time & Order):** Terminal states stay terminal (`EXPIRED` cannot become `CONFIRMED`).
* **System Liveness:** Abandoned actions cannot lock resources forever (every hold needs a TTL).

**Real Invariant vs. Implementation Detail:** Ask *"If this broke in production, would a customer or finance notice?"* Blank DTO validation is hygiene; double-booking the last seat is an invariant. Aim for **3–5 hard invariants** per project.

### The 5-Step Derivation Loop (Per Endpoint)
Cap this at **15–20 minutes per vertical slice**. Upfront thinking catches ~80% of edge cases; real PostgreSQL concurrency tests expose the remaining ~20%.

1. **Write the happy path** in one plain sentence.
2. **List the exact database tables and columns** mutated.
3. **Attack those columns with the 4 Pressure Checks:**
   * **Concurrency:** Two requests hit the exact same row at the same millisecond.
   * **Retries:** The client times out and sends the exact same request twice.
   * **Ordering:** Another process already moved the row to a different state.
   * **Time:** The clock passes an expiration timestamp before or during the call.
4. **Write down each Forbidden State** that causes real business damage.
5. **Flip each Forbidden State into an Invariant + Concrete Enforcement** (database `CHECK`, `UNIQUE` index, `SELECT ... FOR UPDATE`, or conditional `UPDATE`).

### Worked Example: `POST /reservations/{id}/confirm`
* **Happy path:** Change a reservation's status from `PENDING` to `CONFIRMED`.
* **Mutated state:** `reservations.status`, `reservations.expires_at`.

| Pressure | Forbidden State | Derived Invariant | Enforcement Mechanism |
| :--- | :--- | :--- | :--- |
| **Ordering** | A `CANCELLED` or `EXPIRED` reservation gets confirmed. | Only `PENDING` reservations can transition to `CONFIRMED`. | Conditional `UPDATE ... WHERE status = 'PENDING'` (or row lock + status check). |
| **Time + Concurrency** | Expiration job releases stock at the exact millisecond the user confirms. | A reservation cannot be both confirmed and expired; past `expires_at`, confirmation must fail. | `SELECT ... FOR UPDATE` on the reservation row in both the confirm handler and expiration job, verifying `status` and `expires_at` inside `@Transactional`. |
| **Retries** | User double-clicks Confirm and receives a `409 Conflict` despite succeeding. | Repeating Confirm on an already-`CONFIRMED` reservation is idempotent. | Return `200 OK` with the existing confirmed reservation if `status` is already `CONFIRMED`. |

---

## 5. Step-by-Step Build Path (Day 1 to Ready)

**Production-Shaped Stack:**
* **Java 25 LTS** (or Java 21 LTS) & **Spring Boot 4.2.x**
* **PostgreSQL** + **Flyway** (or Liquibase) for schema migrations
* **Maven** + **Testcontainers** (with Docker or Podman)
* **API boundaries:** Thin controllers, Java `record` DTOs (never expose JPA entities), and Spring `ProblemDetail` for errors.

**Execution Workflow:**
1. **Write a 10-line spec (15 min):** Define 1 core invariant, 2 endpoints, and 1 failure test in a blank `README.md`. Ask AI what edge cases you missed.
2. **Bootstrap at `start.spring.io`:** Add only six dependencies—Spring Web, Spring Data JPA, PostgreSQL Driver, Flyway Migration, Validation, and Testcontainers. Verify containers run locally and make Commit 1.
3. **Build one naive vertical slice by hand:** Write `V1__init.sql` (including DB constraints) and implement one full end-to-end flow (Controller -> Handler/Service -> Repository). Never build horizontal layers across the whole app at once.
4. **Write a failing failure-mode test:** Write a `@SpringBootTest` backed by a PostgreSQL Testcontainer using `ExecutorService` and `CountDownLatch` to fire 20–50 concurrent requests and watch the naive code break.
5. **Apply the lock and verify:** Add row locking (`@Lock(LockModeType.PESSIMISTIC_WRITE)` / `SELECT ... FOR UPDATE`) or an atomic conditional `UPDATE`, confirm `./mvnw test` passes deterministically, and commit with an explanation of what failed and why the fix holds.
6. **Repeat Steps 3–5** for each subsequent slice (e.g., confirming holds, releasing expired holds, adding idempotency keys).

---

## 6. Packaging the Repo for a 60-Second Scan

Keep your repository scannable by splitting documentation into two layers:

* **`README.md` (for hiring managers — 60-second scan):**
  * The problem statement and bounded scope.
  * Your **3–5 core invariants**, each written as a tight 3-part contract:
    > **Invariant:** Available stock can never drop below zero.  
    > **Why:** Prevents overselling physical inventory under concurrent spikes.  
    > **Enforced by:** PostgreSQL `CHECK (available_qty >= 0)` + `SELECT ... FOR UPDATE` inside `@Transactional`.
  * A clean architecture/flow diagram and key trade-offs / rejected alternatives.
  * One command to run the service and automated proof tests locally.
* **`docs/design-notes.md` (optional — for deep-dive reviewers):**
  * Your per-slice 5-step derivation tables, failure scenarios, and detailed rejected alternatives, linked from the main `README.md`.