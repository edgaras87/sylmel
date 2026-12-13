# Preparation Roadmap

Personal pre-execution tracker for this project—records completed prep and the next 1–2 framing steps up to the handoff into `docs/ROADMAP.md`.

*(Workflow/tooling doc only, not project truth. See [INDEX.md](../INDEX.md).)*

## 1. Repo & Agent Harness Prep
- [x] Repo config, commit-msg hook, `AGENTS.md` rules, `.agents/INDEX.md`, and tooling ADRs (0001, 0002)

## 2. Project Framing
- [x] Choose core backend failure mode *(Concurrency & overselling: bursty checkout spikes for finite batch stock)*
- [x] Choose domain where this failure happens *(LeafLab — small-batch botanical nutrition e-commerce)*
- [ ] Strategic DDD framing *(Subdomains, Bounded Contexts, Context Map, Ubiquitous Language, and `v1` vs. `v2`/`v3` release split → update `docs/OVERVIEW.md`)*
- [ ] Decide `v1` core business policies & operating assumptions *(e.g., hold vs. immediate deduction, payment webhook lifecycle, stack)*
- *(Next steps added as we go → ends with `docs/OVERVIEW.md` + `docs/ROADMAP.md`, then switch to `docs/ROADMAP.md`.)*
