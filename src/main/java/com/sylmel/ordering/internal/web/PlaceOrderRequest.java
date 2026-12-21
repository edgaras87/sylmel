package com.sylmel.ordering.internal.web;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

public record PlaceOrderRequest(
        @NotBlank(message = "sku must not be blank") String sku,
        @NotNull(message = "quantity must not be null") @Min(value = 1, message = "quantity must be at least 1")
                Integer quantity) {}
