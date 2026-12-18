package com.sylmel.inventory;

import java.time.Instant;
import java.util.UUID;

public record ReservationView(
        UUID id,
        String sku,
        int quantity,
        ReservationStatus status,
        Instant createdAt,
        Instant expiresAt,
        Instant updatedAt) {}
