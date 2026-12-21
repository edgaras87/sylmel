package com.sylmel.ordering.internal.application;

import java.util.UUID;

record LatePaymentDetectedEvent(UUID orderId, String pspEventId, int amountCents, String currency) {}
