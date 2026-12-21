package com.sylmel.payments.internal.web;

import com.sylmel.payments.internal.domain.PaymentWebhookOutcome;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;

public record PaymentWebhookRequest(
        @NotBlank @Size(max = 128) String pspEventId,
        @NotNull UUID orderId,
        @NotNull PaymentWebhookOutcome outcome) {}
