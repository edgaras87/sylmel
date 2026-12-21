package com.sylmel.payments.internal.gateway;

import com.sylmel.payments.PaymentSession;
import com.sylmel.payments.RefundResult;
import java.util.UUID;

public interface PaymentGateway {

    PaymentSession createSession(UUID orderId, int amountCents, String currency);

    RefundResult refund(UUID orderId, String pspEventId, int amountCents, String currency);
}
