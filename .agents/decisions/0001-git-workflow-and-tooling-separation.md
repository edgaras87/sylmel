# ADR 0001: Git Workflow & Tooling Separation

- **Status:** Provisional
- **Date:** 2026-12-07

## Context

This repository is starting from scratch and will be worked on with AI coding agents (Antigravity CLI, IntelliJ IDEA agent sessions, and potentially other agents/models). Without early boundaries:

- Agent rules, guides, and IDE-generated artifacts blur into product code and documentation.
- Autonomous commits can bundle unrelated changes or produce noisy history.
- Tool-specific config folders risk duplicating rules when switching between models or agent tools.

## Decision

1. **Cross-tool root rules (`AGENTS.md`) + isolated tooling (`.agents/`):**
   Keep universal active rules in root `AGENTS.md` instead of a tool-specific file like `GEMINI.md` so multiple agent tools can share one source of truth. Place agent-only docs and tooling records under `.agents/` (e.g., `.agents/docs/`, `.agents/decisions/`) rather than product `docs/`.
2. **Reserved non-product commit scopes (`agents`, `git`, `repo`):**
   Use Conventional Commits with reserved scopes for tooling/harness changes and forbid mixing them with project-truth commits. Keep product scopes optional for now to avoid inventing a rigid module taxonomy before the codebase takes shape.
3. **Human-confirmed atomic commits:**
   Agents stage completed logical changes and propose commit messages in chat, committing only after explicit confirmation.
4. **Zero-dependency Git hook (`.githooks/commit-msg`):**
   Enforce Conventional Commits in Git itself rather than via `.agents/hooks.json` (agent-only) or Node/Python linter stacks (`commitlint`/`husky`), so validation is lightweight and identical for humans, IDEs, and any AI agent.
5. **Ignore IDE-regenerated system skills (`skills/system/`):**
   Treat auto-generated built-in agent skill copies like `.idea/`—machine/tool state rather than project truth—while keeping custom project skills tracked.

## Consequences

- **Positive:** Clean, filterable history separating product work from agent/repo plumbing; zero duplicate rule files across tools; no runtime dependencies for commit validation.
- **Tradeoffs:** Fresh clones require one command (`git config core.hooksPath .githooks`) to activate commit-msg validation; if Claude Code is later used alongside Antigravity for custom skills, `.claude/` paths will need bridging (e.g., `@AGENTS.md` or a symlink).
