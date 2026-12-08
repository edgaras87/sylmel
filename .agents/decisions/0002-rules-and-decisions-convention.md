# ADR 0002: Rules & Decisions Convention

- **Status:** Provisional
- **Date:** 2026-12-07

## Context

As project and agent rules grow, we want a reliable way to remember *why* conventions exist and orient ourselves across files without creating a second set of living documentation that drifts out of sync with active rules.

## Decision

1. **Separate active rules (`what` & `how`) from historical rationale (`why`):**
   Keep active rules concise and imperative in `AGENTS.md` (and later nested `subdir/AGENTS.md` or on-demand `.agents/skills/`), never duplicating rule text into explanatory docs.
2. **Use commit bodies for small *whys*, and write-once ADRs for major tradeoffs:**
   Record significant decisions in short ADRs under `docs/decisions/` (project truth) or `.agents/decisions/` (agent/repo tooling).
3. **Use `Provisional` → `Accepted` → `Superseded` lifecycle:**
   New ADRs may stay `Provisional` across initial sessions while tested in practice and edited freely. Once `Accepted`, minor clarifications are fine in place, while actual decision changes are recorded in a new ADR that supersedes the old one.
4. **Maintain a pointer-only orientation map (`.agents/INDEX.md`):**
   Keep a single lightweight index listing active rule files, enforcement hooks, skills, guides, and ADRs (with status) using links and 1-line summaries only—never duplicating rule prose.

## Consequences

- **Positive:** Eliminates double maintenance between rules and rationale; preserves decision context without bloating every AI session's context window (ADRs are only read on demand); allows revisiting rejected choices cleanly when assumptions change.
- **Tradeoffs:** Requires discipline to write ADRs only for genuine tradeoff decisions (not routine tweaks) and to flip `Provisional` ADRs to `Accepted` (or delete scrapped drafts) once settled.
