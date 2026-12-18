package com.sylmel.payments.internal;

import com.sylmel.payments.PaymentSession;
import com.sylmel.payments.PaymentsFacade;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;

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
}
