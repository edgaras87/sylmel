# Preparation Roadmap

Personal pre-execution tracker for this project—records completed prep and the next 1–2 framing steps up to the handoff into `docs/ROADMAP.md`.

*(Workflow/tooling doc only, not project truth. See [INDEX.md](../INDEX.md).)*

## 1. Repo & Agent Harness Prep
- [x] Repo config, commit-msg hook, `AGENTS.md` rules, `.agents/INDEX.md`, and tooling ADRs (0001, 0002)

## 2. Project Framing
- [x] Choose core backend failure mode *(Concurrency & overselling: 50 threads fighting for the last 5 items)*
- [x] Choose domain where this failure happens *(LeafLab — small-batch botanical nutrition e-commerce stock)*
- [ ] Define bounded context & external systems *(what our service owns vs. external callers)*
- [ ] Decide core business policies *(e.g., temporary hold vs. immediate deduction, all-or-nothing vs. partial, cancellation rules)*
- *(Next steps added as we go → ends with `docs/OVERVIEW.md` + `docs/ROADMAP.md`, then switch to `docs/ROADMAP.md`.)*
