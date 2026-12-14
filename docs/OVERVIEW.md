# Sylmel — Product Overview

## Business Story & Core Problem

- **The business:** **Sylmel** is a direct-to-consumer European small-batch raw honey house sourcing single-origin seasonal harvests directly from micro-apiaries, sold in **EUR**.
- **Launch product & evolution:** Sylmel launches (`v1`) with **one flagship harvest**—**Black Forest Fir Honeydew (*Schwarzwald Tannenhonig*)**—pre-bottled in standard European **500g jars** so small harvests aren't split across multiple packaging runs (customers wanting more order `quantity > 1`). Later releases expand to additional European seasonal harvests, extra jar sizes based on customer demand, and multi-SKU orders.
- **The problem & ballpark scale:** European honey harvests follow 2–3 short seasonal bloom windows per year and depend directly on weather, yielding strictly finite batches (typically a few hundred 500g jars per harvest—once sold out, no more exists until next season). Drop announcements to a few thousand subscribers trigger bursty checkout spikes (e.g., 50+ concurrent shoppers racing to claim the last 5 jars of the same SKU). Overselling promises physical jars that do not exist, forcing refunds and eroding trust.

## Strategic DDD Map & Release Split *(In Progress)*

Sylmel will be built as a **Modular Monolith evolved in layered releases** (`v1` core flow → later releases adding new bounded contexts and infrastructure only when justified).

> **Scope boundary:** Raw bulk honey intake, lab testing, and physical bottling happen offline (explicit non-goal). Sylmel's software begins once finished, countable 500g jars are ready to stock.

### Big-Picture Event Storming — Pass 1 & 2: Timeline, Actors & Hotspots

*Legend: 🟧 Domain Event · 🟨 Actor / Trigger · 🩷 External System · 🟥 Hotspot (🔥)*

```mermaid
flowchart TB
    subgraph S1["1. Before the Drop"]
        direction LR
        A1["Operator"]:::actor -.-> E1["Harvest Batch Registered"]:::event --> E2["Jars Stocked"]:::event --> E3["Drop Scheduled"]:::event --> E4["Subscribers Notified"]:::event --> E5["Drop Opened"]:::event
        A4["Clock / Timer"]:::actor -.-> E5
        X1["Email Tool"]:::external -.-> E4
        E2 -.-> H12["🔥 H2: Stock miscount"]:::hotspot
        E5 -.-> H1["🔥 H1: Early / sold-out buy"]:::hotspot
    end

    subgraph S2["2. During the Drop"]
        direction LR
        A2["Shopper"]:::actor -.-> E6["Checkout Started"]:::event --> E7["Jars Reserved"]:::event --> E8["Order Placed"]:::event --> E9["Payment Initiated"]:::event --> E10["Payment Succeeded"]:::event --> E11["Reservation Committed"]:::event --> E12["Order Confirmed"]:::event --> E13["Order Confirmation Sent"]:::event
        X2["PSP: Stripe / Mollie"]:::external -.-> E10
        E7 -.-> H35["🔥 H3–H5: Oversell / Cap / Double-click"]:::hotspot
        E9 -.-> H69["🔥 H6, H9: Abandoned / Failed payment"]:::hotspot
        E10 -.-> H78["🔥 H7–H8: Duplicate / Late webhook"]:::hotspot
    end

    subgraph S3["3. After Payment"]
        direction LR
        A3["Operator"]:::actor -.-> E14["Packing Started"]:::event --> E15["Parcel Packed"]:::event --> E16["Parcel Shipped"]:::event --> E17["Tracking Notification Sent"]:::event --> E18["Parcel Delivered"]:::event
        X3["Carrier: DHL / DPD"]:::external -.-> E18
        E14 -.-> H1011["🔥 H10–H11: Shipping fee / Pre-ship cancel"]:::hotspot
        E18 -.-> H12b["🔥 H12: Broken jar / Refund"]:::hotspot
    end

    S1 --> S2 --> S3

    classDef event fill:#b85000,stroke:#ff9800,color:#ffffff,stroke-width:1.5px
    classDef actor fill:#8c6d00,stroke:#ffd54f,color:#ffffff,stroke-width:1.5px
    classDef external fill:#880e4f,stroke:#f06292,color:#ffffff,stroke-width:1.5px
    classDef hotspot fill:#a31515,stroke:#ef5350,color:#ffffff,stroke-width:1.5px
```

#### Hotspots (🔥)

| ID | Phase | Hotspot | Why it matters |
| :--- | :--- | :--- | :--- |
| **H1** | Before Drop | Early / sold-out purchase attempt | Must reject checkout before `Drop Opened` or when `available == 0`. |
| **H2** | Before Drop | Stock count adjustment | Operator miscounts jars or breaks a crate before the drop opens. |
| **H3** | During Drop | **Concurrent oversell spike** | 50+ shoppers racing for the last 5 jars at the exact same instant. |
| **H4** | During Drop | Whale / bot hoarding | One buyer tries to buy out the harvest; needs per-order jar cap (also keeps parcel within 1 EU box). |
| **H5** | During Drop | **Double-click / retry checkout** | Shopper or network retries checkout; must not double-reserve jars or create duplicate orders. |
| **H6** | During Drop | **Abandoned payment / expiry** | Shopper reserves jars and leaves; timed hold must expire and release jars back to stock. |
| **H7** | During Drop | **Duplicate payment webhook** | PSP delivers `Payment Succeeded` more than once; must confirm order/commit reservation once only. |
| **H8** | During Drop | **Late payment vs. expiry race** | Reservation expires and releases jars, then `Payment Succeeded` arrives seconds later (3DS delay). |
| **H9** | During Drop | Payment failed / cancelled | Card declined or 3DS cancelled → release reserved jars immediately. |
| **H10** | After Payment | Shipping fee / free-shipping policy | Flat EU shipping vs. free-over-€X threshold (business policy). |
| **H11** | After Payment | Cancellation before shipping | Buyer cancels after paying but before packing → refund + restock jars. |
| **H12** | After Payment | Broken jar in transit / refund | EU law puts transit risk on Sylmel; refund or replace (note: replacement impossible if batch sold out). |

*(Next: review & refine Pass 2 → Pass 3 Pivotal Events & Clusters → Subdomains → Bounded Contexts & Context Map → Ubiquitous Language → `v1`/`v2`/`v3` Release Split.)*
