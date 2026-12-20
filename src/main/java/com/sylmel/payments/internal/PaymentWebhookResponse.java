package com.sylmel.payments.internal;

public record PaymentWebhookResponse(String pspEventId, String status) {

    public static PaymentWebhookResponse processed(String pspEventId) {
        return new PaymentWebhookResponse(pspEventId, "PROCESSED");
    }

    public static PaymentWebhookResponse duplicate(String pspEventId) {
        return new PaymentWebhookResponse(pspEventId, "DUPLICATE");
    }
}
