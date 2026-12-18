package com.sylmel.ordering.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sylmel.ordering.OrderStatus;
import com.sylmel.shared.DomainException;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;

class OrderTest {

    private static final Instant T0 = Instant.parse("2026-12-17T10:00:00Z");
    private static final Instant T1 = Instant.parse("2026-12-17T10:01:00Z");
    private static final Instant T2 = Instant.parse("2026-12-17T10:02:00Z");

    @Test
    void placeComputesTotalCentsAndStartsAwaitingPayment() {
        UUID reservationId = UUID.randomUUID();
        Order order = Order.place("BF-2026-500G", 2, 1850, "EUR", reservationId, T0);

        assertThat(order.getId()).isNotNull();
        assertThat(order.getSku()).isEqualTo("BF-2026-500G");
        assertThat(order.getQuantity()).isEqualTo(2);
        assertThat(order.getUnitPriceCents()).isEqualTo(1850);
        assertThat(order.getTotalCents()).isEqualTo(3700);
        assertThat(order.getCurrency()).isEqualTo("EUR");
        assertThat(order.getStatus()).isEqualTo(OrderStatus.AWAITING_PAYMENT);
        assertThat(order.getReservationId()).isEqualTo(reservationId);
        assertThat(order.getPaymentSessionId()).isNull();
        assertThat(order.getCreatedAt()).isEqualTo(T0);
        assertThat(order.getUpdatedAt()).isEqualTo(T0);
    }

    @Test
    void placeRejectsQuantityAbovePerOrderCap() {
        assertThatThrownBy(() -> Order.place("BF-2026-500G", 7, 1850, "EUR", UUID.randomUUID(), T0))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> {
                    DomainException de = (DomainException) ex;
                    assertThat(de.getCode()).isEqualTo("QUANTITY_CAP_EXCEEDED");
                    assertThat(de.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                });
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    void placeRejectsNonPositiveQuantity(int invalidQuantity) {
        assertThatThrownBy(() -> Order.place("BF-2026-500G", invalidQuantity, 1850, "EUR", UUID.randomUUID(), T0))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void attachPaymentSessionStoresSessionIdWhileAwaitingPayment() {
        Order order = Order.place("BF-2026-500G", 1, 1850, "EUR", UUID.randomUUID(), T0);

        order.attachPaymentSession("psp_sess_abc123", T1);

        assertThat(order.getPaymentSessionId()).isEqualTo("psp_sess_abc123");
        assertThat(order.getUpdatedAt()).isEqualTo(T1);
    }

    @Test
    void cancelTransitionsAwaitingPaymentToCancelled() {
        Order order = Order.place("BF-2026-500G", 1, 1850, "EUR", UUID.randomUUID(), T0);

        order.cancel(T1);

        assertThat(order.getStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(order.getUpdatedAt()).isEqualTo(T1);
    }

    @Test
    void cancelRejectsAlreadyCancelledOrder() {
        Order order = Order.place("BF-2026-500G", 1, 1850, "EUR", UUID.randomUUID(), T0);
        order.cancel(T1);

        assertThatThrownBy(() -> order.cancel(T2))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> {
                    DomainException de = (DomainException) ex;
                    assertThat(de.getCode()).isEqualTo("INVALID_STATE_TRANSITION");
                    assertThat(de.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                });
    }
}
