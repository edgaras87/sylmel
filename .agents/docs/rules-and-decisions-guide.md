# Guide: Managing Rules & Decisions Without Maintenance Drift

A personal quick-reference for keeping project rules clear, preserving the *"why"* behind decisions, and staying oriented as the repo grows—without maintaining duplicate documentation.

---

## 1. The Core Idea: Never Maintain the Same Thing Twice

Documentation drifts when the same rule is written in two places (once as a rule and again in an explanation doc). The fix is giving each type of information one distinct home:

| What you have | Where it goes | Maintenance cost |
| :--- | :--- | :--- |
| **Active rule (`what` & `how`)** | [AGENTS.md](../../AGENTS.md) (or `subdir/AGENTS.md`) | Updated only when behavior changes |
| **Occasional multi-step procedure** | `.agents/skills/<name>/SKILL.md` | Updated only when the procedure changes |
| **Small *"why"* (tweak / fix)** | Git commit message body | Zero (written once at commit time) |
| **Major *"why"* (real tradeoffs)** | Write-once ADR (`docs/decisions/` or `.agents/decisions/`) | Near-zero (immutable once accepted) |
| **Orientation / "idea map"** | [.agents/INDEX.md](../INDEX.md) (pointer-only table, updated as files/statuses change) | Minimal (links only, no copied rules) |

### Keeping Product vs. Tooling Separate

- **Project truth** (product architecture, data models, APIs) → `docs/decisions/NNNN-<slug>.md`
- **Agent / repo tooling** (rules, hooks, workflows) → `.agents/decisions/NNNN-<slug>.md`

---

## 2. How to Use ADRs (Architecture Decision Records)

An **ADR** is a short (~20–40 line) record of *why* a significant choice was made over its alternatives. It is **not** a living manual or complete rule list—for active rules, always point back to [AGENTS.md](../../AGENTS.md) or the code.

### ADR Lifecycle

```text
Provisional  ──(settled after real use)──▶  Accepted  ──(decision changes later)──▶  Superseded by NNNN
     │
 (scrapped)
     ▼
  Delete
```

- **`Provisional` (or `Proposed`):** Use this while trying a new convention or design across a few sessions. Edit, reshape, merge, or delete freely—this avoids spawning redundant ADRs during experimentation.
- **`Accepted`:** Flip the status once the decision feels settled.
  - Fixing typos, broken links, or adding a small clarification **without changing the decision** is fine to edit in place.
  - When the **actual decision changes later**, write a new ADR capturing the new inputs and update the old ADR's `Status:` line to `Superseded by NNNN`.
- **`Superseded` / `Deprecated`:** Keep by default so future-you and AI agents don't repeat old mistakes or break numbered references. (That said, it's your repo—scrapped `Provisional` drafts or genuinely useless noise can be deleted.)

### When to Write an ADR (and When Not To)

- **Write an ADR when:** You debated real tradeoffs and would hate to re-litigate or forget the reasoning 6 months from now (expect roughly 5–20 ADRs per year on an active project).
- **Skip an ADR when:** You're making a small rule tweak, fixing a typo, or making an obvious change—put a 1–2 line *"why"* in the Git commit body instead.

### Revisiting a Previously Rejected Option

An ADR records **the assumptions at the time**, not a permanent prison:

- If new facts invalidate an old constraint (e.g., team size or tech stack changed), revisit the rejected option confidently, write a new ADR explaining what changed, and mark the old one `Superseded`.
- If the old constraint *still* holds, the ADR saves you from repeating a known pitfall.

---

## 3. Minimal ADR Template

```markdown
# ADR NNNN: Short Title

- **Status:** Provisional
- **Date:** YYYY-MM-DD

## Context

What problem or choice we faced, and what constraints mattered at the time.

## Decision

What we chose (and briefly why over the main alternative).

## Consequences

- **Positive:** Main benefits gained.
- **Tradeoffs:** Downsides, limits, or assumptions that could trigger revisiting this later.
```

Examples in this repo: [ADR 0001](../decisions/0001-git-workflow-and-tooling-separation.md), [ADR 0002](../decisions/0002-rules-and-decisions-convention.md).

---

## 4. Keeping Rules Clean as the Repo Grows

1. **Keep [AGENTS.md](../../AGENTS.md) short and imperative:** Only add rules that prevent real mistakes; include at most a brief inline *"why"* (a few words).
2. **Split only when needed:**
   - Area-specific rules → `subdir/AGENTS.md` (loaded only when working in that folder).
   - Long repeatable runbooks → `.agents/skills/<name>/SKILL.md` (loaded on demand).
3. **Prune automated rules:** Once a rule is enforced automatically by a formatter, linter, or Git hook, trim the prose.
4. **Stay oriented & prune regularly:** Use [.agents/INDEX.md](../INDEX.md) for the full picture of rules, skills, hooks, and ADR statuses, and periodically ask the agent to audit active rules and `Provisional` ADRs for anything stale, redundant, or ready to automate/delete.
