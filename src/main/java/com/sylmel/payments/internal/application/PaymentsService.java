package com.sylmel.payments.internal.application;

import com.sylmel.payments.PaymentSession;
import com.sylmel.payments.PaymentsFacade;
import com.sylmel.payments.RefundResult;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import com.sylmel.payments.internal.gateway.PaymentGateway;

@Service
public class PaymentsService implements PaymentsFacade {

    private final PaymentGateway paymentGateway;

    public PaymentsService(PaymentGateway paymentGateway) {
        this.paymentGateway = paymentGateway;
    }

    @Override
    public PaymentSession initiatePaymentSession(UUID orderId, int amountCents, String currency) {
        Objects.requireNonNull(orderId, "orderId must not be null");
        if (amountCents <= 0) {
            throw new IllegalArgumentException("amountCents must be positive");
        }
        if (currency == null || currency.isBlank()) {
            throw new IllegalArgumentException("currency must not be blank");
        }
        return paymentGateway.createSession(orderId, amountCents, currency.trim());
    }

    @Override
    public RefundResult refundPayment(UUID orderId, String pspEventId, int amountCents, String currency) {
        Objects.requireNonNull(orderId, "orderId must not be null");
        if (pspEventId == null || pspEventId.isBlank()) {
            throw new IllegalArgumentException("pspEventId must not be blank");
        }
        if (amountCents <= 0) {
            throw new IllegalArgumentException("amountCents must be positive");
        }
        if (currency == null || currency.isBlank()) {
            throw new IllegalArgumentException("currency must not be blank");
        }
        return paymentGateway.refund(orderId, pspEventId.trim(), amountCents, currency.trim());
    }
}
