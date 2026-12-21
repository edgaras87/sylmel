package com.sylmel.ordering.internal.application;

import com.sylmel.payments.PaymentsFacade;
import com.sylmel.payments.RefundResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
public class LatePaymentRefundListener {

    private static final Logger log = LoggerFactory.getLogger(LatePaymentRefundListener.class);

    private final PaymentsFacade paymentsFacade;

    public LatePaymentRefundListener(PaymentsFacade paymentsFacade) {
        this.paymentsFacade = paymentsFacade;
    }

    // Execute external PSP refund strictly after the webhook DB transaction commits (ADR 0002).
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onLatePaymentDetected(LatePaymentDetectedEvent event) {
        try {
            RefundResult refund = paymentsFacade.refundPayment(
                    event.orderId(), event.pspEventId(), event.amountCents(), event.currency());
            log.info(
                    "Issued auto-refund {} for late payment event {} on order {} ({} {})",
                    refund.refundId(),
                    event.pspEventId(),
                    event.orderId(),
                    event.amountCents(),
                    event.currency());
        } catch (RuntimeException ex) {
            log.error(
                    "Auto-refund failed after commit for late payment event {} on order {} ({} {}); manual reconciliation required",
                    event.pspEventId(),
                    event.orderId(),
                    event.amountCents(),
                    event.currency(),
                    ex);
        }
    }
}
