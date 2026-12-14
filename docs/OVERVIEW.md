# Sylmel — Product Overview

## Business Story & Core Problem

- **The business:** **Sylmel** is a direct-to-consumer European small-batch raw honey house sourcing single-origin seasonal harvests directly from micro-apiaries, sold in **EUR**.
- **Launch product & evolution:** Sylmel launches (`v1`) with **one flagship harvest**—**Black Forest Fir Honeydew (*Schwarzwald Tannenhonig*)**—pre-bottled in standard European **500g jars** so small harvests aren't split across multiple packaging runs (customers wanting more order `quantity > 1`). Later releases expand to additional European seasonal harvests, extra jar sizes based on customer demand, and multi-SKU orders.
- **The problem & ballpark scale:** European honey harvests follow 2–3 short seasonal bloom windows per year and depend directly on weather, yielding strictly finite batches (typically a few hundred 500g jars per harvest—once sold out, no more exists until next season). Drop announcements to a few thousand subscribers trigger bursty checkout spikes (e.g., 50+ concurrent shoppers racing to claim the last 5 jars of the same SKU). Overselling promises physical jars that do not exist, forcing refunds and eroding trust.

## Strategic DDD Map & Release Split *(In Progress)*

Sylmel will be built as a **Modular Monolith evolved in layered releases** (`v1` core flow → later releases adding new bounded contexts and infrastructure only when justified).

> **Scope boundary:** Raw bulk honey intake, lab testing, and physical bottling happen offline (explicit non-goal). Sylmel's software begins once finished, countable 500g jars are ready to stock.

### Big-Picture Event Storming — Pass 1: Happy-Path Timeline

```mermaid
flowchart TB
    subgraph S1["1. Before the Drop"]
        direction LR
        E1["Harvest Batch Registered"]:::event --> E2["Jars Stocked"]:::event --> E3["Drop Scheduled"]:::event --> E4["Subscribers Notified"]:::event --> E5["Drop Opened"]:::event
    end

    subgraph S2["2. During the Drop"]
        direction LR
        E6["Checkout Started"]:::event --> E7["Jars Reserved"]:::event --> E8["Order Placed"]:::event --> E9["Payment Initiated"]:::event --> E10["Payment Succeeded"]:::event --> E11["Reservation Committed"]:::event --> E12["Order Confirmed"]:::event --> E13["Order Confirmation Sent"]:::event
    end

    subgraph S3["3. After Payment"]
        direction LR
        E14["Packing Started"]:::event --> E15["Parcel Packed"]:::event --> E16["Parcel Shipped"]:::event --> E17["Tracking Notification Sent"]:::event --> E18["Parcel Delivered"]:::event
    end

    S1 --> S2 --> S3

    classDef event fill:#b85000,stroke:#ff9800,color:#ffffff,stroke-width:1.5px
```

*(Next passes to add: Actors/Triggers & Hotspots 🔥 → Pivotal Events & Clusters → Subdomains → Bounded Contexts & Context Map → Ubiquitous Language → `v1`/`v2`/`v3` Release Split.)*
