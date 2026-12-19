package com.sylmel.ordering.internal;

public record CheckoutResult(PlaceOrderResponse response, boolean replayed) {}
