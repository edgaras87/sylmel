package com.sylmel.ordering.internal;

import com.sylmel.inventory.InventoryFacade;
import com.sylmel.ordering.OrderStatus;
import com.sylmel.payments.PaymentFailedEvent;
import com.sylmel.payments.PaymentSucceededEvent;
import com.sylmel.shared.DomainException;
import java.time.Clock;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

@Component
public class OrderPaymentEventListener {

    private static final Logger log = LoggerFactory.getLogger(OrderPaymentEventListener.class);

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
        // Lock Order row so concurrent conflicting webhooks with different pspEventIds serialize cleanly.
        Order order = findOrderForUpdateOrThrow(event.orderId());
        if (order.getStatus() != OrderStatus.AWAITING_PAYMENT) {
            if (order.getStatus() == OrderStatus.CANCELLED) {
                log.warn(
                        "Ignoring PaymentSucceededEvent {} for already-CANCELLED order {}",
                        event.pspEventId(),
                        order.getId());
            }
            return;
        }
        inventoryFacade.commitReservation(order.getReservationId());
        order.confirm(clock.instant());
        orderRepository.save(order);
    }

    @EventListener
    public void onPaymentFailed(PaymentFailedEvent event) {
        Order order = findOrderForUpdateOrThrow(event.orderId());
        if (order.getStatus() != OrderStatus.AWAITING_PAYMENT) {
            if (order.getStatus() == OrderStatus.CONFIRMED) {
                log.warn(
                        "Ignoring PaymentFailedEvent {} for already-CONFIRMED order {}",
                        event.pspEventId(),
                        order.getId());
            }
            return;
        }
        inventoryFacade.releaseReservation(order.getReservationId());
        order.cancel(clock.instant());
        orderRepository.save(order);
    }

    private Order findOrderForUpdateOrThrow(UUID orderId) {
        return orderRepository
                .findByIdForUpdate(orderId)
                .orElseThrow(() -> new DomainException(
                        "ORDER_NOT_FOUND",
                        HttpStatus.NOT_FOUND,
                        "Order not found: " + orderId));
    }
}
