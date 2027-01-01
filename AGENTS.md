# Project Agent Guidelines

## Git & Commit Workflow

- **Default branch:** `main`.
- **Proactive branching:** Suggest cutting a focused branch (e.g., `docs/<slug>`, `feat/<slug>`, `spike/<slug>`) in the mini-contract before starting any roadmap step, vertical slice, significant change, or experiment; keep small/trivial fixes directly on `main`.
- **PR & CI gate:** Once CI is enabled, merge non-trivial branches into `main` via GitHub Pull Request after CI is green—never push a failing commit directly to `main`.
- **Atomic, focused commits:** Keep each commit to one logical change—do not bundle unrelated config, features, refactors, or docs together, and never mix agent/tooling changes with project-truth commits. When multiple independent changes exist, stage and propose them as separate sequential commits.
- **Safe pre-push commit refinement:** Before pushing a local-only branch with noisy iterative commits (never on pushed/shared history or intentional `red → green` proof progressions), optionally regroup into clean atomic commits from a clean working tree: optionally rebase onto `main` first, then create a temporary `backup/<branch>`, soft-reset to `$(git merge-base main HEAD)`, re-commit by scope, prove `git diff backup/<branch>..HEAD` is empty, and delete the backup.
- **Stage and propose before committing:** When a logical set of changes is complete:
  1. Stage the relevant files (`git add ...`).
  2. Summarize what is staged in chat.
  3. Propose a commit message and wait for explicit user confirmation (e.g., `"commit"`) before running `git commit`.
- **Never commit or push autonomously:** Do not run `git commit` or `git push` unless the user explicitly confirms.

## Commit Message Format (Conventional Commits)

Use [Conventional Commits](https://www.conventionalcommits.org/):

```text
<type>(<optional-scope>): <short imperative description>

[optional body explaining WHY the change was made]
```

- **Allowed types:** `feat`, `fix`, `docs`, `refactor`, `test`, `chore`, `build`, `ci`, `perf`, `style`, `revert`.
- **Scopes (separating tooling from project truth):**
  - **Reserved non-product scopes** (always use these for harness/tooling work so it stays distinct from product history):
    - `agents` — `AGENTS.md`, `.agents/` (rules, skills, hooks, agent docs)
    - `git` — `.githooks/` and Git workflow plumbing
    - `repo` — base repository config (`.editorconfig`, `.gitattributes`, `.gitignore`)
  - **Project-truth commits:** Scope is optional—include a domain scope when a change clearly targets one area (e.g., `feat(auth): ...`, `docs(api): ...`), or omit it for broad changes.
- **Subject line:** Imperative mood (*"add ..."*, *"fix ..."*, not *"added ..."*), lowercase start after `: `, ideally ≤ 72 characters, no trailing period.
- **Body:** Optional—omit for trivial changes; include when the *why*, tradeoffs, or context isn't obvious from the diff.
- **Git hook enforcement:** `.githooks/commit-msg` validates commit messages automatically. On a fresh clone, enable it with:
  ```bash
  git config core.hooksPath .githooks
  ```

## Rules & Decisions Convention

Keep active rules and historical rationale separate so nothing is maintained twice:

- **Active rules (`what` & `how`):** Live in `AGENTS.md` (or nested `subdir/AGENTS.md` / `.agents/skills/` as the repo grows). Keep bullets short and imperative with at most a brief inline *"why"*; never duplicate rule details into another doc.
- **Small *"why"*:** Capture in the Git commit message body.
- **Major *"why"* (write-once ADRs):** When a decision involves real tradeoffs we shouldn't re-litigate later, write a short ADR (`Status`, `Date`, `Context`, `Decision`, `Consequences`):
  - Project truth → `docs/decisions/NNNN-<slug>.md`
  - Agent / repo tooling → `.agents/decisions/NNNN-<slug>.md`
  - Default new ADRs to `Status: Provisional` (editable/deletable until settled); once `Accepted`, clarify in place if needed, and if the decision itself changes, write a new ADR and mark the old one `Superseded by NNNN`.
- **Orientation map:** Keep [.agents/INDEX.md](.agents/INDEX.md) as a pointer-only map (links + 1-line summary, no duplicated rules); update it whenever a rule topic/file, hook, skill, guide, or ADR is added, removed, or changes status.
- **Opt-in reference docs:** Treat `.agents/docs/` as opt-in reference—do not read files there proactively unless the user mentions them or asks to update them (keeps fresh sessions unbiased).

## Step-by-Step Execution

- **Agree before starting a step:** Before beginning any non-trivial step, slice, or feature, propose a brief mini-contract in chat (**Next step**, **Done when**, **Out of scope**, plus **Open decisions** / **Planned commits** only when relevant) and wait for user confirmation before editing or coding. *(Skip for trivial fixes or pure Q&A.)*
- **Slice specs (lightweight SDD):** Before implementing a roadmap slice, draft and get approval on a concise spec in `docs/releases/v<N>/specs/slice-N-<slug>.md` (contracts, invariants & edge cases, Given/When/Then acceptance scenarios, out of scope—keep the 80/20 ownership split in the chat mini-contract, not in committed specs), commit it on the slice branch, then implement and verify against it; mark `Status: Implemented`, link it from `docs/releases/v<N>/ROADMAP.md`, and freeze it when done.
- **Incremental green commits:** Implement capability slices bottom-up one complete layer at a time (e.g., DB migration + constraint tests → domain module + unit tests → API + integration tests), committing each layer on the slice branch once tests are green instead of scaffolding all layers with broken stubs at once.
- **Living-docs sync & graduation:** Graduate lasting truth out of finished slices into its single permanent home—update `docs/DATA_MODEL.md` when migrations or lock/tx boundaries change, `docs/EVENTS.md` when domain events or listeners change, `docs/decisions/` for major trade-offs, `docs/OVERVIEW.md` when adding a bounded context or release, and `README.md` at release milestones; when starting a new release `v<N>`, create its roadmap/specs under `docs/releases/v<N>/` and graduate any cross-release policies or contracts into permanent living docs.
- **Comment discipline:** Add a 1-line "why" or ADR pointer comment only where intent is non-obvious (e.g., `@Transactional` boundaries, locking queries); avoid spraying roadmap/hotspot IDs across production code.
- **Self-contained wording:** Never leak ad-hoc chat labels (e.g., `Option B1`) into specs, code comments, or commit messages—use explicit policy names or terms defined in permanent docs/ADRs.
- **Slice-close lookback & notes hints:** Flag notable trade-offs/gotchas briefly during implementation; before closing a slice, verify all tests & spec scenarios, mark the spec `Implemented` + link it from `docs/releases/v<N>/ROADMAP.md`, and offer 1–3 concise takeaways for the user to optionally capture in local `NOTES.local.md`.

## Session Handoff

- **Rolling local handoff:** When pausing mid-step or ending a session for continuation, overwrite `.agents/HANDOFF.md` (git-ignored) rather than maintaining a growing session log.
- **Safe stopping points:** Stop at a clean boundary (after a commit or between conceptual sub-stages) rather than leaving unexplained half-edits; note `git status` if anything remains uncommitted.
- **Handoff structure:** Keep it concise with: **Active Step**, **Where We Stopped**, **Decisions & Open Questions**, **Next Action**, and **Files to Read** (explicit paths so the next session loads only what is needed).
- **Opt-in resume:** Do not read `.agents/HANDOFF.md` proactively in a fresh session unless the user asks to resume from it (keeps fresh sessions unbiased by default).

## Engineering Ownership (80/20 Split)

Preserve real engineering ownership over core backend guarantees instead of letting AI write everything:

- **AI accelerates the boring 80%:** Handle boilerplate (`pom.xml`, Testcontainers setup, Java `record` DTOs, Flyway templates, test data builders), trade-off sparring, and adversarial code review.
- **User writes the critical 20% by hand:** Do not auto-implement or overwrite domain invariants, SQL schema constraints, core business logic, `@Transactional` boundaries, locking queries, or failure-mode fixes unless the user explicitly asks.
- **Explain before fixing:** When a test or transaction fails, explain *why* it failed and guide debugging instead of jumping straight to patching the code.
- **Failure-mode slice progression:** For concurrency, idempotency, or state-machine slices, leave real engineering progression in Git history (*naive implementation → failing proof test → fix turning test green*).

## Module Package Layout

- **Public API at module root:** Place facades, read views, public enums, exceptions, and cross-module events directly in `com.sylmel.<module>` (Spring Modulith's default public API).
- **Private internals under `internal/`:** Keep implementations, entities, repositories, controllers, and module-internal events under `com.sylmel.<module>.internal` (enforced by `ModularityTest`).
- **Subpackage vocabulary:** Inside `internal/`, use `web/` (controllers + HTTP DTOs), `application/` (services, tx helpers, listeners, schedulers, internal events), `domain/` (JPA entities, repositories, persisted enums), and `gateway/` (external ACL ports/adapters). Always separate `web/` when a module exposes HTTP; small cores (≤ 5 classes) may stay flat in `internal/`. Keep `domain/` free of `web/` imports, and mirror subpackages in `src/test/java` for unit tests.
- **Visibility inside `internal/`:** Keep classes/methods package-private when used only within the same subpackage; make them `public` when shared across `internal/*` subpackages (`ModularityTest` enforces module boundaries).

## Backend & Testing Guardrails

- **Row locking & post-lock clock:** Lock rows via `SELECT ... FOR UPDATE` on all read-modify-write state transitions (including low-traffic admin endpoints), capture `clock.instant()` *after* lock acquisition, and lock multiple rows in deterministic sorted order (`sku ASC`) to prevent deadlocks.
- **Deterministic concurrency tests:** Never use `Thread.sleep(...)` to wait for a PostgreSQL row lock—poll `pg_stat_activity` (`wait_event_type = 'Lock'`) in a bounded loop; pair burst integration tests with a focused service unit test whenever a fallback/catch branch depends on thread-scheduling timing.
- **Fail-fast secrets & test config:** Never keep default secret fallbacks in base `application.yml`—isolate local defaults in `application-local.yml` and test overrides in `src/test/resources/application.properties` (not `application.yml`, which shadows main).
- **Pre-PR local review:** Run `coderabbit review --committed --base main` (or `--uncommitted`) locally before pushing non-trivial branches.
