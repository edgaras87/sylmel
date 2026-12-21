package com.sylmel.catalog.internal.web;

import com.sylmel.catalog.BatchSaleStatus;
import java.util.UUID;

public record BatchSaleAvailabilityResponse(
        UUID batchSaleId,
        String sku,
        String name,
        BatchSaleStatus status,
        int unitPriceCents,
        String currency,
        int availableQuantity) {}
