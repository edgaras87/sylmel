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

## 3. Document Responsibilities Split (Zero Duplication)

Each project doc owns a distinct zoom level so nothing is maintained twice:

| Document | Zoom Level | Owns |
| :--- | :--- | :--- |
| `docs/OVERVIEW.md` | **Strategic** | Multi-release vision, Ubiquitous Language, Context Map, `v1` / `v2` / `v3` release split |
| `docs/ROADMAP.md` | **Release (`v1`)** | Cross-cutting release policies (H1–H9), Event Storming, 5 Tactical Design Lenses, tech stack, and the ordered slice table (linking to each slice spec) |
| `docs/specs/slice-N-<slug>.md` | **Single Slice** | Build-ready contract for **one** slice: exact API/config/module contracts, invariants, edge cases, Given/When/Then acceptance scenarios, and 80/20 ownership split |
| `docs/decisions/NNNN-<slug>.md` | **Major "Why"** | Write-once ADRs for key tradeoffs (e.g., H3 locking strategy, H8 late-payment policy) |

**Rule of thumb:** A slice spec never repeats global policies from `ROADMAP.md`—it references them and nails down the exact contracts and test scenarios for that slice alone.

---

## 4. Per-Slice SDD Lifecycle

1. **Cut the slice branch** (e.g., `feat/slice-N-<slug>`).
2. **Draft & approve the 1-page spec** at `docs/specs/slice-N-<slug>.md` (`Status: Draft → Approved`).
3. **Commit the approved spec** first on the slice branch (`docs(spec): add slice N <slug> specification`).
4. **Implement & prove against the spec:**
   - Follow the 80/20 split declared in the spec.
   - Turn Acceptance Scenarios directly into JUnit + Testcontainers tests (for hardening slices: *naive → failing proof test → fix*).
5. **Close the slice:**
   - Update the spec to `Status: Implemented` and link the verifying test classes.
   - Add a link to the spec in `docs/ROADMAP.md`'s slice table.
   - Merge the slice branch into `main`.

**Living spec principle:** Once a slice is implemented, the **executable test suite + Flyway SQL constraints + ADRs** are the primary enforcement. If a later slice intentionally changes an earlier contract, update the relevant spec or note the change rather than letting prose rot.

---

## 5. Slice Spec Template (`docs/specs/slice-N-<slug>.md`)

Keep each slice spec crisp (~1 page):

```markdown
# Slice N — <Title>

- **Status:** Draft | Approved | Implemented
- **Branch:** `feat/slice-N-<slug>`
- **Roadmap ref:** `docs/ROADMAP.md` (Slice N; Hotspots: ...)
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

## 5. Ownership Split (80/20)
- **AI scaffolds (80%):** ...
- **Human writes by hand (20%):** ...
```
