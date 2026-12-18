package com.sylmel.payments;

import java.util.UUID;

public interface PaymentsFacade {

    PaymentSession initiatePaymentSession(UUID orderId, int amountCents, String currency);
}
