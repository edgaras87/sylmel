# Sylmel — Product Overview

## Business Story & Core Problem

- **The business:** **Sylmel** is a direct-to-consumer European small-batch raw honey house sourcing single-origin seasonal harvests directly from micro-apiaries, sold in **EUR**.
- **Launch product & evolution:** Sylmel launches (`v1`) with **one flagship harvest**—**Black Forest Fir Honeydew (*Schwarzwald Tannenhonig*)**—pre-bottled in standard European **500g jars** so small harvests aren't split across multiple packaging runs (customers wanting more order `quantity > 1`). Later releases expand to additional European seasonal harvests, extra jar sizes based on customer demand, and multi-SKU orders.
- **The problem & ballpark scale:** European honey harvests follow 2–3 short seasonal bloom windows per year and depend directly on weather, yielding strictly finite batches (typically a few hundred 500g jars per harvest—once sold out, no more exists until next season). Drop announcements to a few thousand subscribers trigger bursty checkout spikes (e.g., 50+ concurrent shoppers racing to claim the last 5 jars of the same SKU). Overselling promises physical jars that do not exist, forcing refunds and eroding trust.

## Strategic DDD Map & Release Split *(Next Step)*

Sylmel will be built as a **Modular Monolith evolved in layered releases** (`v1` core flow → later releases adding new bounded contexts and infrastructure only when justified).

*(To be filled in via Big-Picture Event Storming: Ubiquitous Language, Subdomains, Bounded Contexts, Context Map, and `v1` / `v2` / `v3` release placement.)*
