# Guide: Designing, Slicing & Resuming a Backend Project

A personal quick-reference for taking a backend project from an initial idea to working software—without over-designing up front, drowning in stale docs, or losing context when returning days or weeks later.

*(Personal reference guide only—not an active agent rule file. See [INDEX.md](../INDEX.md) for the full repo map.)*

---

## 1. Start-to-Code Sequence (Where to Begin)

Follow this exact order whenever starting a new backend project from scratch:

```text
Step 0: Project Idea & Goal (in chat — no file yet)
        Pick the domain + why you're building it (learning, real tool, portfolio).
        If unsure, brainstorm / run `/grill-me` first to narrow down an idea.
   │
   ▼
Step 1: Product Brief & Business Story  ──▶  docs/OVERVIEW.md  (≤ 1 page)
        Business story (who & how it operates), 3–5 core use cases, key rules, v1 non-goals, stack.
   │
   ▼
Step 2: Roadmap  ──▶  docs/ROADMAP.md
        Turn those use cases into ordered vertical slices (Slice 0, 1, 2...)
        + the 5-line "Current Status" block at the top.
   │
   ▼
Step 3: Build Slice 0 (Walking Skeleton)
        First real code: app boots, DB connects, /health works, 1 test passes, README.md.
```

---

## 2. How Real-Life Backend Requirements Take Shape

In production teams, you don't start by inventing random REST endpoints or database tables. Requirements move through **4 short stages**:

1. **Product Brief (1-pager):** What problem are we solving, for whom, what are the 3–5 core capabilities, and what is explicitly **out of scope** for v1?
2. **Core Use Cases & Business Rules:** What real actions and invariants must the system enforce? Focus on *rules* (e.g., *"two users cannot book the same slot"*, *"a shipped order cannot be cancelled"*), not plain table CRUD.
3. **Domain Model & State Transitions:** The main entities/aggregates, ownership boundaries, and valid lifecycle transitions (e.g., `DRAFT → SUBMITTED → APPROVED / REJECTED`).
4. **API Contract & Schema (just-in-time per slice):** Only *after* the rules are clear do you specify exact HTTP endpoints, status codes, database constraints, and tests—for the slice you are about to build.

### What Makes a Backend Feel "Real-Life" (Beyond Toy CRUD)
- **State machines & business invariants** enforced in code and the database
- **Concurrency & data integrity** (locking, constraints, preventing double-booking/overselling)
- **Auth, roles & ownership checks** (who is allowed to see or mutate what)
- **Auditability & async work** (history trails, idempotency, scheduled jobs, transactional outbox / webhooks)
- **Real queries** (filtering, pagination, search, reporting aggregations)

---

## 3. Splitting Work: Vertical Slices Over Horizontal Layers

**Avoid horizontal splitting** (*"Week 1: all DB tables, Week 2: all repositories, Week 3: all endpoints"*). You get nothing runnable until the end, and early schema guesses are usually wrong.

Instead, split into **vertical slices**—small, end-to-end features touching **API → business logic → DB migration → tests**, each finishable in **1–3 sessions**:

1. **Slice 0 — Walking Skeleton:** Project boots, connects to DB (e.g., Postgres in Podman), exposes `/health`, runs 1 passing test, and has build/lint checks working.
2. **Slice 1 — Core Happy Path:** The smallest end-to-end flow that proves the domain works (e.g., create + read the core entity, migration, integration test).
3. **Slice 2+ — Incremental Capabilities:** Add one cohesive slice at a time (state transitions, auth/roles, concurrency protection, search/filtering, background jobs).

### Just-in-Time Design Per Slice
- Don't design Slice 5's endpoints while building Slice 1.
- Right before starting a slice, spend 5–10 minutes nailing down **only that slice**: API contract, DB changes, edge cases, and "done" tests.
- With Antigravity: use `/grill-me` to resolve tricky design tradeoffs and `/plan` to break the slice into ordered implementation steps.

---

## 4. What to Document — and When

Let **code, DB migrations, tests, and OpenAPI specs** act as the source of truth for low-level details. Keep only **4 short project-truth files**:

| File | What lives there | When to write / update |
| :--- | :--- | :--- |
| **`README.md`** | How to run locally, env vars, container/DB setup, test command | Slice 0; update only when setup commands change |
| **`docs/OVERVIEW.md`** *(≤ 1 page)* | Goal, core use cases, domain glossary, high-level architecture, v1 non-goals | Project start; update only on major architectural shifts |
| **`docs/ROADMAP.md`** | Ordered vertical slices (`[x]` / `[~]` / `[ ]`) + a **5-line `Current Status` block** at the top | End of every session or finished slice |
| **`docs/decisions/NNNN-*.md`** | Major product/architecture ADRs (*why* a key tradeoff was chosen) | Only when making a tradeoff you'd hate to re-litigate |

*(If a single slice is unusually complex, write a temporary design note before coding—e.g. via `/plan`—and delete or archive it once code and tests land.)*

---

## 5. In-Repo Roadmap vs. External Tracker (Solo + AI)

| Dimension | In-repo (`docs/ROADMAP.md`) | External tracker (GitHub Issues, Linear, Notion) |
| :--- | :--- | :--- |
| **Speed & friction** | Instant — lives right beside your code in IDE & Git | Extra UI overhead (tabs, forms, board grooming) |
| **AI agent access** | **Native** — agent reads and updates it directly | Needs copy-paste or CLI/MCP integration |
| **Versioned with code** | Yes — Git history reflects exact roadmap at any commit | Separate from repo; easier to drift |
| **Large backlogs / bugs** | Gets noisy past ~30–40 loose items | Strong filtering, labels, Kanban views |
| **Mobile / collaboration** | Requires repo access | Easy capture on the go; built for teams/PRs |

**Recommended for solo + AI:** Start with **in-repo `docs/ROADMAP.md`** as your active execution map. If random bug notes or *"someday"* ideas pile up later, use **GitHub Issues** as an optional parking lot and pull items into `docs/ROADMAP.md` only when ready to build them.

---

## 6. The 2-Minute "Stop & Resume" Ritual

This guarantees you—and a fresh AI session—can pick up cleanly after a day, a week, or a month.

### Before Stopping (Even Mid-Slice)
Update the top of `docs/ROADMAP.md` (or ask the agent to update it before ending the session):

```markdown
## Current Status
- **Active slice:** Slice 2 — User Authentication
- **Done:** User table migration, password hashing, `POST /register` + tests
- **Next step:** Add auth middleware and `GET /me` integration test
- **Open decision:** Refresh token storage (DB vs. stateless)
```

### When Resuming Later
1. Run `git status` and `git log -n 5 --oneline`.
2. Read `## Current Status` at the top of `docs/ROADMAP.md`.
3. Tell the agent: *"Read `docs/OVERVIEW.md` and `docs/ROADMAP.md`, and let's continue from the next step."*

---

## 7. Minimal Starter Templates

### `docs/OVERVIEW.md` (≤ 1 page)

```markdown
# <Project Name> — Overview

## Business Story & Goal
3–5 bullets describing the business, who uses it, and the real-life flow that drives your system boundaries.

## Core Use Cases (v1)
1. ...
2. ...
3. ...

## Explicit Non-Goals (v1)
- ...

## Domain Terms & Key Rules
- **<Entity>:** Definition + key invariants / state transitions.

## High-Level Architecture & Stack
- Runtime / Framework / Build / DB / Container setup.
- Brief module/layer sketch (e.g., `api → service/domain → persistence`).
```

### `docs/ROADMAP.md`

```markdown
# Roadmap

## Current Status
- **Active slice:** Slice 0 — Walking Skeleton
- **Done:** —
- **Next step:** Initialize project build, Podman Postgres setup, `/health` endpoint, and 1 smoke test
- **Open decisions:** —

## Vertical Slices

### Slice 0 — Walking Skeleton
- [ ] Project boots locally (Java / Spring Boot / Maven)
- [ ] Postgres runs via Podman compose
- [ ] `/health` endpoint + DB connectivity check
- [ ] First automated test passes

### Slice 1 — <Core Happy Path>
- [ ] ...

### Slice 2 — <Next Capability>
- [ ] ...
```
