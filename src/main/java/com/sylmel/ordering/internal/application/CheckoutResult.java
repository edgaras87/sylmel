package com.sylmel.ordering.internal.application;

import com.sylmel.ordering.internal.web.PlaceOrderResponse;

public record CheckoutResult(PlaceOrderResponse response, boolean replayed) {}
