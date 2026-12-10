# Backend Portfolio Playbook

Personal reference notes on building a backend portfolio project that proves real engineering judgment.

*(Non-binding reference only—not active rules. Active ownership and workflow rules live in [`AGENTS.md`](../../AGENTS.md). Untested later sections are intentionally kept abstract and will be refined from real practice.)*

---

## 1. Core Mindset: Proof of Judgment, Not Typing

A portfolio repository serves as the syllabus for technical interviews—not proof that you typed boilerplate:

- **Survive "two layers deep" questioning:** Be able to defend tradeoffs when constraints change live.
- **Leave real progression in Git history:** Prefer *naive implementation → failing automated proof test → fix turning test green* over a single polished commit.
- **Record rejected alternatives:** Capture *why* major choices beat alternatives (via ADRs) instead of only showing the final code.
- **Keep engineering ownership (80/20 split):** Delegate boilerplate, trade-off sparring, and review; write core invariants, schema constraints, transaction boundaries, and failure-mode fixes by hand. *(See [`AGENTS.md`](../../AGENTS.md#engineering-ownership-8020-split).)*

---

## 2. Simulated Problem Framing (Portfolio vs. Real World)

In industry, an existing business reveals real failures to solve. In a portfolio project, we intentionally simulate the problem context first, then do real requirements analysis inside it:

1. **Choose a core backend failure mode** that breaks a naive implementation and can be proven with an automated test.
2. **Choose a realistic domain** where that failure naturally occurs—recognizing that domain details shape the actual technical solution.
3. **Define the bounded context & external systems:** Decide what our service owns vs. what stays outside as external callers, and cut unrelated features (auth, UI, dashboards, notifications).
4. **Decide core business policies:** Clarify the domain rules that real invariants will come from.
5. **Lock in operating assumptions & stack** before writing code so technical choices fit real constraints rather than hype.

---

## 3. Execution & Invariants *(Abstract — To Refine in Practice)*

- **Start with a walking skeleton:** Boot the app, database, migrations, and one passing integration test before adding domain logic.
- **Build in vertical slices:** Deliver one end-to-end flow at a time rather than horizontal layers across the whole app.
- **Derive invariants just-in-time per slice:** Look at the state a slice mutates, pressure-test it against real-world failure pressures (concurrency, retries, ordering, time), identify forbidden states, and enforce them in code and the database—then verify with failing-first tests.

---

## 4. Finalization & Packaging *(Abstract — To Refine in Practice)*

- **Keep `README.md` scannable in ~60 seconds:** Problem & bounded scope, core invariants (what / why / how enforced), key tradeoffs, and a simple way to run the service and proof tests locally.
- **Link deeper rationale** (ADRs, design notes) from the README rather than crowding it.