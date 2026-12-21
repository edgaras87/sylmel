package com.sylmel.ordering.internal.application;

import com.sylmel.inventory.CommitReservationResult;
import com.sylmel.inventory.InventoryFacade;
import com.sylmel.ordering.OrderStatus;
import com.sylmel.payments.PaymentFailedEvent;
import com.sylmel.payments.PaymentSucceededEvent;
import com.sylmel.shared.DomainException;
import java.time.Clock;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import com.sylmel.ordering.internal.domain.Order;
import com.sylmel.ordering.internal.domain.OrderRepository;

@Component
public class OrderPaymentEventListener {

    private static final Logger log = LoggerFactory.getLogger(OrderPaymentEventListener.class);

    private final OrderRepository orderRepository;
    private final InventoryFacade inventoryFacade;
    private final ApplicationEventPublisher eventPublisher;
    private final Clock clock;

    public OrderPaymentEventListener(
            OrderRepository orderRepository,
            InventoryFacade inventoryFacade,
            ApplicationEventPublisher eventPublisher,
            Clock clock) {
        this.orderRepository = orderRepository;
        this.inventoryFacade = inventoryFacade;
        this.eventPublisher = eventPublisher;
        this.clock = clock;
    }

    @EventListener
    public void onPaymentSucceeded(PaymentSucceededEvent event) {
        // Scalar projection lookup keeps Order out of Hibernate's L1 cache while enforcing Reservation -> Stock -> Order lock order (ADR 0002).
        UUID reservationId = findReservationIdOrThrow(event.orderId());
        CommitReservationResult commitResult = inventoryFacade.commitReservation(reservationId);
        Order order = findOrderForUpdateOrThrow(event.orderId());

        switch (commitResult.outcome()) {
            case COMMITTED -> {
                if (order.getStatus() == OrderStatus.AWAITING_PAYMENT) {
                    order.confirm(clock.instant());
                    orderRepository.save(order);
                }
            }
            case EXPIRED_ON_TOUCH, ALREADY_EXPIRED, ALREADY_RELEASED -> {
                if (order.getStatus() == OrderStatus.AWAITING_PAYMENT) {
                    order.cancel(clock.instant());
                    orderRepository.save(order);
                }
                log.warn(
                        "Late PaymentSucceededEvent {} for order {} (outcome={}); scheduling after-commit auto-refund",
                        event.pspEventId(),
                        order.getId(),
                        commitResult.outcome());
                eventPublisher.publishEvent(new LatePaymentDetectedEvent(
                        order.getId(), event.pspEventId(), order.getTotalCents(), order.getCurrency()));
            }
            case ALREADY_COMMITTED -> log.warn(
                    "Ignoring duplicate PaymentSucceededEvent {} for already-CONFIRMED order {}",
                    event.pspEventId(),
                    order.getId());
        }
    }

    @EventListener
    public void onPaymentFailed(PaymentFailedEvent event) {
        // Scalar projection lookup keeps Order out of Hibernate's L1 cache while enforcing Reservation -> Stock -> Order lock order (ADR 0002).
        UUID reservationId = findReservationIdOrThrow(event.orderId());
        inventoryFacade.releaseReservationIfActive(reservationId);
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
        order.cancel(clock.instant());
        orderRepository.save(order);
    }

    private UUID findReservationIdOrThrow(UUID orderId) {
        return orderRepository
                .findReservationIdById(orderId)
                .orElseThrow(() -> new DomainException(
                        "ORDER_NOT_FOUND",
                        HttpStatus.NOT_FOUND,
                        "Order not found: " + orderId));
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
