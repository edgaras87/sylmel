package com.sylmel.payments;

import java.util.UUID;

public record PaymentSucceededEvent(String pspEventId, UUID orderId) {}
