package com.sylmel.payments.internal;

import com.sylmel.payments.PaymentFailedEvent;
import com.sylmel.payments.PaymentSucceededEvent;
import com.sylmel.shared.DomainException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PaymentWebhookService {

    private final ApplicationEventPublisher eventPublisher;
    private final String expectedWebhookSecret;

    public PaymentWebhookService(
            ApplicationEventPublisher eventPublisher,
            @Value("${sylmel.payments.webhook-secret}") String expectedWebhookSecret) {
        this.eventPublisher = eventPublisher;
        this.expectedWebhookSecret = expectedWebhookSecret;
    }

    @Transactional
    public PaymentWebhookResponse handleWebhook(String providedSecret, PaymentWebhookRequest request) {
        verifySecret(providedSecret);

        String normalizedEventId = request.pspEventId().trim();
        switch (request.outcome()) {
            case SUCCEEDED -> eventPublisher.publishEvent(
                    new PaymentSucceededEvent(normalizedEventId, request.orderId()));
            case FAILED -> eventPublisher.publishEvent(
                    new PaymentFailedEvent(normalizedEventId, request.orderId()));
        }
        return PaymentWebhookResponse.processed(normalizedEventId);
    }

    private void verifySecret(String providedSecret) {
        if (providedSecret == null || providedSecret.isBlank()) {
            throw new DomainException(
                    "INVALID_WEBHOOK_SECRET",
                    HttpStatus.UNAUTHORIZED,
                    "Invalid or missing webhook secret");
        }
        boolean matches = MessageDigest.isEqual(
                providedSecret.getBytes(StandardCharsets.UTF_8),
                expectedWebhookSecret.getBytes(StandardCharsets.UTF_8));
        if (!matches) {
            throw new DomainException(
                    "INVALID_WEBHOOK_SECRET",
                    HttpStatus.UNAUTHORIZED,
                    "Invalid or missing webhook secret");
        }
    }
}
