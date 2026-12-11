# LeafLab — Product Overview

## Business Story & Core Problem

- **The business:** **LeafLab** is a direct-to-consumer European wellness & whole-food nutrition store selling fresh, small-batch botanical formulations (plant proteins, natural electrolytes, herbal recovery teas, functional mushroom blends) in **EUR**.
- **The problem:** Because formulations are produced in small, strictly finite batches, high-demand drops create bursty checkout spikes (e.g., 50 concurrent shoppers attempting to claim the last 5 jars of a SKU). Overselling promises physical jars that do not exist and forces customer refunds and lost trust.

## Bounded Context & External Subdomains

This repository implements **only the Inventory Service**—the single bounded context inside LeafLab responsible for tracking sellable stock quantities and managing checkout stock holds/reservations.

```mermaid
flowchart LR
    subgraph LeafLab
        Ops["Warehouse / Ops"] -->|"add batch stock"| Inv["Inventory Service (OUR SERVICE)"]
        Checkout["Checkout Service"] -->|"reserve / confirm / cancel"| Inv
        Storefront["Storefront & Catalog"] -.->|"shows items & starts checkout"| Checkout
        Checkout -.->|"charges EUR"| Payments["Payments"]
        Checkout -.->|"packs & ships"| Fulfillment["Fulfillment & Shipping"]
    end

    style Inv fill:#2e7d32,stroke:#1b5e20,stroke-width:3px,color:#ffffff
```

- **External callers (solid arrows):** **Warehouse / Ops** (adds fresh batch stock) and **Checkout Service** (reserves, confirms, or cancels stock holds).
- **Surrounding subdomains (dashed arrows):** Storefront & Catalog, Payments, and Fulfillment & Shipping live outside this service's boundary.

## Explicit Non-Goals (v1)

- **Outside subdomains:** Storefront UI, product catalog & EUR pricing, user accounts/authentication, payment processing, shipping/fulfillment, and customer notifications.
- **Deferred inventory features:** Customer returns / post-payment restocking, batch shelf-life & spoilage/damage write-offs, and multi-warehouse allocation.
