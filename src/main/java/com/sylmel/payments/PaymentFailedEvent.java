package com.sylmel.payments;

import java.util.UUID;

public record PaymentFailedEvent(String pspEventId, UUID orderId) {}
