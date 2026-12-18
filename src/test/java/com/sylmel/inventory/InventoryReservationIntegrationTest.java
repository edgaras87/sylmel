package com.sylmel.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sylmel.TestcontainersConfiguration;
import com.sylmel.shared.DomainException;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
class InventoryReservationIntegrationTest {

    private static final String SKU = "BF-2026-500G";

    @Autowired
    private InventoryFacade inventoryFacade;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void resetTables() {
        jdbcTemplate.execute("DELETE FROM reservations");
        jdbcTemplate.execute("DELETE FROM stocks");
    }

    @Test
    void reserveAndReleaseUpdateFourBucketsAndPersistReservation() {
        inventoryFacade.initializeStock(SKU, 10);

        ReservationView reserved = inventoryFacade.reserveStock(SKU, 3);

        assertThat(reserved.id()).isNotNull();
        assertThat(reserved.sku()).isEqualTo(SKU);
        assertThat(reserved.quantity()).isEqualTo(3);
        assertThat(reserved.status()).isEqualTo(ReservationStatus.ACTIVE);
        assertThat(Duration.between(reserved.createdAt(), reserved.expiresAt()))
                .isEqualTo(Duration.ofMinutes(15));

        StockView afterReserve = inventoryFacade.getStock(SKU);
        assertThat(afterReserve.availableQuantity()).isEqualTo(7);
        assertThat(afterReserve.reservedQuantity()).isEqualTo(3);
        assertThat(afterReserve.soldQuantity()).isZero();

        ReservationView released = inventoryFacade.releaseReservation(reserved.id());
        assertThat(released.status()).isEqualTo(ReservationStatus.RELEASED);

        StockView afterRelease = inventoryFacade.getStock(SKU);
        assertThat(afterRelease.availableQuantity()).isEqualTo(10);
        assertThat(afterRelease.reservedQuantity()).isZero();
        assertThat(afterRelease.soldQuantity()).isZero();
    }

    @Test
    void reserveStockRejectsInsufficientStockWithoutMutatingBuckets() {
        inventoryFacade.initializeStock(SKU, 3);

        assertThatThrownBy(() -> inventoryFacade.reserveStock(SKU, 4))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> {
                    DomainException de = (DomainException) ex;
                    assertThat(de.getCode()).isEqualTo("INSUFFICIENT_STOCK");
                    assertThat(de.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                });

        StockView stock = inventoryFacade.getStock(SKU);
        assertThat(stock.availableQuantity()).isEqualTo(3);
        assertThat(stock.reservedQuantity()).isZero();
    }

    @Test
    void releaseReservationTwiceIsRejected() {
        inventoryFacade.initializeStock(SKU, 10);
        ReservationView reserved = inventoryFacade.reserveStock(SKU, 2);
        inventoryFacade.releaseReservation(reserved.id());

        assertThatThrownBy(() -> inventoryFacade.releaseReservation(reserved.id()))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> {
                    DomainException de = (DomainException) ex;
                    assertThat(de.getCode()).isEqualTo("INVALID_STATE_TRANSITION");
                    assertThat(de.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                });

        StockView stock = inventoryFacade.getStock(SKU);
        assertThat(stock.availableQuantity()).isEqualTo(10);
        assertThat(stock.reservedQuantity()).isZero();
    }

    @Test
    void getAndReleaseUnknownReservationThrowNotFound() {
        UUID missingId = UUID.randomUUID();

        assertThatThrownBy(() -> inventoryFacade.getReservation(missingId))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> {
                    DomainException de = (DomainException) ex;
                    assertThat(de.getCode()).isEqualTo("RESERVATION_NOT_FOUND");
                    assertThat(de.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                });

        assertThatThrownBy(() -> inventoryFacade.releaseReservation(missingId))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> {
                    DomainException de = (DomainException) ex;
                    assertThat(de.getCode()).isEqualTo("RESERVATION_NOT_FOUND");
                    assertThat(de.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                });
    }
}
