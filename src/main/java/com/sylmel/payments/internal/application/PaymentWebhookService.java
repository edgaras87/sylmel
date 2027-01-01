package com.sylmel.payments.internal.application;

import com.sylmel.payments.PaymentFailedEvent;
import com.sylmel.payments.PaymentSucceededEvent;
import com.sylmel.shared.DomainException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.sylmel.payments.internal.domain.PaymentWebhookEvent;
import com.sylmel.payments.internal.domain.PaymentWebhookEventRepository;
import com.sylmel.payments.internal.domain.PaymentWebhookOutcome;
import com.sylmel.payments.internal.web.PaymentWebhookRequest;
import com.sylmel.payments.internal.web.PaymentWebhookResponse;

@Service
public class PaymentWebhookService {

    private final PaymentWebhookEventRepository webhookEventRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final Clock clock;
    private final String expectedWebhookSecret;

    public PaymentWebhookService(
            PaymentWebhookEventRepository webhookEventRepository,
            ApplicationEventPublisher eventPublisher,
            Clock clock,
            @Value("${sylmel.payments.webhook-secret}") String expectedWebhookSecret) {
        if (expectedWebhookSecret == null || expectedWebhookSecret.isBlank()) {
            throw new IllegalArgumentException("sylmel.payments.webhook-secret must not be blank");
        }
        this.webhookEventRepository = webhookEventRepository;
        this.eventPublisher = eventPublisher;
        this.clock = clock;
        this.expectedWebhookSecret = expectedWebhookSecret;
    }

    // Single local ACID tx: dedup insert + synchronous Ordering/Inventory listener commit or roll back together.
    @Transactional
    public PaymentWebhookResponse handleWebhook(String providedSecret, PaymentWebhookRequest request) {
        verifySecret(providedSecret);

        String normalizedEventId = request.pspEventId().trim();
        int inserted = webhookEventRepository.insertIfAbsent(
                UUID.randomUUID(),
                normalizedEventId,
                request.orderId(),
                request.outcome().name(),
                clock.instant());
        if (inserted == 0) {
            return PaymentWebhookResponse.duplicate(normalizedEventId);
        }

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
