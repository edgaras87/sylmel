package com.sylmel.inventory;

import static org.assertj.core.api.Assertions.assertThat;

import com.sylmel.TestcontainersConfiguration;
import com.sylmel.shared.DomainException;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
class InventoryConcurrencyIntegrationTest {

    private static final String SKU = "BF-2026-500G";

    @Autowired
    private InventoryFacade inventoryFacade;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void resetTables() {
        jdbcTemplate.execute("DELETE FROM orders");
        jdbcTemplate.execute("DELETE FROM reservations");
        jdbcTemplate.execute("DELETE FROM batch_sales");
        jdbcTemplate.execute("DELETE FROM stocks");
    }

    @Test
    void fiftyThreadsRacingForFiveJarsNeverOversell() throws Exception {
        inventoryFacade.initializeStock(SKU, 5);

        BurstResult result = runReserveBurst(50, 1);

        assertThat(result.unexpectedErrors()).isEmpty();
        assertThat(result.successes()).isEqualTo(5);
        assertThat(result.insufficientStock()).isEqualTo(45);

        StockView stock = inventoryFacade.getStock(SKU);
        assertThat(stock.totalQuantity()).isEqualTo(5);
        assertThat(stock.availableQuantity()).isZero();
        assertThat(stock.reservedQuantity()).isEqualTo(5);
        assertThat(stock.soldQuantity()).isZero();
        assertThat(stock.availableQuantity() + stock.reservedQuantity() + stock.soldQuantity())
                .isEqualTo(stock.totalQuantity());

        Integer activeReservedSum = jdbcTemplate.queryForObject(
                "SELECT COALESCE(SUM(quantity), 0) FROM reservations WHERE sku = ? AND status = 'ACTIVE'",
                Integer.class,
                SKU);
        assertThat(activeReservedSum).isEqualTo(stock.reservedQuantity());
    }

    @Test
    void fiftyThreadsRequestingTwoJarsEachForFiveJarsRespectRemainder() throws Exception {
        inventoryFacade.initializeStock(SKU, 5);

        BurstResult result = runReserveBurst(50, 2);

        assertThat(result.unexpectedErrors()).isEmpty();
        assertThat(result.successes()).isEqualTo(2);
        assertThat(result.insufficientStock()).isEqualTo(48);

        StockView stock = inventoryFacade.getStock(SKU);
        assertThat(stock.totalQuantity()).isEqualTo(5);
        assertThat(stock.availableQuantity()).isEqualTo(1);
        assertThat(stock.reservedQuantity()).isEqualTo(4);
        assertThat(stock.soldQuantity()).isZero();
        assertThat(stock.availableQuantity() + stock.reservedQuantity() + stock.soldQuantity())
                .isEqualTo(stock.totalQuantity());

        Integer activeReservedSum = jdbcTemplate.queryForObject(
                "SELECT COALESCE(SUM(quantity), 0) FROM reservations WHERE sku = ? AND status = 'ACTIVE'",
                Integer.class,
                SKU);
        assertThat(activeReservedSum).isEqualTo(4);
    }

    @Test
    void concurrentReserveAndReleasePreserveStockConservation() throws Exception {
        inventoryFacade.initializeStock(SKU, 10);
        List<UUID> initialReservations = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            initialReservations.add(inventoryFacade.reserveStock(SKU, 1).id());
        }

        int releaseThreads = initialReservations.size();
        int reserveThreads = 20;
        int totalThreads = releaseThreads + reserveThreads;

        CountDownLatch ready = new CountDownLatch(totalThreads);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(totalThreads);

        AtomicInteger releaseSuccesses = new AtomicInteger();
        AtomicInteger reserveSuccesses = new AtomicInteger();
        AtomicInteger insufficientStock = new AtomicInteger();
        Queue<Throwable> unexpectedErrors = new ConcurrentLinkedQueue<>();

        ExecutorService pool = Executors.newFixedThreadPool(totalThreads);
        try {
            for (UUID reservationId : initialReservations) {
                pool.submit(() -> {
                    ready.countDown();
                    try {
                        start.await();
                        inventoryFacade.releaseReservation(reservationId);
                        releaseSuccesses.incrementAndGet();
                    } catch (Throwable t) {
                        unexpectedErrors.add(t);
                    } finally {
                        done.countDown();
                    }
                });
            }

            for (int i = 0; i < reserveThreads; i++) {
                pool.submit(() -> {
                    ready.countDown();
                    try {
                        start.await();
                        inventoryFacade.reserveStock(SKU, 1);
                        reserveSuccesses.incrementAndGet();
                    } catch (DomainException de) {
                        if ("INSUFFICIENT_STOCK".equals(de.getCode())) {
                            insufficientStock.incrementAndGet();
                        } else {
                            unexpectedErrors.add(de);
                        }
                    } catch (Throwable t) {
                        unexpectedErrors.add(t);
                    } finally {
                        done.countDown();
                    }
                });
            }

            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            assertThat(done.await(30, TimeUnit.SECONDS)).isTrue();
        } finally {
            pool.shutdownNow();
            pool.awaitTermination(5, TimeUnit.SECONDS);
        }

        assertThat(unexpectedErrors).isEmpty();
        assertThat(releaseSuccesses.get()).isEqualTo(5);
        assertThat(reserveSuccesses.get() + insufficientStock.get()).isEqualTo(reserveThreads);
        assertThat(reserveSuccesses.get()).isBetween(5, 10);

        StockView stock = inventoryFacade.getStock(SKU);
        assertThat(stock.totalQuantity()).isEqualTo(10);
        assertThat(stock.soldQuantity()).isZero();
        assertThat(stock.reservedQuantity()).isEqualTo(reserveSuccesses.get());
        assertThat(stock.availableQuantity()).isEqualTo(10 - reserveSuccesses.get());
        assertThat(stock.availableQuantity() + stock.reservedQuantity() + stock.soldQuantity())
                .isEqualTo(stock.totalQuantity());

        Integer activeReservedSum = jdbcTemplate.queryForObject(
                "SELECT COALESCE(SUM(quantity), 0) FROM reservations WHERE sku = ? AND status = 'ACTIVE'",
                Integer.class,
                SKU);
        Integer releasedCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM reservations WHERE sku = ? AND status = 'RELEASED'",
                Integer.class,
                SKU);
        assertThat(activeReservedSum).isEqualTo(stock.reservedQuantity());
        assertThat(releasedCount).isEqualTo(5);
    }

    private BurstResult runReserveBurst(int threadCount, int quantityPerThread) throws InterruptedException {
        CountDownLatch ready = new CountDownLatch(threadCount);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threadCount);

        AtomicInteger successes = new AtomicInteger();
        AtomicInteger insufficientStock = new AtomicInteger();
        Queue<Throwable> unexpectedErrors = new ConcurrentLinkedQueue<>();

        ExecutorService pool = Executors.newFixedThreadPool(threadCount);
        try {
            for (int i = 0; i < threadCount; i++) {
                pool.submit(() -> {
                    ready.countDown();
                    try {
                        start.await();
                        inventoryFacade.reserveStock(SKU, quantityPerThread);
                        successes.incrementAndGet();
                    } catch (DomainException de) {
                        if ("INSUFFICIENT_STOCK".equals(de.getCode())) {
                            insufficientStock.incrementAndGet();
                        } else {
                            unexpectedErrors.add(de);
                        }
                    } catch (Throwable t) {
                        unexpectedErrors.add(t);
                    } finally {
                        done.countDown();
                    }
                });
            }

            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            assertThat(done.await(30, TimeUnit.SECONDS)).isTrue();
        } finally {
            pool.shutdownNow();
            pool.awaitTermination(5, TimeUnit.SECONDS);
        }

        return new BurstResult(successes.get(), insufficientStock.get(), List.copyOf(unexpectedErrors));
    }

    private record BurstResult(int successes, int insufficientStock, List<Throwable> unexpectedErrors) {}
}
