# PR, CI & Automated Code Review Guide (Draft)

> Personal reference for running a real-team GitHub Pull Request + GitHub Actions CI (+ optional CodeRabbit) workflow without unnecessary overhead. Refine after your first real PR cycle.

---

## 1. Standard Slice / Feature Loop (Branch → PR → CI → Merge → Pull)

1. **Start from an up-to-date `main`:**
   ```bash
   git checkout main
   git pull
   git checkout -b feat/<slug>
   ```
2. **Work and commit incrementally** on the branch (keeping each layer green locally with `mvn test`). *(If iterative edits got noisy, optionally run [§2 Safe Pre-Push Commit Refinement](#2-safe-pre-push-commit-refinement-optional) before pushing.)*
3. **Push the branch to GitHub:**
   ```bash
   git push -u origin feat/<slug>
   ```
   *(On subsequent pushes on the same branch, plain `git push` is enough.)*
4. **Open a Pull Request on GitHub** (`feat/<slug>` → `main`):
   - **GitHub Actions CI** runs automatically on the PR's `HEAD` commit (`mvn test` including Testcontainers + `ModularityTest`).
   - If **CodeRabbit** is installed, it posts a PR summary and inline review comments.
5. **Review, fix if needed, and merge:**
   - Wait for CI checks to turn **green**.
   - Triage any automated review comments; if you make a follow-up commit, `git push` again and wait for CI to re-run green.
   - Click **Merge** on GitHub (regular merge commit preserves slice commit history; squash merge collapses the branch into one commit—regular merge is nicer when you want to keep `test (red) → fix (green)` history).
   - Delete the remote branch on GitHub.
6. **Sync your local repo:**
   ```bash
   git checkout main
   git pull
   git branch -d feat/<slug>
   ```

---

## 2. Safe Pre-Push Commit Refinement (Optional)

Use this **only on an unpushed, local-only branch** when iterative edits produced noisy back-to-back commits on the same files (e.g., polishing docs 3 times).

**When NOT to use it:**
- **Never** rewrite commits already pushed to a shared branch.
- **Never** squash intentional failure-mode progressions (`naive → failing proof test (red) → fix (green)`).

### 5-Step Safety Playbook (Backup → Soft-Reset → Regroup → Prove → Cleanup)

**Precondition:** Ensure your working tree is clean (`git status --porcelain` is empty — commit or stash any uncommitted edits first, since `backup/<branch-slug>` only records committed state). If you want to incorporate newer commits from `main`, **rebase onto `main` first** (before creating the comparison backup below, so `backup/<branch-slug>` matches the rebased tree).

1. **Create a safety backup branch** at your current (post-rebase) tip:
   ```bash
   git branch backup/<branch-slug>
   ```
2. **Soft-reset to the branch's merge-base with `main`** (keeps all working-tree changes intact, just unstaged, without reverting newer commits if `main` has moved ahead):
   ```bash
   git reset --soft "$(git merge-base main HEAD)"
   git reset HEAD
   ```
3. **Re-stage and commit cleanly by logical scope** (keeping `ci:`, product `feat:`/`fix:`/`docs:`, and `docs(agents):` separate):
   ```bash
   git add <files-for-commit-1> && git commit -m "<type>(<scope>): <subject>"
   # repeat per logical commit
   ```
4. **Prove byte-for-byte identity against the backup** (must output **0 lines**):
   ```bash
   git diff backup/<branch-slug>..HEAD
   ```
5. **Delete the temporary backup branch** once verified:
   ```bash
   git branch -D backup/<branch-slug>
   ```
   *(If anything went wrong at step 3–4, restore instantly with `git reset --hard backup/<branch-slug>` — safe because you started from a clean working tree.)*

---

## 3. How CI Interacts with Failing Proof-Test Commits

For concurrency, idempotency, or state-machine slices, we deliberately preserve the progression:
`naive code → failing proof test (red) → fix turning test green`.

- **GitHub Actions runs on the `HEAD` commit of each push**, not on intermediate commits.
- **Recommended flow on a feature branch:**
  1. Commit `test: prove <failure mode>` locally *(red)*.
  2. Commit `fix: harden <failure mode>` locally *(green)*.
  3. Run `git push` after the fix commit → CI runs on the fix commit → **green**, while both commits stay visible in Git history.
- **If you push the failing test commit first (optional):** CI turns red on the PR (proving the bug on GitHub), then pushing the fix turns the PR green before merge.
- **Rule for `main`:** Never push a failing commit as `HEAD` on `main`. Always merge only when the PR is green.

---

## 4. GitHub Actions CI vs. CodeRabbit (Two Different Jobs)

| Tool | Role on a PR | Type |
| :--- | :--- | :--- |
| **GitHub Actions (CI)** | Compiles the project and runs all unit, Flyway, Testcontainers, and Spring Modulith tests on a clean Linux runner. | **Hard pass/fail gate** (deterministic truth) |
| **CodeRabbit** | GitHub App that reads the PR diff, summarizes changes, and leaves inline review comments on potential bugs, edge cases, or style issues. | **Advisory reviewer** (second pair of eyes) |

### Tips for Using CodeRabbit
- Free for public GitHub repositories (enable via GitHub Marketplace — no repo config file required unless you want custom rules later).
- **Treat it like a human reviewer, not an authority:**
  - **Accept** genuine catches (missing null checks, lock-order slips, subtle edge cases, unclear names).
  - **Ignore / resolve** noisy nitpicks or suggestions that contradict project ADRs or `AGENTS.md` (e.g., over-abstracting a small module).
- Never rely on CodeRabbit instead of CI—CI is the objective gate; CodeRabbit is an optional extra lens.

---

## 5. What to Skip (Avoid Over-Engineering)

- **Skip CD (auto-deploy to cloud)** for headless backend portfolio milestones (`v1`)—maintenance drag with little extra interview signal.
- **Skip complex multi-stage pipelines**—one clean `.github/workflows/ci.yml` (Java 21 + Maven cache + `mvn test` on `push` to `main` and `pull_request`) gives 95% of the value.

---

## 6. Related Ecosystem Tools (At a Glance)

- **High-signal, low-effort (optional in `v2`):**
  - **GitHub Branch Protection** *(repo settings)* — requires CI green before merging PRs and blocks direct pushes to `main`.
  - **Dependabot** *(built into GitHub)* — opens automatic PRs for Maven dependency security updates.
  - **Dockerfile + CI `docker build`** — proves the Spring Boot app packages cleanly as a container without paying for cloud hosting.
  - **Spotless / Checkstyle / SpotBugs** — Maven formatting/static-analysis plugins run in CI (useful on teams; optional solo).
- **Recognize by name, skip for Sylmel:**
  - **Jenkins / GitLab CI / CircleCI** — alternative CI runners (same pipeline-as-code concept as GitHub Actions; Jenkins is self-hosted).
  - **SonarQube / SonarCloud** — code-quality & coverage dashboard plugged into CI.
  - **Terraform / Kubernetes / ArgoCD** — cloud infra & CD tooling (separate DevOps track).

