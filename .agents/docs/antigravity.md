# Antigravity CLI (`agy`) Quick-Reference Manual

A personal cheat sheet for working with **Antigravity** in the terminal (`agy`).

---

## 1. How Antigravity Works

Antigravity is an autonomous, terminal-first coding agent operating directly in your repository in an iterative loop:

1. **Explore** — Reads and searches files in your workspace on its own (no need to paste whole files).
2. **Edit** — Creates and modifies code directly.
3. **Verify** — Runs shell commands, builds, linters, and tests, fixing failures as they come up.
4. **Orchestrate** — Spawns subagents, background tasks, or multi-agent workflows for larger jobs.

### Basic CLI Controls

| Action | Command / Shortcut |
| :--- | :--- |
| Launch CLI | `agy` |
| Continue most recent session | `agy -c` (or `agy --continue`) |
| Resume a specific session | `agy -r <conversation-id>` |
| List saved sessions & IDs | `agy conversations list` |
| View CLI release notes / updates | `agy changelog` |
| Show CLI flags & subcommands | `agy --help` |
| List all slash commands in session | `/help` |
| Exit CLI | `/exit`, `/quit`, or `Ctrl+D` twice |
| Global CLI settings | `~/.gemini/antigravity-cli/settings.json` |

---

## 2. Regular Files vs. Artifacts (`/artifact`)

- **Regular repo files** (like this file): Live in your project directory, persist across all sessions, and can be committed to Git. Ask the agent to create/edit them directly.
- **Artifacts**: Structured Markdown documents (implementation plans, reports, walkthroughs) that the agent creates automatically inside its own session storage directory—not in your repo.
  - You don't call `/artifact` to create one; the agent creates them when useful.
  - You run `/artifact` in the CLI to **view or review** an artifact the agent created.

---

## 3. Useful Slash Commands

| Command | When to use it |
| :--- | :--- |
| `/help` | See all available slash commands and shortcuts. |
| `/plan` | Complex tasks that need careful step-by-step planning before editing code. |
| `/grill-me` | Interactive interview where the agent asks questions to nail down ambiguous design decisions up front. |
| `/goal` | Long-running tasks where you want the agent to be extra thorough and not stop until the goal is fully verified. |
| `/boost` | Hard coding or research problems that benefit from deeper thinking, multiple perspectives, and rigorous verification. |
| `/teamwork` | Large projects suited for a team of agents working together. |
| `/learn` | After correcting the agent or solving a tricky repo setup, save the lesson persistently for future sessions. |
| `/compact` | Summarize/compact a long conversation to free up context window space. |
| `/schedule` | Run an instruction on a recurring schedule (cron) or set a one-time timer. |
| `/browser` | Tasks involving web browsing or interacting with web apps. |
| `/artifact` | View/review artifacts created in the current conversation. |

---

## 4. Similarities & Differences vs. Claude Code

### Similarities

- Same terminal-first agent loop: reads repo, edits files, runs commands/tests, iterates until done.
- Comparable customization primitives:
  - **Rules** (analogous to `CLAUDE.md`) for persistent project/user instructions.
  - **Skills** for reusable playbooks and workflows.
  - **Hooks**, **Plugins**, and **MCP servers** for custom tooling and integrations.
- Subagents for offloading research or parallel work without polluting the main context.
- Slash commands and context compaction (`/compact`).

### Key Differences

- **Sandboxed-by-default terminal**: Shell commands run inside a local sandbox by default (full read/write in your workspace and `/tmp`, no network or outside-workspace access). Local builds, tests, and read-only git checks run smoothly with fewer prompts; commands needing network (e.g., package installs, `git push`) or external files ask for approval first.
- **Built-in workflow modes**: Dedicated slash modes like `/grill-me`, `/goal`, `/boost`, `/learn`, and `/schedule`.
- **Artifacts & live step checklists**: Multi-step tasks show live progress checklists and can output standalone Markdown plans/reports viewable via `/artifact`.
- **Rich multi-agent orchestration**: Supports subagents (including isolated repo workspaces), Python-scripted parallel/pipeline workflows, and multi-agent teams (`/teamwork`).
- **Cross-surface ecosystem**: Rules, skills, and MCP setups carry over across Antigravity CLI, IDE, and desktop app.

---

## 5. Project Customization Layout (`AGENTS.md` & `.agents/`)

| Purpose | Antigravity (`agy`) | Claude Code |
| :--- | :--- | :--- |
| Root project rules (entry file) | `AGENTS.md` (or `GEMINI.md`) | `CLAUDE.md` |
| Subdirectory-scoped rules | `subdir/AGENTS.md` | `subdir/CLAUDE.md` |
| Project customization folder | `.agents/` (also accepts `.agent/`) | `.claude/` |
| Split / modular rule files | `.agents/rules/*.md` | `.claude/rules/*.md` |
| On-demand skills (playbooks) | `.agents/skills/<name>/SKILL.md` | `.claude/skills/<name>/SKILL.md` |
| Agent lifecycle hooks | `.agents/hooks.json` | `.claude/settings.json` |
| Agent reference docs (non-product) | `.agents/docs/*.md` | — |
| Global config (all repos) | `~/.gemini/config/` (rules, skills, `mcp_config.json`) | `~/.claude/` |

### Portability & Scaling Rules

- **Single source of truth:** Keep universal repo rules in root [AGENTS.md](../../AGENTS.md)—it works across Antigravity, JetBrains Junie, Codex, Cursor, and others. (If you also use Claude Code alongside it, a 1-line `CLAUDE.md` containing `@AGENTS.md` avoids duplicating rules. Note that Claude Code ignores `.agents/` and scans `.claude/` instead.)
- **Keep `AGENTS.md` concise:** Only add rules that prevent real mistakes. As the repo grows, move area-specific rules to nested `subdir/AGENTS.md` files and occasional multi-step procedures to `.agents/skills/<name>/SKILL.md` (loaded on demand).
- **Hard enforcement stays tool-agnostic:** Git hooks (like [.githooks/commit-msg](../../.githooks/commit-msg)) enforce conventions identically for humans and every AI agent.

---

## 6. IntelliJ IDEA Agent UI vs. Terminal (`agy`)

- **Same engine underneath:** IntelliJ IDEA connects to the exact same `agy` engine via **ACP** (`agy acp`), loading the exact same `AGENTS.md`, `.agents/`, `~/.gemini/config/`, and Git hooks.
- **When to use which:**
  - **IDEA Agent UI:** Best while actively coding—clickable file links open in editor tabs, visual diffs, easy context sharing with open files.
  - **Terminal (`agy`):** Lightweight, keyboard-first, works over SSH/tmux, immediate access to all CLI flags and TUI shortcuts.
- **Switching between them:**
  - **IDEA → Terminal:** Run `agy -c` (or `agy conversations list` + `agy -r <id>`) in any terminal, including IntelliJ's built-in Terminal tab.
  - Avoid messaging the *same* session from both UIs simultaneously; finish in one, then resume in the other.
  - IDE-generated system skills under `skills/system/` are ignored via [.gitignore](../../.gitignore).

---

## 7. Tips for Working Effectively

1. **Give clear goals and "done" criteria.** Say *what* you want and how to verify it (e.g., which tests should pass, constraints to respect) rather than dictating every line change.
2. **Plan before big edits.** Use `/plan` or `/grill-me`—or simply say *"research first, don't edit yet"*—before major refactors or new features.
3. **Keep context focused.** Start a fresh session for unrelated tasks, or run `/compact` when a thread gets long.
4. **Persist repo knowledge once.** When you correct a convention or figure out a tricky build/test command, use `/learn` (or ask the agent to add a project rule/skill) so it carries over to future sessions.
5. **Steer early.** You can interrupt or redirect the agent at any time if its approach drifts from what you want.
