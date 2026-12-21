package com.sylmel.payments.internal.domain;

import java.time.Instant;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PaymentWebhookEventRepository extends JpaRepository<PaymentWebhookEvent, UUID> {

    // PostgreSQL ON CONFLICT DO NOTHING serializes concurrent same-pspEventId webhooks
    // without aborting the surrounding @Transactional boundary (returns 1 if inserted, 0 if duplicate).
    @Modifying
    @Query(
            value = """
                    INSERT INTO payment_webhook_events (id, psp_event_id, order_id, outcome, received_at)
                    VALUES (:id, :pspEventId, :orderId, :outcome, :receivedAt)
                    ON CONFLICT (psp_event_id) DO NOTHING
                    """,
            nativeQuery = true)
    int insertIfAbsent(
            @Param("id") UUID id,
            @Param("pspEventId") String pspEventId,
            @Param("orderId") UUID orderId,
            @Param("outcome") String outcome,
            @Param("receivedAt") Instant receivedAt);
}
