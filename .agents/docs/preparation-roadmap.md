# Preparation Roadmap

Personal pre-execution checklist for this project—tracks repo/agent setup and initial framing up to the handoff into `docs/ROADMAP.md`.

*(Workflow/tooling doc only, not project truth. See [INDEX.md](../INDEX.md) for active rules and reference guides.)*

---

## 1. Repo & Agent Harness Prep

- [x] Base repository config (`.gitignore`, `.editorconfig`, `.gitattributes`)
- [x] Git workflow & commit validation ([`.githooks/commit-msg`](../../.githooks/commit-msg))
- [x] Agent rules, orientation map, and tooling ADRs ([`AGENTS.md`](../../AGENTS.md), [`.agents/INDEX.md`](../INDEX.md), [ADR 0001](../decisions/0001-git-workflow-and-tooling-separation.md), [ADR 0002](../decisions/0002-rules-and-decisions-convention.md))
- [x] Engineering ownership (80/20 split) & failure-mode slice rules ([`AGENTS.md`](../../AGENTS.md#engineering-ownership-8020-split))

## 2. Project Framing

### 2a. Decide (in chat — no files yet)
- [x] Pick 1 core backend failure mode *(Concurrency & overselling: 50 threads fighting for the last 5 items)*
- [ ] Brainstorm and pick the business domain & actors/scenario for this failure mode
- [ ] Agree on core v1 use cases, 1 headline invariant, and explicit non-goals *(per-endpoint invariants wait for Slice 1+)*
- [ ] Confirm local stack & toolchain (Java version, Maven, Spring Boot, PostgreSQL via Podman/Docker)

### 2b. Lock In (create initial product docs)
- [ ] Write `docs/OVERVIEW.md` (≤ 1 page product brief)
- [ ] Draft `docs/ROADMAP.md` (Slice 0 Walking Skeleton → Slices 1..N → Finalization/Packaging)

---

## Handoff → Execution & Finalization

Once Section 2 is checked off, stop tracking progress here and switch to **`docs/ROADMAP.md`** for all product execution slices and final repo packaging (`README.md` 60-second scan, fresh-clone test verification, ADR status review).
