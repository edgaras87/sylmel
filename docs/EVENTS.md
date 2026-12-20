# Sylmel — Event Catalog (`v1`)

> Living overview of domain events, bounded-context ownership, listeners, and transaction boundaries across the Modular Monolith.  
> Every event is owned by the single Bounded Context that publishes it (enforced by Spring Modulith in [ModularityTest.java](../src/test/java/com/sylmel/ModularityTest.java)).

---

## 1. Event Catalog by Producer Bounded Context

| Event | Producer (Owner) | Visibility | Consumer(s) | Trigger | Delivery & Tx Boundary | Purpose |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| [`PaymentSucceededEvent`](../src/main/java/com/sylmel/payments/PaymentSucceededEvent.java) | `payments` | Public API | `ordering` ([`OrderPaymentEventListener`](../src/main/java/com/sylmel/ordering/internal/OrderPaymentEventListener.java)) | First delivery of `POST /api/v1/webhooks/payments` with `outcome = SUCCEEDED` | Sync `@EventListener`, same local ACID tx as webhook dedup | Commit `ACTIVE` reservation + confirm `Order` (or detect late payment if expired/cancelled) |
| [`PaymentFailedEvent`](../src/main/java/com/sylmel/payments/PaymentFailedEvent.java) | `payments` | Public API | `ordering` ([`OrderPaymentEventListener`](../src/main/java/com/sylmel/ordering/internal/OrderPaymentEventListener.java)) | First delivery of `POST /api/v1/webhooks/payments` with `outcome = FAILED` | Sync `@EventListener`, same local ACID tx as webhook dedup | Release `ACTIVE` reservation (`reserved → available`) + cancel `Order` |
| [`ReservationExpiredEvent`](../src/main/java/com/sylmel/inventory/ReservationExpiredEvent.java) | `inventory` | Public API | `ordering` ([`OrderReservationEventListener`](../src/main/java/com/sylmel/ordering/internal/OrderReservationEventListener.java)) | `@Scheduled` expiry sweeper (`InventoryService.expireStaleReservations()`) | Sync `@EventListener`, same local ACID tx as reservation expiry + stock release | Cancel the corresponding `AWAITING_PAYMENT` order when its 15-min hold expires |
| [`LatePaymentDetectedEvent`](../src/main/java/com/sylmel/ordering/internal/LatePaymentDetectedEvent.java) | `ordering` | Internal (`ordering.internal`) | `ordering` ([`LatePaymentRefundListener`](../src/main/java/com/sylmel/ordering/internal/LatePaymentRefundListener.java)) | `PaymentSucceededEvent` arrives for an `EXPIRED_ON_TOUCH`, `ALREADY_EXPIRED`, or `ALREADY_RELEASED` reservation | `@TransactionalEventListener(phase = AFTER_COMMIT)` outside DB tx | Trigger `PaymentsFacade.refundPayment(...)` without holding PostgreSQL locks across PSP network I/O ([ADR 0002](decisions/0002-late-payment-expiry-policy.md)) |

---

## 2. Event Flow Map (`v1`)

```mermaid
flowchart LR
    PAY["payments"] -->|"PaymentSucceededEvent\n(sync, same tx)"| ORD["ordering"]
    PAY -->|"PaymentFailedEvent\n(sync, same tx)"| ORD
    INV["inventory"] -->|"ReservationExpiredEvent\n(sync, same tx)"| ORD
    ORD -->|"LatePaymentDetectedEvent\n(internal, AFTER_COMMIT)"| ORD_REF["ordering:\nLatePaymentRefundListener"]
    ORD_REF -.->|"PaymentsFacade.refundPayment(...)"| PAY
```

---

## 3. Auto-Generated Module Docs (Spring Modulith)

Running `mvn test -Dtest=ModularityTest` also invokes Spring Modulith's `Documenter`, generating up-to-date PlantUML component diagrams (`components.puml`) and per-module AsciiDoc canvases (`module-*.adoc`) directly from compiled bytecode into `target/spring-modulith-docs/` (git-ignored).
