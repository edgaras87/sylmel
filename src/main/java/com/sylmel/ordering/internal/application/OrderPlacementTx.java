package com.sylmel.ordering.internal.application;

import com.sylmel.catalog.BatchSaleStatus;
import com.sylmel.catalog.BatchSaleView;
import com.sylmel.catalog.CatalogFacade;
import com.sylmel.inventory.InventoryFacade;
import com.sylmel.inventory.ReservationView;
import com.sylmel.ordering.OrderStatus;
import com.sylmel.shared.DomainException;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import com.sylmel.ordering.internal.domain.Order;
import com.sylmel.ordering.internal.domain.OrderRepository;

@Component
public class OrderPlacementTx {

    private final CatalogFacade catalogFacade;
    private final InventoryFacade inventoryFacade;
    private final OrderRepository orderRepository;
    private final Clock clock;

    public OrderPlacementTx(
            CatalogFacade catalogFacade,
            InventoryFacade inventoryFacade,
            OrderRepository orderRepository,
            Clock clock) {
        this.catalogFacade = catalogFacade;
        this.inventoryFacade = inventoryFacade;
        this.orderRepository = orderRepository;
        this.clock = clock;
    }

    @Transactional
    public PlacedOrderTxResult reserveAndCreateOrder(String sku, int quantity, String idempotencyKey) {
        if (quantity > Order.MAX_QUANTITY_PER_ORDER) {
            throw new DomainException(
                    "QUANTITY_CAP_EXCEEDED",
                    HttpStatus.BAD_REQUEST,
                    "Maximum " + Order.MAX_QUANTITY_PER_ORDER + " jars allowed per order; requested " + quantity);
        }

        BatchSaleView batchSale = catalogFacade.getBySku(sku);
        if (batchSale.status() != BatchSaleStatus.OPEN) {
            throw new DomainException(
                    "SALE_NOT_OPEN",
                    HttpStatus.CONFLICT,
                    "Batch sale for SKU " + batchSale.sku() + " is not open (status: " + batchSale.status() + ")");
        }

        ReservationView reservation = inventoryFacade.reserveStock(batchSale.sku(), quantity);

        Order order = Order.place(
                batchSale.sku(),
                quantity,
                batchSale.unitPriceCents(),
                batchSale.currency(),
                reservation.id(),
                idempotencyKey,
                reservation.createdAt());
        Order saved = orderRepository.saveAndFlush(order);

        return new PlacedOrderTxResult(
                saved.getId(),
                saved.getSku(),
                saved.getQuantity(),
                saved.getUnitPriceCents(),
                saved.getTotalCents(),
                saved.getCurrency(),
                saved.getStatus(),
                saved.getReservationId(),
                reservation.expiresAt(),
                saved.getCreatedAt());
    }

    @Transactional
    public void attachPaymentSession(UUID orderId, String paymentSessionId, String paymentRedirectUrl) {
        Order order = orderRepository
                .findById(orderId)
                .orElseThrow(() -> new IllegalStateException("Order missing after Tx 1 commit: " + orderId));
        order.attachPaymentSession(paymentSessionId, paymentRedirectUrl, clock.instant());
        orderRepository.save(order);
    }

    @Transactional
    public void compensateFailedPaymentInitiation(UUID orderId, UUID reservationId) {
        // Global lock order: Reservation -> Stock (inside releaseReservation) -> Order (FOR UPDATE).
        inventoryFacade.releaseReservation(reservationId);
        Order order = orderRepository
                .findByIdForUpdate(orderId)
                .orElseThrow(() -> new IllegalStateException("Order missing during compensation: " + orderId));
        order.cancel(clock.instant());
        orderRepository.save(order);
    }

    public record PlacedOrderTxResult(
            UUID orderId,
            String sku,
            int quantity,
            int unitPriceCents,
            int totalCents,
            String currency,
            OrderStatus status,
            UUID reservationId,
            Instant reservationExpiresAt,
            Instant createdAt) {}
}
