package com.sylmel.payments.internal;

import com.sylmel.payments.PaymentSession;
import java.util.UUID;

public interface PaymentGateway {

    PaymentSession createSession(UUID orderId, int amountCents, String currency);
}
