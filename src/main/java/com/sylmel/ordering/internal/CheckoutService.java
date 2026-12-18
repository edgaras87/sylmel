package com.sylmel.ordering.internal;

import com.sylmel.payments.PaymentGatewayException;
import com.sylmel.payments.PaymentSession;
import com.sylmel.payments.PaymentsFacade;
import com.sylmel.shared.DomainException;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CheckoutService {

    private final OrderPlacementTx orderPlacementTx;
    private final PaymentsFacade paymentsFacade;
    private final OrderRepository orderRepository;

    public CheckoutService(
            OrderPlacementTx orderPlacementTx,
            PaymentsFacade paymentsFacade,
            OrderRepository orderRepository) {
        this.orderPlacementTx = orderPlacementTx;
        this.paymentsFacade = paymentsFacade;
        this.orderRepository = orderRepository;
    }

    // Deliberately NOT @Transactional — Tx 1 must commit before external PSP call (Lens 2A).
    public PlaceOrderResponse placeOrder(String sku, int quantity) {
        OrderPlacementTx.PlacedOrderTxResult placed = orderPlacementTx.reserveAndCreateOrder(sku, quantity);

        PaymentSession session;
        try {
            session = paymentsFacade.initiatePaymentSession(
                    placed.orderId(), placed.totalCents(), placed.currency());
        } catch (PaymentGatewayException ex) {
            orderPlacementTx.compensateFailedPaymentInitiation(placed.orderId(), placed.reservationId());
            throw new DomainException(
                    "PAYMENT_GATEWAY_ERROR",
                    HttpStatus.BAD_GATEWAY,
                    "Payment initiation failed: " + ex.getMessage());
        }

        orderPlacementTx.attachPaymentSession(placed.orderId(), session.sessionId());

        return new PlaceOrderResponse(
                placed.orderId(),
                placed.sku(),
                placed.quantity(),
                placed.unitPriceCents(),
                placed.totalCents(),
                placed.currency(),
                placed.status(),
                placed.reservationId(),
                placed.reservationExpiresAt(),
                session.sessionId(),
                session.redirectUrl(),
                placed.createdAt());
    }

    @Transactional(readOnly = true)
    public OrderResponse getOrder(UUID orderId) {
        Order order = orderRepository
                .findById(orderId)
                .orElseThrow(() -> new DomainException(
                        "ORDER_NOT_FOUND",
                        HttpStatus.NOT_FOUND,
                        "Order not found: " + orderId));
        return OrderResponse.from(order);
    }
}
