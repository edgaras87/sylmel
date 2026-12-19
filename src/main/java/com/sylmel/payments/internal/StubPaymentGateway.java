package com.sylmel.payments.internal;

import com.sylmel.payments.PaymentGatewayException;
import com.sylmel.payments.PaymentSession;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.stereotype.Component;

@Component
public class StubPaymentGateway implements PaymentGateway {

    private static final String REDIRECT_BASE_URL = "https://stub-psp.sylmel.local/pay/";

    private final AtomicReference<String> nextFailureReason = new AtomicReference<>();
    private final AtomicInteger initiationCount = new AtomicInteger();

    @Override
    public PaymentSession createSession(UUID orderId, int amountCents, String currency) {
        initiationCount.incrementAndGet();
        String failureReason = nextFailureReason.getAndSet(null);
        if (failureReason != null) {
            throw new PaymentGatewayException(failureReason);
        }
        String sessionId = "psp_sess_" + UUID.randomUUID().toString().replace("-", "");
        return new PaymentSession(sessionId, REDIRECT_BASE_URL + sessionId);
    }

    public int getInitiationCount() {
        return initiationCount.get();
    }

    public void failNextInitiation(String reason) {
        nextFailureReason.set(reason != null ? reason : "Simulated PSP initiation failure");
    }

    public void reset() {
        nextFailureReason.set(null);
        initiationCount.set(0);
    }
}
