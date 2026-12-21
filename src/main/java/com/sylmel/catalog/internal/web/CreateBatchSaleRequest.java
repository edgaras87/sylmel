package com.sylmel.catalog.internal.web;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;

public record CreateBatchSaleRequest(
        @NotBlank(message = "sku must not be blank") String sku,
        @NotBlank(message = "name must not be blank") String name,
        @Positive(message = "unitPriceCents must be positive") int unitPriceCents,
        @Positive(message = "initialQuantity must be positive") int initialQuantity) {}
