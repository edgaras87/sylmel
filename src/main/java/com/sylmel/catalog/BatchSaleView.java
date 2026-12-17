package com.sylmel.catalog;

import java.time.Instant;
import java.util.UUID;

public record BatchSaleView(
        UUID id,
        String sku,
        String name,
        int unitPriceCents,
        String currency,
        BatchSaleStatus status,
        Instant createdAt,
        Instant openedAt,
        Instant closedAt) {}
