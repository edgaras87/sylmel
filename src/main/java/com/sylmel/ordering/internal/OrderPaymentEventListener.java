package com.sylmel.ordering.internal;

import com.sylmel.inventory.InventoryFacade;
import com.sylmel.payments.PaymentFailedEvent;
import com.sylmel.payments.PaymentSucceededEvent;
import com.sylmel.shared.DomainException;
import java.time.Clock;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

@Component
public class OrderPaymentEventListener {

    private final OrderRepository orderRepository;
    private final InventoryFacade inventoryFacade;
    private final Clock clock;

    public OrderPaymentEventListener(
            OrderRepository orderRepository,
            InventoryFacade inventoryFacade,
            Clock clock) {
        this.orderRepository = orderRepository;
        this.inventoryFacade = inventoryFacade;
        this.clock = clock;
    }

    @EventListener
    public void onPaymentSucceeded(PaymentSucceededEvent event) {
        Order order = findOrderOrThrow(event.orderId());
        inventoryFacade.commitReservation(order.getReservationId());
        order.confirm(clock.instant());
        orderRepository.save(order);
    }

    @EventListener
    public void onPaymentFailed(PaymentFailedEvent event) {
        Order order = findOrderOrThrow(event.orderId());
        inventoryFacade.releaseReservation(order.getReservationId());
        order.cancel(clock.instant());
        orderRepository.save(order);
    }

    private Order findOrderOrThrow(java.util.UUID orderId) {
        return orderRepository
                .findById(orderId)
                .orElseThrow(() -> new DomainException(
                        "ORDER_NOT_FOUND",
                        HttpStatus.NOT_FOUND,
                        "Order not found: " + orderId));
    }
}
