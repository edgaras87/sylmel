package com.sylmel.catalog.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sylmel.catalog.BatchSaleStatus;
import com.sylmel.shared.DomainException;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class BatchSaleTest {

    private static final Instant T0 = Instant.parse("2026-12-17T10:00:00Z");
    private static final Instant T1 = Instant.parse("2026-12-17T11:00:00Z");
    private static final Instant T2 = Instant.parse("2026-12-17T12:00:00Z");

    @Test
    void scheduleCreatesBatchSaleInScheduledStateWithEurCurrency() {
        BatchSale sale = BatchSale.schedule("BF-2026-500G", "Black Forest Fir Honeydew", 1850, T0);

        assertThat(sale.getId()).isNotNull();
        assertThat(sale.getSku()).isEqualTo("BF-2026-500G");
        assertThat(sale.getName()).isEqualTo("Black Forest Fir Honeydew");
        assertThat(sale.getUnitPriceCents()).isEqualTo(1850);
        assertThat(sale.getCurrency()).isEqualTo("EUR");
        assertThat(sale.getStatus()).isEqualTo(BatchSaleStatus.SCHEDULED);
        assertThat(sale.getCreatedAt()).isEqualTo(T0);
        assertThat(sale.getOpenedAt()).isNull();
        assertThat(sale.getClosedAt()).isNull();
    }

    @Test
    void transitionsMonotonicallyFromScheduledToOpenToClosed() {
        BatchSale sale = BatchSale.schedule("BF-2026-500G", "Black Forest Fir Honeydew", 1850, T0);

        sale.open(T1);
        assertThat(sale.getStatus()).isEqualTo(BatchSaleStatus.OPEN);
        assertThat(sale.getOpenedAt()).isEqualTo(T1);
        assertThat(sale.getClosedAt()).isNull();

        sale.close(T2);
        assertThat(sale.getStatus()).isEqualTo(BatchSaleStatus.CLOSED);
        assertThat(sale.getOpenedAt()).isEqualTo(T1);
        assertThat(sale.getClosedAt()).isEqualTo(T2);
    }

    @Test
    void rejectsClosingBeforeOpening() {
        BatchSale sale = BatchSale.schedule("BF-2026-500G", "Black Forest Fir Honeydew", 1850, T0);

        assertThatThrownBy(() -> sale.close(T1))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> {
                    DomainException de = (DomainException) ex;
                    assertThat(de.getCode()).isEqualTo("INVALID_STATE_TRANSITION");
                    assertThat(de.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                });
        assertThat(sale.getStatus()).isEqualTo(BatchSaleStatus.SCHEDULED);
    }

    @Test
    void rejectsOpeningWhenAlreadyOpen() {
        BatchSale sale = BatchSale.schedule("BF-2026-500G", "Black Forest Fir Honeydew", 1850, T0);
        sale.open(T1);

        assertThatThrownBy(() -> sale.open(T2))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> {
                    DomainException de = (DomainException) ex;
                    assertThat(de.getCode()).isEqualTo("INVALID_STATE_TRANSITION");
                    assertThat(de.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                });
        assertThat(sale.getOpenedAt()).isEqualTo(T1);
    }

    @Test
    void rejectsReopeningOrClosingAgainOnceClosed() {
        BatchSale sale = BatchSale.schedule("BF-2026-500G", "Black Forest Fir Honeydew", 1850, T0);
        sale.open(T1);
        sale.close(T2);

        assertThatThrownBy(() -> sale.open(T2.plusSeconds(60)))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> {
                    DomainException de = (DomainException) ex;
                    assertThat(de.getCode()).isEqualTo("INVALID_STATE_TRANSITION");
                    assertThat(de.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                });

        assertThatThrownBy(() -> sale.close(T2.plusSeconds(60)))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> {
                    DomainException de = (DomainException) ex;
                    assertThat(de.getCode()).isEqualTo("INVALID_STATE_TRANSITION");
                    assertThat(de.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                });
        assertThat(sale.getStatus()).isEqualTo(BatchSaleStatus.CLOSED);
    }
}
