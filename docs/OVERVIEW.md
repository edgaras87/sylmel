# Sylmel — Product Overview

## Business Story & Core Problem

- **The business:** **Sylmel** is a direct-to-consumer European small-batch raw honey house sourcing single-origin seasonal harvests directly from micro-apiaries, sold in **EUR**.
- **Launch product & evolution:** Sylmel launches (`v1`) with **one flagship harvest**—**Black Forest Fir Honeydew (*Schwarzwald Tannenhonig*)**—pre-bottled in standard European **500g jars** so small harvests aren't split across multiple packaging runs (customers wanting more order `quantity > 1`). Later releases expand to additional European seasonal harvests, extra jar sizes based on customer demand, and multi-SKU orders.
- **The problem & ballpark scale:** European honey harvests follow 2–3 short seasonal bloom windows per year and depend directly on weather, yielding strictly finite batches (typically a few hundred 500g jars per harvest—once sold out, no more exists until next season). Batch sale announcements to a few thousand subscribers trigger bursty checkout spikes (e.g., 50+ concurrent shoppers racing to claim the last 5 jars of the same SKU). Overselling promises physical jars that do not exist, forcing refunds and eroding trust.

## Strategic DDD Map & Release Split

Sylmel is built as a **Modular Monolith evolved in layered releases** (`v1` core flow → later releases adding new bounded contexts and infrastructure only when justified).

> **Scope boundary:** Raw bulk honey intake, lab testing, and physical bottling happen offline (explicit non-goal). Sylmel's software begins once finished, countable SKUs (500g jars in `v1`) are ready to stock.

### Big-Picture Event Storming: Timeline, Actors & Hotspots

*Legend: 🟧 Domain Event · 🟨 Actor / Trigger · 🩷 External System · 🟥 Hotspot (🔥)*

```mermaid
flowchart TB
    subgraph S1["1. Before the Batch Sale"]
        direction LR
        A1["Operator"]:::actor -.-> E1["Harvest Batch Registered"]:::event --> E2["Stock Added"]:::event --> E3["Batch Sale Scheduled"]:::event --> E4["Subscribers Notified"]:::event --> E5["Batch Sale Opened"]:::event
        A4["Clock / Timer"]:::actor -.-> E5
        X1["Email Tool"]:::external -.-> E4
        E2 -.-> H12["🔥 H2: Stock miscount"]:::hotspot
        E5 -.-> H1["🔥 H1: Early / sold-out buy"]:::hotspot
    end

    subgraph S2["2. During the Batch Sale"]
        direction LR
        A2["Shopper"]:::actor -.-> E6["Checkout Started"]:::event --> E7["Stock Reserved"]:::event --> E8["Order Placed"]:::event --> E9["Payment Initiated"]:::event --> E10["Payment Succeeded"]:::event --> E11["Reservation Committed"]:::event --> E12["Order Confirmed"]:::event --> E13["Order Confirmation Sent"]:::event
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
| **H1** | Before Sale | Early / sold-out purchase attempt | Must reject checkout before `Batch Sale Opened` or when `availableQuantity == 0`. |
| **H2** | Before Sale | Stock count adjustment | Operator miscounts units or breaks a crate before the batch sale opens. |
| **H3** | During Sale | **Concurrent oversell spike** | 50+ shoppers racing for the last 5 units of the same SKU at the exact same instant. |
| **H4** | During Sale | Whale / bot hoarding | One buyer tries to buy out the harvest; needs per-order quantity cap (also keeps parcel within 1 EU box). |
| **H5** | During Sale | **Double-click / retry checkout** | Shopper or network retries checkout; must not double-reserve stock or create duplicate orders. |
| **H6** | During Sale | **Abandoned payment / expiry** | Shopper reserves stock and leaves; timed hold must expire and release units back to available stock. |
| **H7** | During Sale | **Duplicate payment webhook** | PSP delivers `Payment Succeeded` more than once; must confirm order/commit reservation once only. |
| **H8** | During Sale | **Late payment vs. expiry race** | Reservation expires and releases stock, then `Payment Succeeded` arrives seconds later (3DS delay). |
| **H9** | During Sale | Payment failed / cancelled | Card declined or 3DS cancelled → release reserved stock immediately. |
| **H10** | After Payment | Shipping fee / free-shipping policy | Flat EU shipping vs. free-over-€X threshold (business policy). |
| **H11** | After Payment | Cancellation before shipping | Buyer cancels after paying but before packing → refund + restock units. |
| **H12** | After Payment | Broken jar in transit / refund | EU law puts transit risk on Sylmel; refund or replace (note: replacement impossible if batch sold out). |

### Subdomains & Bounded Contexts

| Bounded Context | Subdomain Type | Owns |
| :--- | :--- | :--- |
| **Inventory** | **Core** | Finite 4-bucket stock counts per `sku` (`total`, `available`, `reserved`, `sold`), timed stock reservations, concurrency safety, expiry & release. |
| **Ordering** | **Core** | Order lifecycle, checkout orchestration, EUR totals, per-order cap, checkout idempotency, late-payment & cancellation rules. |
| **Catalog & Sales** | **Supporting** | Harvest batch metadata (origin, season, SKU, EUR price) and batch sale schedule / open-closed status. |
| **Fulfillment** | **Supporting** | Packing, EU carrier handoff, tracking numbers, delivery confirmation, and transit-damage claims. |
| **Payments** | **Generic** | Thin Anti-Corruption Layer (ACL) over external EU PSP (Stripe/Mollie): payment sessions, webhook verification, refunds. |
| **Notifications** | **Generic** | Transactional & sale-alert emails (batch sale open, order confirmation, tracking). |

### Context Map

*Legend: 🟦 Core · 🟩 Supporting · ⬜ Generic · 🩷 External System*

```mermaid
%%{init: {'flowchart': {'nodeSpacing': 40, 'rankSpacing': 55}}}%%
flowchart LR
    CAT["Catalog & Sales\n(Supporting)"]:::supporting
    INV["Inventory\n(Core)"]:::core
    ORD["Ordering\n(Core)"]:::core
    PAY["Payments\n(Generic / ACL)"]:::generic
    PSP["Stripe / Mollie"]:::external
    FUL["Fulfillment\n(Supporting)"]:::supporting
    CAR["DHL / DPD"]:::external
    NOTIF["Notifications\n(Generic)"]:::generic
    MAIL["Email Provider"]:::external

    CAT -->|"Initialize / read stock"| INV
    CAT -->|"Sale status & price"| ORD
    ORD -->|"Reserve / Commit / Release"| INV
    INV -.->|"ReservationExpired"| ORD

    ORD -->|"Initiate payment / Refund"| PAY
    PAY -.->|"PaymentSucceeded / Failed"| ORD
    PAY <-->|"ACL"| PSP

    ORD -.->|"OrderConfirmed"| FUL
    FUL <-->|"ACL"| CAR

    CAT -.->|"BatchSaleScheduled"| NOTIF
    ORD -.->|"OrderConfirmed"| NOTIF
    FUL -.->|"ParcelShipped"| NOTIF
    NOTIF --> MAIL

    classDef core fill:#1565c0,stroke:#64b5f6,color:#ffffff,stroke-width:2px
    classDef supporting fill:#00695c,stroke:#4db6ac,color:#ffffff,stroke-width:1.5px
    classDef generic fill:#455a64,stroke:#90a4ae,color:#ffffff,stroke-width:1.5px
    classDef external fill:#880e4f,stroke:#f06292,color:#ffffff,stroke-width:1.5px
```

- **Solid arrows (`-->`):** Synchronous module calls (e.g., `Ordering` → `Inventory` to reserve stock).
- **Dashed arrows (`-.->`):** Domain events (in-process in `v1`; promotable to Outbox/broker in later releases).
- **ACL (Anti-Corruption Layer):** Translates external provider APIs (Stripe/Mollie, DHL/DPD) into Sylmel's domain terms so third-party models never leak into Core.

### Ubiquitous Language

| Term | Context | Meaning | Code / DB Naming | Avoid saying |
| :--- | :--- | :--- | :--- | :--- |
| **Harvest Batch** | Catalog & Sales | One seasonal, single-origin raw honey harvest from a micro-apiary (e.g., *2026 Black Forest Fir Honeydew*). | `BatchSale` *(separate `HarvestBatch` in `v2+`)* | Product, Lot |
| **SKU** | Catalog / Inventory | One specific packaged sellable unit of a Harvest Batch (e.g., `BF-2026-500G` = one 500g jar; supports other formats later). | `sku` | Item, Unit |
| **Batch Sale** | Catalog & Sales | Public sale window for a finite Harvest Batch (`SCHEDULED` → `OPEN` → `CLOSED`). | `BatchSale` | Drop, Campaign |
| **Available Stock** | Inventory | Sellable units of a `SKU` currently free to reserve (distinct from reserved units). | `availableQuantity` on `Stock` | Count, Stock *(ambiguous)* |
| **Stock Reservation** | Inventory | Short-lived timed hold on `quantity` units of a `SKU` for one checkout attempt (`ACTIVE` → `COMMITTED` / `RELEASED` / `EXPIRED`). | `Reservation` | JarReservation, Lock |
| **Order** | Ordering | A shopper's EUR purchase request (`AWAITING_PAYMENT` → `CONFIRMED` / `CANCELLED`), bounded by the per-order cap. | `Order` | Cart, Transaction |
| **Idempotency Key** | Ordering | Client-supplied unique key per checkout attempt so retries return the same Order instead of double-reserving. | `idempotencyKey` | Key, Request ID |
| **Payment Session** | Payments | External EU PSP checkout/intent (Stripe/Mollie) handling 3DS/SCA payment asynchronously via webhook. | `PaymentSession` | Charge |
| **Parcel** | Fulfillment | One packed physical box handed to an EU carrier (DHL/DPD) with a tracking number. | `Parcel` | Package |

### Release Split (`v1` / `v2` / `v3`)

| Release | Goal & Contexts | Hotspots Addressed | Infrastructure |
| :--- | :--- | :--- | :--- |
| **`v1` — Core Batch Sale & Oversell Safety** *(Implemented)* | Single flagship 500g SKU, direct checkout (`quantity >= 1`).<br>• **`Inventory`** *(Core — full)*<br>• **`Ordering`** *(Core — full)*<br>• **`Catalog & Sales`** *(minimal: SKU metadata + manual open/close)*<br>• **`Payments`** *(thin stubbed PSP ACL + real idempotent webhook endpoint)* | **H1, H3, H4, H5, H6, H7, H8, H9**<br>*(Oversell spikes, per-order cap, double-click idempotency, reservation expiry, duplicate & late webhooks)* | Spring Boot + PostgreSQL only (in-process domain events, no broker, no auth). |
| **`v2` — Multi-SKU, Fulfillment & Reliable Eventing** | Multiple seasonal harvests, extra formats/jar sizes (discrete SKUs), multi-SKU checkout (deadlock-free multi-row locking), scheduled batch sales.<br>• Add **`Fulfillment`** & **`Notifications`** contexts. | **H10, H11, H12**<br>*(Shipping fee policy, pre-ship cancel/restock, transit-damage refund)* + multi-SKU deadlock safety | Layer in **Transactional Outbox** + async worker/broker + sandbox PSP/carrier adapters. |
| **`v3` — Accounts, Ops & Observability** | Customer accounts & operator auth (per-customer limits across orders), waitlists, stock adjustments, post-delivery review prompts. | **H2** *(stock adjustments)* + cross-order hoarding | Auth/RBAC + metrics, tracing, dashboards. |

*See [ROADMAP.md](releases/v1/ROADMAP.md), [DATA_MODEL.md](DATA_MODEL.md), and [EVENTS.md](EVENTS.md) for the implemented `v1` details.*
