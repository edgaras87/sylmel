package com.sylmel.inventory;

import java.time.Instant;
import java.util.UUID;

public record ReservationExpiredEvent(UUID reservationId, String sku, int quantity, Instant expiredAt) {}
