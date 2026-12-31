# Spec-Driven Development (SDD) — Lightweight Per-Slice Guide

> **Personal recall guide (opt-in reference).** Active execution rules live in [AGENTS.md](../../AGENTS.md#step-by-step-execution); this document captures the mental model, tradeoffs, document boundaries, and slice spec template for quick recall.

---

## 1. What Spec-Driven Development Is

Spec-Driven Development (SDD) means writing a clear, concrete **specification** (behavior, contracts, invariants, edge cases, and acceptance criteria) *before* writing implementation code—and treating that spec as the source of truth that drives both implementation and tests.

In AI-assisted engineering, SDD is the antidote to "vibe coding": instead of prompting an agent with a vague request and hoping it guesses the edge cases, you lock down the *what* and *why* first, then build and verify against it.

---

## 2. Strengths & Traps to Avoid

### Why It Works Well
- **Catches ambiguity cheaply:** Forces edge cases (status codes, error shapes, race outcomes, boundary values) into the open before writing code.
- **Drives better tests:** Concrete acceptance criteria translate almost 1-to-1 into JUnit + Testcontainers integration and proof tests.
- **Tighter AI collaboration:** Both human and agent build, scaffold, and review against the same explicit contract rather than implicit assumptions.

### Two Classic Traps
1. **Spec bloat / mini-waterfall:** Writing multi-page docs for trivial plumbing, over-specifying *how* to code instead of *what* must hold, or letting prose drift out of sync with the code.
2. **Undermining 80/20 engineering ownership:** Heavyweight SDD frameworks often assume *"human writes spec → AI generates 100% of the code."* Here, the human intentionally owns the critical 20% (domain invariants, SQL constraints, `@Transactional` boundaries, locking queries, failure-mode fixes) and preserves the *naive → failing proof test → fix* progression.

---

## 3. Document Responsibilities Split: Living Truth vs. Point-in-Time History

Every project doc owns **one** clear responsibility so nothing is maintained in two places:

| Category | Document | Owns (Single Source of Truth) | Updated when? |
| :--- | :--- | :--- | :--- |
| **Front door** | `README.md` | 30-second pitch, tech stack, module overview, key guarantees, how to run/test, links to `docs/` | Release milestones |
| **Living truth** | `docs/OVERVIEW.md` | Strategic domain map: business story, Big-Picture Event Storming, Bounded Contexts, Context Map, Ubiquitous Language, release split (`v1`/`v2`/`v3`) | New release or new bounded context |
| **Living truth** | `docs/DATA_MODEL.md` | Persistence & concurrency truth: table ownership, ER diagram, cross-module FK policy, **Transaction & Lock Matrix** | Any Flyway migration or lock/tx boundary change |
| **Living truth** | `docs/EVENTS.md` | Reactive truth: event catalog (producer, consumers, sync-in-tx vs. `AFTER_COMMIT`) and event flow map | Any new or changed domain event/listener |
| **Execution plan** | `docs/releases/v<N>/ROADMAP.md` | Active release policies, Design-Level Event Storming, concise tactical links, and the ordered slice tracker (linking to each slice spec) | Start/end of slices & releases |
| **Point-in-time** | `docs/decisions/NNNN-*.md` | Write-once ADRs capturing major trade-offs we shouldn't re-litigate (e.g., locking strategy, late-payment expiry policy) | Write-once (`Provisional → Accepted → Superseded`) |
| **Point-in-time** | `docs/releases/v<N>/specs/slice-N-<slug>.md` | Pre-code RFC/contract for **one** slice: exact API/module contracts, invariants, edge cases, Given/When/Then scenarios, out of scope | Write-once (`Draft → Approved → Implemented`, then frozen) |

**Rule of thumb:** A slice spec never repeats global policies from `ROADMAP.md` or tech stack from `README.md`—it references them and nails down only the contracts and test scenarios for that slice.

---

## 4. Per-Slice SDD Lifecycle & Graduation Rule

1. **Cut the slice branch** (e.g., `feat/slice-N-<slug>`).
2. **Draft & approve the 1-page spec** at `docs/releases/v<N>/specs/slice-N-<slug>.md` (`Status: Draft → Approved`), and agree on the 80/20 ownership split in the chat mini-contract (keep workflow splits out of public specs).
3. **Commit the approved spec** first on the slice branch (`docs: add slice N <slug> specification`).
4. **Implement & prove against the spec:**
   - Follow the agreed 80/20 ownership split.
   - Turn Acceptance Scenarios directly into JUnit + Testcontainers tests (for hardening slices: *naive → failing proof test → fix*).
5. **Graduate lasting truth & close the slice:**
   Nothing important should live *only* inside a finished slice spec. Before closing the slice, **graduate** lasting truth into its permanent home:
   - New/changed tables, constraints, or locks → `docs/DATA_MODEL.md`
   - New/changed domain events or listeners → `docs/EVENTS.md`
   - Major architectural trade-offs → `docs/decisions/NNNN-<slug>.md` (ADR)
   - Executable behavior & edge cases → automated tests (`src/test/...`)
   - Slice completion & link → `docs/releases/v<N>/ROADMAP.md`
   - Stamp the spec `Status: Implemented`, link the verifying test classes, and **freeze it** (treat completed specs as immutable history, not living docs).
   - Merge the slice branch into `main` via PR once CI is green.

---

## 5. Slice Spec Template (`docs/releases/v<N>/specs/slice-N-<slug>.md`)

Keep each slice spec crisp (~60–90 lines; agree on the 80/20 ownership split in chat rather than committing it into the spec):

```markdown
# Slice N — <Title>

- **Status:** Draft | Approved | Implemented
- **Branch:** `feat/slice-N-<slug>`
- **Roadmap ref:** `docs/releases/v<N>/ROADMAP.md` (Slice N; Hotspots: ...)
- **Verified by:** *(add test class links when Implemented)*

## 1. Goal & Scope
- **Goal:** One-sentence outcome for this slice.
- **Out of Scope:** Explicitly list what waits for later slices.

## 2. Contracts
*(Exact REST endpoints, request/response payloads, status codes, `ProblemDetail` error codes, beans/configs, events, or module boundaries introduced or changed in this slice.)*

## 3. Invariants & Edge Cases
*(Rules enforced in Java and/or PostgreSQL, boundary conditions, failure/retry behavior.)*

## 4. Acceptance & Proof Scenarios
*(Concrete Given / When / Then cases mapping directly to JUnit + Testcontainers tests.)*
1. **Scenario name:** Given ..., when ..., then ...
```
