package com.sylmel.payments.internal.web;

import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import com.sylmel.payments.internal.application.PaymentWebhookService;

@RestController
@RequestMapping("/api/v1/webhooks/payments")
public class PaymentWebhookController {

    public static final String WEBHOOK_SECRET_HEADER = "X-Webhook-Secret";

    private final PaymentWebhookService webhookService;

    public PaymentWebhookController(PaymentWebhookService webhookService) {
        this.webhookService = webhookService;
    }

    @PostMapping
    public ResponseEntity<PaymentWebhookResponse> receiveWebhook(
            @RequestHeader(value = WEBHOOK_SECRET_HEADER, required = false) String webhookSecret,
            @Valid @RequestBody PaymentWebhookRequest request) {
        PaymentWebhookResponse response = webhookService.handleWebhook(webhookSecret, request);
        return ResponseEntity.ok(response);
    }
}
