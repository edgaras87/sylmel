# Layered DDD Guide (v1)

Personal method for building a backend system iteratively using Domain-Driven Design (DDD) and layered complexity—starting small and evolving through shippable releases.

*(Status: **v1 — evolving**. Refine from real practice after testing each stage. Opt-in reference only—not active rules.)*

---

## 1. Core Idea: Layered Complexity, Not Big Bang

Instead of building either an isolated textbook utility or an overwhelming full platform upfront, build a **Modular Monolith** in layered releases (`v1`, `v2`, `v3`…):

- **Release `v1`** solves one complete, high-signal business flow end-to-end with minimal infrastructure.
- **Later releases (`v2`, `v3`…)** deliberately layer in new bounded contexts and infrastructure (e.g., Transactional Outbox, Kafka, Auth, Observability) only when a real domain boundary or failure mode justifies them.

---

## 2. Two-Level Structure

Keep whole-system strategy separate from current-release execution:

| Level | Lives in | Scope |
| :--- | :--- | :--- |
| **Strategic Framing** | `docs/OVERVIEW.md` (+ `docs/decisions/`) | Whole business: Ubiquitous Language, Subdomains (Core / Supporting / Generic), Bounded Contexts, Context Map, and high-level release placement (`v1` / `v2` / `v3`). |
| **Version Execution** | `docs/releases/v<N>/ROADMAP.md` | **Active release only:** Tactical DDD (Aggregates, invariants, domain events), vertical slices, and failure-mode proof tests. Future versions stay as brief 2–3 line placeholders ("marks"). |

### Releases vs. Vertical Slices

- **Release (`v1`, `v2`, `v3`)** is a **macro, shippable milestone** (strategic scope: which bounded contexts and infrastructure exist, tagged `v1.0`, `v2.0`…).
- **Vertical Slice** is a **micro, end-to-end engineering increment** inside a release—cutting across API → domain → database → tests. One release is composed of multiple sequential vertical slices.
- **Two flavors of slices:**
  - *Capability / feature slices:* Straightforward business behavior with simple rules (built end-to-end with clean tests, no need to force deep failure-mode analysis).
  - *Core-problem / hardening slices:* Where real invariants and failure modes live (concurrency, idempotency, expiry, state transitions)—developed with proof tests (*naive → failing proof test → fix*).

---

## 3. The Iterative Loop

Strategic design is a **hypothesis**, not a stone tablet. Building a release always reveals truths you cannot see on a whiteboard—so revisit the strategic map after every version:

```text
Strategic DDD Framing (lightweight whole-business map)
        │
        ▼
Build Release vN (vertical slices, invariants, proof tests → tag vN.0)
        │
        ▼
Post-Release Strategic Check-in (what did vN teach us? keep or reframe Context Map)
        │
        ▼
Plan & Build Release vN+1 ...
```

If a check-in reveals a boundary or term was wrong, update `docs/OVERVIEW.md` and—when the shift is significant—capture *why* in a short ADR under `docs/decisions/`.

### Strategic Framing Steps

1. **Big-Picture Event Storming (3 quick passes):**
   - *Pass 1 — Happy-Path Timeline:* List chronological past-tense domain events end-to-end; ignore edge cases.
   - *Pass 2 — Actors, Triggers & Hotspots (🔥):* Mark who/what triggers each stage and flag failure modes, race conditions, and ambiguities.
   - *Pass 3 — Pivotal Events & Clusters:* Mark major handoff events so natural clusters stand out.
2. **Subdomains:** Classify clusters into Core, Supporting, and Generic.
3. **Bounded Contexts & Context Map:** Turn clusters into module boundaries and define upstream/downstream relationships.
4. **Ubiquitous Language:** Lock down a tight glossary of exact domain terms used in code and docs.
5. **Release Split (`v1` / `v2` / `v3`):** Place contexts and capabilities across layered releases → record in `docs/OVERVIEW.md`.

---

## 4. Event Storming: Two Levels & Visual Grammar

Keep strategic exploration lightweight and save tactical detail for the active release:

- **Big-Picture Event Storming (Strategic → `docs/OVERVIEW.md`):** Whole business, zoom-out view. Use only **Events**, **Actors**, **External Systems**, and **Hotspots (🔥)** to discover Subdomains, Bounded Contexts, and the release split. Skip Commands, Aggregates, and Policies here.
- **Design-Level Event Storming (Tactical → `docs/releases/v<N>/ROADMAP.md`):** Active release (`vN`) core flows only. Add **Commands**, **Aggregates**, **Policies**, and **Read Models**—these map directly into classes, methods, transactions, and tests.

### Sticky-Note Grammar

Flow reads left-to-right: `[Actor]` views `[Read Model]` → `[Command]` → `[Aggregate]` → `[Domain Event]` → `[Policy]` → next `[Command]`.

| Color | Concept | Meaning | Maps to code |
| :--- | :--- | :--- | :--- |
| 🟧 Orange | **Domain Event** | Past-tense business fact (`JarsReserved`) | Domain event record / state outcome |
| 🟦 Blue | **Command** | Imperative action (`ReserveJars`) | Use-case / service method or command DTO |
| 🟨 Small Yellow | **Actor / Role** | Human/role triggering a command | API caller / role |
| 🩷 Pink | **External System** | Outside service (PSP, carrier) | Adapter / gateway / webhook handler |
| 🟪 Purple | **Policy** | Reactive rule (*"Whenever [Event] → [Command]"*) | Event listener, scheduled job, or rule check |
| 🟨 Big Yellow | **Aggregate** | Consistency boundary enforcing invariants | Aggregate Root + `@Transactional` boundary |
| 🟩 Green | **Read Model** | View shown so an actor can decide | Query endpoint / read DTO |
| 🟥 Red (🔥) | **Hotspot** | Conflict, race condition, or ambiguity | Invariants, DB constraints/locks, proof tests |

### Tactical Design Review (5 Lenses)

After drafting the Design-Level Event Storming diagram for `vN`, scan the sticky notes through **5 lenses** to surface concrete design decisions before coding:

1. **Module Boundaries & Coupling:** How contexts talk inside the Modular Monolith (public facades/ports, package visibility, direct calls vs. in-process events).
2. **Transaction & Concurrency Boundaries:** What must commit atomically inside `@Transactional` vs. stay outside (never hold DB locks across `🩷 External System` calls), and how hot-row contention is serialized.
3. **Domain State & Invariants:** Explicit state machines, conservation/accounting counters, and which rules live in code vs. DB constraints (`CHECK`, `UNIQUE`).
4. **API & Idempotency Contracts:** Endpoint/webhook shapes, idempotency key semantics (retries, payload mismatch, in-flight duplicates), and error codes.
5. **Time, Failure & Compensation:** Expiry/timeout mechanics (and testable `Clock` injection), compensation when an external call fails after a local commit, and late-event races.

*(Lock what's needed to shape slices now; deliberately leave proof-driven choices—like exact locking mechanics—open for their hardening slice, and capture major trade-offs in `docs/decisions/` ADRs.)*

### Visualizing in Git

- **Color-coded Mermaid diagrams (`flowchart LR`):** Style nodes with sticky-note colors via `classDef` so diagrams stay version-controlled and render natively in GitHub and IntelliJ IDEA.
- **Companion Markdown tables:** Keep diagrams uncluttered by placing detailed hotspot notes, Ubiquitous Language definitions, and release placements in tables alongside them.

---

## 5. Practical Guardrails

- **Strategic DDD first, tactical only where invariants live:** Start with Ubiquitous Language, Subdomains, and Bounded Contexts. Avoid premature tactical bloat (wrapping every primitive in a Value Object or adding mapping layers before real complexity exists).
- **YAGNI for infra, DDD for boundaries:** Keep bounded contexts cleanly separated by package/module and explicit contracts or in-process domain events. Do **not** build empty broker interfaces or stub auth layers in `v1`—just mark where future layers will plug in.
- **Every release is shippable:** End each version with passing proof tests, concise docs, and a Git tag (`v1.0`, `v2.0`…) so it stands on its own as a complete portfolio milestone.

---

## 6. Untested Later Stages *(Abstract — To Refine in Practice)*

- **Post-release check-in protocol:** Concrete questions to audit module boundaries, Ubiquitous Language drift, and next-layer readiness after `v1.0`.
- **Cross-version evolution:** Patterns for promoting in-process domain events to Transactional Outbox + broker, or extracting a bounded context into a separate service.
