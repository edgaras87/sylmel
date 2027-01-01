# Rules & Decisions Map

Pointer-only overview of all active rules, enforcement hooks, skills, guides, and decision records in this repository.
*(No rule details are duplicated here—follow the links for the source of truth.)*

## Active Rules & Enforcement

| Rule / Topic | Where it lives | Applies when |
| :--- | :--- | :--- |
| Git & commit workflow | [AGENTS.md](../AGENTS.md#git--commit-workflow) | Always |
| Conventional Commits & scopes | [AGENTS.md](../AGENTS.md#commit-message-format-conventional-commits) | Always |
| Commit message validation | [.githooks/commit-msg](../.githooks/commit-msg) | Every `git commit` |
| Rules & decisions convention | [AGENTS.md](../AGENTS.md#rules--decisions-convention) | Always |
| Step-by-step execution | [AGENTS.md](../AGENTS.md#step-by-step-execution) | Always |
| Session handoff | [AGENTS.md](../AGENTS.md#session-handoff) | When pausing or resuming across sessions |
| Engineering ownership (80/20 split) | [AGENTS.md](../AGENTS.md#engineering-ownership-8020-split) | Always |
| Module package layout | [AGENTS.md](../AGENTS.md#module-package-layout) | Always |
| Backend & testing guardrails | [AGENTS.md](../AGENTS.md#backend--testing-guardrails) | Writing backend code, config, or concurrency tests |

## On-Demand Skills

*None yet.* Repeatable multi-step playbooks will live under `.agents/skills/<name>/SKILL.md`.

## Decision Records (ADRs)

### Product ADRs (`docs/decisions/`)

| ADR | Status | Summary |
| :--- | :--- | :--- |
| [0001: Stock Concurrency Locking](../docs/decisions/0001-stock-concurrency-locking.md) | Accepted | PostgreSQL `SELECT ... FOR UPDATE` (`PESSIMISTIC_WRITE`) for hot-row stock mutations over `synchronized`, `@Version`, and atomic `UPDATE` |
| [0002: Late-Payment vs. Expiry Policy](../docs/decisions/0002-late-payment-expiry-policy.md) | Accepted | Strict terminal expiry + `AFTER_COMMIT` auto-refund + global `Reservation → Stock → Order` lock order |

### Tooling ADRs (`.agents/decisions/`)

| ADR | Status | Summary |
| :--- | :--- | :--- |
| [0001: Git Workflow & Tooling Separation](decisions/0001-git-workflow-and-tooling-separation.md) | Provisional | `AGENTS.md` + `.agents/`, reserved commit scopes, human-confirmed commits, zero-dep Git hook |
| [0002: Rules & Decisions Convention](decisions/0002-rules-and-decisions-convention.md) | Provisional | Separate active rules from write-once ADRs; `Provisional → Accepted → Superseded` lifecycle |

## Reference Guides

*(Opt-in personal guides under `.agents/docs/`—agents do not read these proactively unless asked.)*

| File | Purpose |
| :--- | :--- |
| [antigravity.md](docs/antigravity.md) | Antigravity CLI (`agy`) cheat sheet, slash commands, IDEA vs. terminal notes |
| [layered-ddd-guide.md](docs/layered-ddd-guide.md) | Iterative DDD & layered complexity workflow: Strategic Map, shippable releases, and post-release reframing (`v1`, evolving) |
| [pr-and-ci-guide.md](docs/pr-and-ci-guide.md) | Personal cheat sheet for GitHub PR + Actions CI loop, safe pre-push commit refinement, red→green proof-test commits, and CodeRabbit triage |
| [preparation-roadmap.md](docs/preparation-roadmap.md) | Pre-execution checklist for this project (harness prep + framing handoff to `docs/releases/v1/ROADMAP.md`) |
| [rules-and-decisions-guide.md](docs/rules-and-decisions-guide.md) | How to organize rules, write ADRs, and avoid documentation drift |
| [spec-driven-development-guide.md](docs/spec-driven-development-guide.md) | Lightweight per-slice SDD guide, living-vs-historical doc responsibilities split, slice graduation rule, and spec template |
| [spring-boot-backend-portfolio-playbook.md](docs/spring-boot-backend-portfolio-playbook.md) | Portfolio backend lens: failure modes, 80/20 AI ownership, invariant derivation, and repo packaging |
