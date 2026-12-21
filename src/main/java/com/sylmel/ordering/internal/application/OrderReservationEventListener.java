package com.sylmel.ordering.internal.application;

import com.sylmel.inventory.ReservationExpiredEvent;
import com.sylmel.ordering.OrderStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import com.sylmel.ordering.internal.domain.Order;
import com.sylmel.ordering.internal.domain.OrderRepository;

@Component
public class OrderReservationEventListener {

    private static final Logger log = LoggerFactory.getLogger(OrderReservationEventListener.class);

    private final OrderRepository orderRepository;

    public OrderReservationEventListener(OrderRepository orderRepository) {
        this.orderRepository = orderRepository;
    }

    @EventListener
    public void onReservationExpired(ReservationExpiredEvent event) {
        orderRepository.findByReservationIdForUpdate(event.reservationId()).ifPresentOrElse(
                order -> {
                    if (order.getStatus() == OrderStatus.AWAITING_PAYMENT) {
                        order.cancel(event.expiredAt());
                        orderRepository.save(order);
                    } else {
                        log.debug(
                                "Skipping cancellation for order {} on expired reservation {} (already {})",
                                order.getId(),
                                event.reservationId(),
                                order.getStatus());
                    }
                },
                () -> log.warn("No order found for expired reservation {}", event.reservationId()));
    }
}
