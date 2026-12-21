package com.sylmel.ordering.internal.domain;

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
        Order order = Order.place("BF-2026-500G", 2, 1850, "EUR", reservationId, "idem-key-1", T0);

        assertThat(order.getId()).isNotNull();
        assertThat(order.getSku()).isEqualTo("BF-2026-500G");
        assertThat(order.getQuantity()).isEqualTo(2);
        assertThat(order.getUnitPriceCents()).isEqualTo(1850);
        assertThat(order.getTotalCents()).isEqualTo(3700);
        assertThat(order.getCurrency()).isEqualTo("EUR");
        assertThat(order.getStatus()).isEqualTo(OrderStatus.AWAITING_PAYMENT);
        assertThat(order.getReservationId()).isEqualTo(reservationId);
        assertThat(order.getIdempotencyKey()).isEqualTo("idem-key-1");
        assertThat(order.getPaymentSessionId()).isNull();
        assertThat(order.getPaymentRedirectUrl()).isNull();
        assertThat(order.getCreatedAt()).isEqualTo(T0);
        assertThat(order.getUpdatedAt()).isEqualTo(T0);
    }

    @Test
    void placeRejectsQuantityAbovePerOrderCap() {
        assertThatThrownBy(() -> Order.place("BF-2026-500G", 7, 1850, "EUR", UUID.randomUUID(), "idem-key-2", T0))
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
        assertThatThrownBy(() ->
                        Order.place("BF-2026-500G", invalidQuantity, 1850, "EUR", UUID.randomUUID(), "idem-key-3", T0))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void placeRejectsBlankOrOverlongIdempotencyKey() {
        assertThatThrownBy(() -> Order.place("BF-2026-500G", 1, 1850, "EUR", UUID.randomUUID(), "   ", T0))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> {
                    DomainException de = (DomainException) ex;
                    assertThat(de.getCode()).isEqualTo("INVALID_IDEMPOTENCY_KEY");
                    assertThat(de.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                });

        String tooLong = "k".repeat(Order.MAX_IDEMPOTENCY_KEY_LENGTH + 1);
        assertThatThrownBy(() -> Order.place("BF-2026-500G", 1, 1850, "EUR", UUID.randomUUID(), tooLong, T0))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> {
                    DomainException de = (DomainException) ex;
                    assertThat(de.getCode()).isEqualTo("INVALID_IDEMPOTENCY_KEY");
                    assertThat(de.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                });
    }

    @Test
    void attachPaymentSessionStoresSessionIdAndRedirectUrlWhileAwaitingPayment() {
        Order order = Order.place("BF-2026-500G", 1, 1850, "EUR", UUID.randomUUID(), "idem-key-4", T0);

        order.attachPaymentSession("psp_sess_abc123", "https://stub-psp.sylmel.local/pay/psp_sess_abc123", T1);

        assertThat(order.getPaymentSessionId()).isEqualTo("psp_sess_abc123");
        assertThat(order.getPaymentRedirectUrl()).isEqualTo("https://stub-psp.sylmel.local/pay/psp_sess_abc123");
        assertThat(order.getUpdatedAt()).isEqualTo(T1);
    }

    @Test
    void matchesRequestComparesNormalizedSkuAndQuantity() {
        Order order = Order.place("BF-2026-500G", 2, 1850, "EUR", UUID.randomUUID(), "idem-key-5", T0);

        assertThat(order.matchesRequest("BF-2026-500G", 2)).isTrue();
        assertThat(order.matchesRequest("  BF-2026-500G  ", 2)).isTrue();
        assertThat(order.matchesRequest("BF-2026-500G", 3)).isFalse();
        assertThat(order.matchesRequest("OTHER-SKU", 2)).isFalse();
        assertThat(order.matchesRequest(null, 2)).isFalse();
    }

    @Test
    void cancelTransitionsAwaitingPaymentToCancelled() {
        Order order = Order.place("BF-2026-500G", 1, 1850, "EUR", UUID.randomUUID(), "idem-key-6", T0);

        order.cancel(T1);

        assertThat(order.getStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(order.getUpdatedAt()).isEqualTo(T1);
    }

    @Test
    void cancelRejectsAlreadyCancelledOrder() {
        Order order = Order.place("BF-2026-500G", 1, 1850, "EUR", UUID.randomUUID(), "idem-key-7", T0);
        order.cancel(T1);

        assertThatThrownBy(() -> order.cancel(T2))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> {
                    DomainException de = (DomainException) ex;
                    assertThat(de.getCode()).isEqualTo("INVALID_STATE_TRANSITION");
                    assertThat(de.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                });
    }

    @Test
    void confirmTransitionsAwaitingPaymentToConfirmed() {
        Order order = Order.place("BF-2026-500G", 2, 1850, "EUR", UUID.randomUUID(), "idem-key-8", T0);

        order.confirm(T1);

        assertThat(order.getStatus()).isEqualTo(OrderStatus.CONFIRMED);
        assertThat(order.getUpdatedAt()).isEqualTo(T1);
    }

    @Test
    void confirmRejectsAlreadyConfirmedOrCancelledOrder() {
        Order confirmed = Order.place("BF-2026-500G", 1, 1850, "EUR", UUID.randomUUID(), "idem-key-9", T0);
        confirmed.confirm(T1);

        assertThatThrownBy(() -> confirmed.confirm(T2))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> {
                    DomainException de = (DomainException) ex;
                    assertThat(de.getCode()).isEqualTo("INVALID_STATE_TRANSITION");
                    assertThat(de.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                });

        Order cancelled = Order.place("BF-2026-500G", 1, 1850, "EUR", UUID.randomUUID(), "idem-key-10", T0);
        cancelled.cancel(T1);

        assertThatThrownBy(() -> cancelled.confirm(T2))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> {
                    DomainException de = (DomainException) ex;
                    assertThat(de.getCode()).isEqualTo("INVALID_STATE_TRANSITION");
                    assertThat(de.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                });
    }
}
