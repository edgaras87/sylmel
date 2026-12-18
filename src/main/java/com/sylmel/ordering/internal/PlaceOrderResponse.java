package com.sylmel.ordering.internal;

import com.sylmel.ordering.OrderStatus;
import java.time.Instant;
import java.util.UUID;

public record PlaceOrderResponse(
        UUID id,
        String sku,
        int quantity,
        int unitPriceCents,
        int totalCents,
        String currency,
        OrderStatus status,
        UUID reservationId,
        Instant reservationExpiresAt,
        String paymentSessionId,
        String paymentRedirectUrl,
        Instant createdAt) {}
