package com.sylmel.payments.internal.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "payment_webhook_events")
public class PaymentWebhookEvent {

    @Id
    @Column(name = "id", nullable = false)
    private UUID id;

    @Column(name = "psp_event_id", nullable = false, unique = true, length = 128)
    private String pspEventId;

    @Column(name = "order_id", nullable = false)
    private UUID orderId;

    @Enumerated(EnumType.STRING)
    @Column(name = "outcome", nullable = false, length = 16)
    private PaymentWebhookOutcome outcome;

    @Column(name = "received_at", nullable = false)
    private Instant receivedAt;

    protected PaymentWebhookEvent() {
        // Required by JPA
    }

    public UUID getId() {
        return id;
    }

    public String getPspEventId() {
        return pspEventId;
    }

    public UUID getOrderId() {
        return orderId;
    }

    public PaymentWebhookOutcome getOutcome() {
        return outcome;
    }

    public Instant getReceivedAt() {
        return receivedAt;
    }
}
