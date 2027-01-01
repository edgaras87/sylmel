package com.sylmel.ordering.internal.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.sylmel.inventory.InventoryFacade;
import com.sylmel.inventory.ReservationStatus;
import com.sylmel.inventory.ReservationView;
import com.sylmel.ordering.internal.domain.Order;
import com.sylmel.ordering.internal.domain.OrderRepository;
import com.sylmel.payments.PaymentsFacade;
import com.sylmel.shared.DomainException;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

// Deterministically covers the last-unit INSUFFICIENT_STOCK replay branch without relying on thread-scheduling timing.
@ExtendWith(MockitoExtension.class)
class CheckoutServiceTest {

    private static final String SKU = "BF-2026-500G";
    private static final Instant NOW = Instant.parse("2026-12-20T12:00:00Z");

    @Mock
    private OrderPlacementTx orderPlacementTx;

    @Mock
    private PaymentsFacade paymentsFacade;

    @Mock
    private InventoryFacade inventoryFacade;

    @Mock
    private OrderRepository orderRepository;

    private CheckoutService checkoutService;

    @BeforeEach
    void setUp() {
        checkoutService = new CheckoutService(
                orderPlacementTx, paymentsFacade, inventoryFacade, orderRepository);
    }

    @Test
    void replaysWinningOrderWhenSameIdempotencyKeyHitsInsufficientStockOnLastUnit() {
        UUID reservationId = UUID.randomUUID();
        Order winner = Order.place(SKU, 1, 1850, "EUR", reservationId, "key-last-1", NOW);
        winner.attachPaymentSession("sess-1", "https://psp.example/pay/sess-1", NOW);
        ReservationView reservation = new ReservationView(
                reservationId, SKU, 1, ReservationStatus.ACTIVE, NOW, NOW.plus(Duration.ofMinutes(15)), NOW);

        when(orderRepository.findByIdempotencyKey("key-last-1"))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(winner));
        when(orderPlacementTx.reserveAndCreateOrder(SKU, 1, "key-last-1"))
                .thenThrow(new DomainException("INSUFFICIENT_STOCK", HttpStatus.CONFLICT, "Out of stock"));
        when(inventoryFacade.getReservation(reservationId)).thenReturn(reservation);

        CheckoutResult result = checkoutService.placeOrder(SKU, 1, "key-last-1");

        assertThat(result.replayed()).isTrue();
        assertThat(result.response().id()).isEqualTo(winner.getId());
        assertThat(result.response().reservationId()).isEqualTo(reservationId);
        assertThat(result.response().paymentSessionId()).isEqualTo("sess-1");
        verifyNoInteractions(paymentsFacade);
    }

    @Test
    void throwsIdempotencyConflictWhenWinningOrderHasDifferentPayloadAfterInsufficientStock() {
        Order winner = Order.place(SKU, 1, 1850, "EUR", UUID.randomUUID(), "key-last-2", NOW);

        when(orderRepository.findByIdempotencyKey("key-last-2"))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(winner));
        when(orderPlacementTx.reserveAndCreateOrder(SKU, 2, "key-last-2"))
                .thenThrow(new DomainException("INSUFFICIENT_STOCK", HttpStatus.CONFLICT, "Out of stock"));

        assertThatThrownBy(() -> checkoutService.placeOrder(SKU, 2, "key-last-2"))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> {
                    DomainException de = (DomainException) ex;
                    assertThat(de.getCode()).isEqualTo("IDEMPOTENCY_CONFLICT");
                    assertThat(de.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                });
        verifyNoInteractions(paymentsFacade);
    }

    @Test
    void rethrowsInsufficientStockWhenAnotherShopperWonLastUnit() {
        when(orderRepository.findByIdempotencyKey("key-other-shopper"))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.empty());
        when(orderPlacementTx.reserveAndCreateOrder(SKU, 1, "key-other-shopper"))
                .thenThrow(new DomainException("INSUFFICIENT_STOCK", HttpStatus.CONFLICT, "Out of stock"));

        assertThatThrownBy(() -> checkoutService.placeOrder(SKU, 1, "key-other-shopper"))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> {
                    DomainException de = (DomainException) ex;
                    assertThat(de.getCode()).isEqualTo("INSUFFICIENT_STOCK");
                    assertThat(de.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                });
        verifyNoInteractions(paymentsFacade);
    }
}
