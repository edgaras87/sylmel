package com.sylmel.ordering.internal.web;

import com.sylmel.ordering.OrderStatus;
import com.sylmel.ordering.internal.domain.Order;
import java.time.Instant;
import java.util.UUID;

public record OrderResponse(
        UUID id,
        String sku,
        int quantity,
        int unitPriceCents,
        int totalCents,
        String currency,
        OrderStatus status,
        UUID reservationId,
        String paymentSessionId,
        Instant createdAt,
        Instant updatedAt) {

    public static OrderResponse from(Order order) {
        return new OrderResponse(
                order.getId(),
                order.getSku(),
                order.getQuantity(),
                order.getUnitPriceCents(),
                order.getTotalCents(),
                order.getCurrency(),
                order.getStatus(),
                order.getReservationId(),
                order.getPaymentSessionId(),
                order.getCreatedAt(),
                order.getUpdatedAt());
    }
}
