package com.sylmel.ordering.internal;

import java.util.UUID;

record LatePaymentDetectedEvent(UUID orderId, String pspEventId, int amountCents, String currency) {}
