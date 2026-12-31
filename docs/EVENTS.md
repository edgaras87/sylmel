# Sylmel — Event Catalog (`v1`)

> Living overview of domain events, bounded-context ownership, listeners, and transaction boundaries across the Modular Monolith.  
> Every event is owned by the single Bounded Context that publishes it (enforced by Spring Modulith in [ModularityTest.java](../src/test/java/com/sylmel/ModularityTest.java)).

---

## 1. Event Catalog by Producer Bounded Context

| Event | Producer (Owner) | Visibility | Consumer(s) | Trigger | Delivery & Tx Boundary | Purpose |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| [`PaymentSucceededEvent`](../src/main/java/com/sylmel/payments/PaymentSucceededEvent.java) | `payments` | Public API | `ordering` ([`OrderPaymentEventListener`](../src/main/java/com/sylmel/ordering/internal/application/OrderPaymentEventListener.java)) | First delivery of `POST /api/v1/webhooks/payments` with `outcome = SUCCEEDED` | Sync `@EventListener`, same local ACID tx as webhook dedup | Commit `ACTIVE` reservation + confirm `Order` (or detect late payment if expired/cancelled) |
| [`PaymentFailedEvent`](../src/main/java/com/sylmel/payments/PaymentFailedEvent.java) | `payments` | Public API | `ordering` ([`OrderPaymentEventListener`](../src/main/java/com/sylmel/ordering/internal/application/OrderPaymentEventListener.java)) | First delivery of `POST /api/v1/webhooks/payments` with `outcome = FAILED` | Sync `@EventListener`, same local ACID tx as webhook dedup | Release `ACTIVE` reservation (`reserved → available`) + cancel `Order` |
| [`ReservationExpiredEvent`](../src/main/java/com/sylmel/inventory/ReservationExpiredEvent.java) | `inventory` | Public API | `ordering` ([`OrderReservationEventListener`](../src/main/java/com/sylmel/ordering/internal/application/OrderReservationEventListener.java)) | `@Scheduled` expiry sweeper (`InventoryService.expireStaleReservations()`) | Sync `@EventListener`, same local ACID tx as reservation expiry + stock release | Cancel the corresponding `AWAITING_PAYMENT` order when its 15-min hold expires |
| [`LatePaymentDetectedEvent`](../src/main/java/com/sylmel/ordering/internal/application/LatePaymentDetectedEvent.java) | `ordering` | Internal (`ordering.internal.application`) | `ordering` ([`LatePaymentRefundListener`](../src/main/java/com/sylmel/ordering/internal/application/LatePaymentRefundListener.java)) | `PaymentSucceededEvent` arrives for an `EXPIRED_ON_TOUCH`, `ALREADY_EXPIRED`, or `ALREADY_RELEASED` reservation | `@TransactionalEventListener(phase = AFTER_COMMIT)` outside DB tx | Trigger `PaymentsFacade.refundPayment(...)` without holding PostgreSQL locks across PSP network I/O ([ADR 0002](decisions/0002-late-payment-expiry-policy.md)) |

---

## 2. Event Flow Map (`v1`)

**Legend:**
- 🟦 **Bounded Context (Module)**
- 🟩 **Sync `@EventListener`** *(runs inside the publisher's ACID transaction)*
- 🟪 **`@TransactionalEventListener(AFTER_COMMIT)`** *(runs outside the DB transaction after commit)*

```mermaid
flowchart TB
    PAY["payments\n(inbound webhook)"]:::module
    INV["inventory"]:::module

    subgraph ORD["ordering"]
        ORD_PAY["OrderPaymentEventListener"]:::syncListener
        ORD_EXP["OrderReservationEventListener"]:::syncListener
        ORD_REF["LatePaymentRefundListener"]:::afterCommit
        ORD_PAY -->|"LatePaymentDetectedEvent\n(internal, AFTER_COMMIT)"| ORD_REF
        ORD_EXP ~~~ ORD_REF
    end

    PAY_REF["payments\n(outbound gateway)"]:::module

    PAY -->|"PaymentSucceededEvent\n(sync, same tx)"| ORD_PAY
    PAY -->|"PaymentFailedEvent\n(sync, same tx)"| ORD_PAY
    INV -->|"ReservationExpiredEvent\n(sync, same tx)"| ORD_EXP
    ORD_REF -.->|"PaymentsFacade.refundPayment(...)"| PAY_REF

    classDef module fill:#1565c0,stroke:#64b5f6,color:#ffffff,stroke-width:2px
    classDef syncListener fill:#1b5e20,stroke:#66bb6a,color:#ffffff,stroke-width:1.5px
    classDef afterCommit fill:#4a148c,stroke:#ab47bc,color:#ffffff,stroke-width:1.5px
    style ORD fill:#0d3b66,stroke:#64b5f6,color:#ffffff,stroke-width:2px
```

---

## 3. Auto-Generated Module Docs (Spring Modulith)

Running `mvn test -Dtest=ModularityTest` also invokes Spring Modulith's `Documenter`, generating up-to-date PlantUML component diagrams (`components.puml`) and per-module AsciiDoc canvases (`module-*.adoc`) directly from compiled bytecode into `target/spring-modulith-docs/` (git-ignored).
