package com.sylmel.payments.internal.gateway;

import com.sylmel.payments.PaymentGatewayException;
import com.sylmel.payments.PaymentSession;
import com.sylmel.payments.RefundResult;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.stereotype.Component;

@Component
public class StubPaymentGateway implements PaymentGateway {

    private static final String REDIRECT_BASE_URL = "https://stub-psp.sylmel.local/pay/";

    private final AtomicReference<String> nextFailureReason = new AtomicReference<>();
    private final AtomicReference<String> nextRefundFailureReason = new AtomicReference<>();
    private final AtomicInteger initiationCount = new AtomicInteger();
    private final AtomicInteger refundAttemptCount = new AtomicInteger();
    private final CopyOnWriteArrayList<RefundResult> recordedRefunds = new CopyOnWriteArrayList<>();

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

    @Override
    public RefundResult refund(UUID orderId, String pspEventId, int amountCents, String currency) {
        refundAttemptCount.incrementAndGet();
        String failureReason = nextRefundFailureReason.getAndSet(null);
        if (failureReason != null) {
            throw new PaymentGatewayException(failureReason);
        }
        String refundId = "psp_ref_" + UUID.randomUUID().toString().replace("-", "");
        RefundResult result = new RefundResult(refundId, orderId, pspEventId, amountCents, currency);
        recordedRefunds.add(result);
        return result;
    }

    public int getInitiationCount() {
        return initiationCount.get();
    }

    public int getRefundAttemptCount() {
        return refundAttemptCount.get();
    }

    public List<RefundResult> getRecordedRefunds() {
        return List.copyOf(recordedRefunds);
    }

    public void failNextInitiation(String reason) {
        nextFailureReason.set(reason != null ? reason : "Simulated PSP initiation failure");
    }

    public void failNextRefund(String reason) {
        nextRefundFailureReason.set(reason != null ? reason : "Simulated PSP refund failure");
    }

    public void reset() {
        nextFailureReason.set(null);
        nextRefundFailureReason.set(null);
        initiationCount.set(0);
        refundAttemptCount.set(0);
        recordedRefunds.clear();
    }
}
