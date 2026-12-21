package com.sylmel.inventory.internal.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sylmel.shared.DomainException;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;

class StockTest {

    private static final Instant T0 = Instant.parse("2026-12-17T10:00:00Z");
    private static final Instant T1 = Instant.parse("2026-12-17T10:05:00Z");
    private static final Instant T2 = Instant.parse("2026-12-17T10:10:00Z");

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

    @Test
    void reserveMovesQuantityFromAvailableToReserved() {
        Stock stock = Stock.initialize("BF-2026-500G", 10, T0);

        stock.reserve(3, T1);

        assertThat(stock.getTotalQuantity()).isEqualTo(10);
        assertThat(stock.getAvailableQuantity()).isEqualTo(7);
        assertThat(stock.getReservedQuantity()).isEqualTo(3);
        assertThat(stock.getSoldQuantity()).isZero();
        assertThat(stock.getUpdatedAt()).isEqualTo(T1);
    }

    @Test
    void reserveRejectsWhenAvailableStockIsInsufficient() {
        Stock stock = Stock.initialize("BF-2026-500G", 3, T0);

        assertThatThrownBy(() -> stock.reserve(4, T1))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> {
                    DomainException de = (DomainException) ex;
                    assertThat(de.getCode()).isEqualTo("INSUFFICIENT_STOCK");
                    assertThat(de.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                });

        assertThat(stock.getAvailableQuantity()).isEqualTo(3);
        assertThat(stock.getReservedQuantity()).isZero();
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    void reserveRejectsNonPositiveQuantity(int invalidQuantity) {
        Stock stock = Stock.initialize("BF-2026-500G", 10, T0);

        assertThatThrownBy(() -> stock.reserve(invalidQuantity, T1))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void releaseMovesQuantityFromReservedBackToAvailable() {
        Stock stock = Stock.initialize("BF-2026-500G", 10, T0);
        stock.reserve(4, T1);

        stock.release(4, T2);

        assertThat(stock.getTotalQuantity()).isEqualTo(10);
        assertThat(stock.getAvailableQuantity()).isEqualTo(10);
        assertThat(stock.getReservedQuantity()).isZero();
        assertThat(stock.getSoldQuantity()).isZero();
        assertThat(stock.getUpdatedAt()).isEqualTo(T2);
    }

    @Test
    void releaseRejectsMoreThanReserved() {
        Stock stock = Stock.initialize("BF-2026-500G", 10, T0);
        stock.reserve(2, T1);

        assertThatThrownBy(() -> stock.release(3, T2))
                .isInstanceOf(IllegalStateException.class);

        assertThat(stock.getAvailableQuantity()).isEqualTo(8);
        assertThat(stock.getReservedQuantity()).isEqualTo(2);
    }

    @Test
    void commitMovesQuantityFromReservedToSold() {
        Stock stock = Stock.initialize("BF-2026-500G", 10, T0);
        stock.reserve(4, T1);

        stock.commit(4, T2);

        assertThat(stock.getTotalQuantity()).isEqualTo(10);
        assertThat(stock.getAvailableQuantity()).isEqualTo(6);
        assertThat(stock.getReservedQuantity()).isZero();
        assertThat(stock.getSoldQuantity()).isEqualTo(4);
        assertThat(stock.getUpdatedAt()).isEqualTo(T2);
    }

    @Test
    void commitRejectsMoreThanReserved() {
        Stock stock = Stock.initialize("BF-2026-500G", 10, T0);
        stock.reserve(2, T1);

        assertThatThrownBy(() -> stock.commit(3, T2))
                .isInstanceOf(IllegalStateException.class);

        assertThat(stock.getAvailableQuantity()).isEqualTo(8);
        assertThat(stock.getReservedQuantity()).isEqualTo(2);
        assertThat(stock.getSoldQuantity()).isZero();
    }
}
