package com.sylmel.inventory.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class StockTest {

    private static final Instant T0 = Instant.parse("2026-12-17T10:00:00Z");

    @Test
    void initializeSetsAllFourBucketsBalanced() {
        Stock stock = Stock.initialize("BF-2026-500G", 250, T0);

        assertThat(stock.getSku()).isEqualTo("BF-2026-500G");
        assertThat(stock.getTotalQuantity()).isEqualTo(250);
        assertThat(stock.getAvailableQuantity()).isEqualTo(250);
        assertThat(stock.getReservedQuantity()).isZero();
        assertThat(stock.getSoldQuantity()).isZero();
        assertThat(stock.getCreatedAt()).isEqualTo(T0);
        assertThat(stock.getUpdatedAt()).isEqualTo(T0);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, -100})
    void initializeRejectsNonPositiveInitialQuantity(int invalidQuantity) {
        assertThatThrownBy(() -> Stock.initialize("BF-2026-500G", invalidQuantity, T0))
                .isInstanceOf(RuntimeException.class);
    }

    @Test
    void initializeRejectsBlankSku() {
        assertThatThrownBy(() -> Stock.initialize("   ", 10, T0))
                .isInstanceOf(RuntimeException.class);
    }
}
