package com.sylmel.payments.internal.application;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sylmel.payments.internal.domain.PaymentWebhookEventRepository;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

@ExtendWith(MockitoExtension.class)
class PaymentWebhookServiceTest {

    @Mock
    private PaymentWebhookEventRepository webhookEventRepository;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    @Test
    void rejectsBlankOrNullWebhookSecretAtStartup() {
        assertThatThrownBy(() -> new PaymentWebhookService(
                        webhookEventRepository, eventPublisher, Clock.systemUTC(), ""))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("webhook-secret");

        assertThatThrownBy(() -> new PaymentWebhookService(
                        webhookEventRepository, eventPublisher, Clock.systemUTC(), "   "))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("webhook-secret");

        assertThatThrownBy(() -> new PaymentWebhookService(
                        webhookEventRepository, eventPublisher, Clock.systemUTC(), null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("webhook-secret");
    }
}
