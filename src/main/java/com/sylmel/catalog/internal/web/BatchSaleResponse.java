package com.sylmel.catalog.internal.web;

import com.sylmel.catalog.BatchSaleStatus;
import java.time.Instant;
import java.util.UUID;

public record BatchSaleResponse(
        UUID id,
        String sku,
        String name,
        int unitPriceCents,
        String currency,
        BatchSaleStatus status,
        int totalQuantity,
        int availableQuantity,
        Instant createdAt,
        Instant openedAt,
        Instant closedAt) {}
