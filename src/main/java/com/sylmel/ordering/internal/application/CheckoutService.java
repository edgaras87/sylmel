package com.sylmel.ordering.internal.application;

import com.sylmel.inventory.InventoryFacade;
import com.sylmel.inventory.ReservationView;
import com.sylmel.payments.PaymentGatewayException;
import com.sylmel.payments.PaymentSession;
import com.sylmel.payments.PaymentsFacade;
import com.sylmel.shared.DomainException;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.sylmel.ordering.internal.domain.Order;
import com.sylmel.ordering.internal.domain.OrderRepository;
import com.sylmel.ordering.internal.web.OrderResponse;
import com.sylmel.ordering.internal.web.PlaceOrderResponse;

@Service
public class CheckoutService {

    private final OrderPlacementTx orderPlacementTx;
    private final PaymentsFacade paymentsFacade;
    private final InventoryFacade inventoryFacade;
    private final OrderRepository orderRepository;

    public CheckoutService(
            OrderPlacementTx orderPlacementTx,
            PaymentsFacade paymentsFacade,
            InventoryFacade inventoryFacade,
            OrderRepository orderRepository) {
        this.orderPlacementTx = orderPlacementTx;
        this.paymentsFacade = paymentsFacade;
        this.inventoryFacade = inventoryFacade;
        this.orderRepository = orderRepository;
    }

    // Deliberately NOT @Transactional — Tx 1 must commit before external PSP call (Lens 2A).
    public CheckoutResult placeOrder(String sku, int quantity, String rawIdempotencyKey) {
        String idempotencyKey = Order.normalizeIdempotencyKey(rawIdempotencyKey);

        Optional<Order> existing = orderRepository.findByIdempotencyKey(idempotencyKey);
        if (existing.isPresent()) {
            return replayExistingOrder(existing.get(), sku, quantity);
        }

        OrderPlacementTx.PlacedOrderTxResult placed;
        try {
            placed = orderPlacementTx.reserveAndCreateOrder(sku, quantity, idempotencyKey);
        } catch (DataIntegrityViolationException ex) {
            // Simultaneous double-click race: Tx 1 rolled back on uq_orders_idempotency_key; read winning order (Lens 4A).
            Order winner = orderRepository.findByIdempotencyKey(idempotencyKey).orElseThrow(() -> ex);
            return replayExistingOrder(winner, sku, quantity);
        } catch (DomainException ex) {
            // Same Idempotency-Key racing for the last unit: losing thread hits INSUFFICIENT_STOCK
            // after the winning thread commits stock + order, so replay if the key already exists.
            if ("INSUFFICIENT_STOCK".equals(ex.getCode())) {
                Optional<Order> winner = orderRepository.findByIdempotencyKey(idempotencyKey);
                if (winner.isPresent()) {
                    return replayExistingOrder(winner.get(), sku, quantity);
                }
            }
            throw ex;
        }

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

        orderPlacementTx.attachPaymentSession(placed.orderId(), session.sessionId(), session.redirectUrl());

        PlaceOrderResponse response = new PlaceOrderResponse(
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
        return new CheckoutResult(response, false);
    }

    private CheckoutResult replayExistingOrder(Order existing, String sku, int quantity) {
        if (!existing.matchesRequest(sku, quantity)) {
            throw new DomainException(
                    "IDEMPOTENCY_CONFLICT",
                    HttpStatus.CONFLICT,
                    "Idempotency-Key was already used with a different order payload");
        }
        ReservationView reservation = inventoryFacade.getReservation(existing.getReservationId());
        PlaceOrderResponse response = new PlaceOrderResponse(
                existing.getId(),
                existing.getSku(),
                existing.getQuantity(),
                existing.getUnitPriceCents(),
                existing.getTotalCents(),
                existing.getCurrency(),
                existing.getStatus(),
                existing.getReservationId(),
                reservation.expiresAt(),
                existing.getPaymentSessionId(),
                existing.getPaymentRedirectUrl(),
                existing.getCreatedAt());
        return new CheckoutResult(response, true);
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
