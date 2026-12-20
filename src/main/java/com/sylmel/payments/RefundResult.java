package com.sylmel.payments;

import java.util.UUID;

public record RefundResult(
        String refundId, UUID orderId, String pspEventId, int amountCents, String currency) {}
