package com.sylmel.inventory;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sylmel.MutableClock;
import com.sylmel.MutableClockConfiguration;
import com.sylmel.TestcontainersConfiguration;
import com.sylmel.payments.internal.gateway.StubPaymentGateway;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestcontainersConfiguration.class, MutableClockConfiguration.class})
@TestPropertySource(
        properties = {
            "sylmel.inventory.expiry-sweep-enabled=false",
            "sylmel.inventory.expiry-sweep-batch-size=2"
        })
class ReservationExpiryIntegrationTest {

    private static final String SKU = "BF-2026-500G";
    private static final Instant BASE_TIME = Instant.parse("2026-12-20T12:00:00Z");

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private InventoryFacade inventoryFacade;

    @Autowired
    private StubPaymentGateway stubPaymentGateway;

    @Autowired
    private MutableClock mutableClock;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @BeforeEach
    void resetState() {
        mutableClock.setInstant(BASE_TIME);
        stubPaymentGateway.reset();
        jdbcTemplate.execute("DELETE FROM payment_webhook_events");
        jdbcTemplate.execute("DELETE FROM orders");
        jdbcTemplate.execute("DELETE FROM reservations");
        jdbcTemplate.execute("DELETE FROM batch_sales");
        jdbcTemplate.execute("DELETE FROM stocks");
    }

    @AfterEach
    void restoreClock() {
        mutableClock.resetToNow();
    }

    @Test
    void partialIndexOnActiveReservationsExpiresAtExistsInPostgres() {
        String indexDef = jdbcTemplate.queryForObject(
                """
                SELECT indexdef
                FROM pg_indexes
                WHERE tablename = 'reservations'
                  AND indexname = 'idx_reservations_active_expires_at'
                """,
                String.class);

        assertThat(indexDef)
                .isNotNull()
                .contains("(expires_at)")
                .contains("= 'ACTIVE'");
    }

    @Test
    void sweepDoesNotExpireBeforeDeadlineAndRecyclesStockAtExactDeadline() throws Exception {
        createAndOpenSale(SKU, 1850, 10);
        PlacedOrder order = placeOrder(SKU, 2);

        // 1ms before 15-minute deadline: must remain ACTIVE / AWAITING_PAYMENT.
        mutableClock.advance(Duration.ofMinutes(15).minusMillis(1));
        assertThat(inventoryFacade.expireStaleReservations()).isZero();
        assertThat(inventoryFacade.getReservation(order.reservationId()).status())
                .isEqualTo(ReservationStatus.ACTIVE);
        assertThat(getOrderStatus(order.orderId())).isEqualTo("AWAITING_PAYMENT");
        assertThat(inventoryFacade.getStock(SKU).availableQuantity()).isEqualTo(8);

        // At exact 15-minute deadline: sweeper expires reservation, cancels order, returns stock.
        mutableClock.advance(Duration.ofMillis(1));
        assertThat(inventoryFacade.expireStaleReservations()).isEqualTo(1);

        assertThat(inventoryFacade.getReservation(order.reservationId()).status())
                .isEqualTo(ReservationStatus.EXPIRED);
        assertThat(getOrderStatus(order.orderId())).isEqualTo("CANCELLED");

        StockView stock = inventoryFacade.getStock(SKU);
        assertThat(stock.totalQuantity()).isEqualTo(10);
        assertThat(stock.availableQuantity()).isEqualTo(10);
        assertThat(stock.reservedQuantity()).isZero();
        assertThat(stock.soldQuantity()).isZero();

        // Another shopper can now reserve recycled jars.
        PlacedOrder nextOrder = placeOrder(SKU, 6);
        assertThat(getOrderStatus(nextOrder.orderId())).isEqualTo("AWAITING_PAYMENT");
        assertThat(inventoryFacade.getStock(SKU).availableQuantity()).isEqualTo(4);
    }

    @Test
    void sweepRespectsBatchSizeAndDrainsAllExpiredReservationsAcrossTicks() throws Exception {
        createAndOpenSale(SKU, 1850, 10);
        List<PlacedOrder> orders = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            orders.add(placeOrder(SKU, 1));
        }
        assertThat(inventoryFacade.getStock(SKU).availableQuantity()).isEqualTo(5);
        assertThat(inventoryFacade.getStock(SKU).reservedQuantity()).isEqualTo(5);

        mutableClock.advance(Duration.ofMinutes(15));

        // Configured batch size = 2: drains 2 -> 2 -> 1 -> 0.
        assertThat(inventoryFacade.expireStaleReservations()).isEqualTo(2);
        assertThat(inventoryFacade.expireStaleReservations()).isEqualTo(2);
        assertThat(inventoryFacade.expireStaleReservations()).isEqualTo(1);
        assertThat(inventoryFacade.expireStaleReservations()).isZero();

        for (PlacedOrder order : orders) {
            assertThat(inventoryFacade.getReservation(order.reservationId()).status())
                    .isEqualTo(ReservationStatus.EXPIRED);
            assertThat(getOrderStatus(order.orderId())).isEqualTo("CANCELLED");
        }

        StockView stock = inventoryFacade.getStock(SKU);
        assertThat(stock.availableQuantity()).isEqualTo(10);
        assertThat(stock.reservedQuantity()).isZero();
        assertThat(stock.soldQuantity()).isZero();
    }

    @Test
    void commitReservationEvaluatesOnTouchExpiryUsingPostLockClock() throws Exception {
        createAndOpenSale(SKU, 1850, 10);
        PlacedOrder order = placeOrder(SKU, 2);

        // Start 1 second before the 15-minute deadline.
        mutableClock.advance(Duration.ofMinutes(15).minusSeconds(1));

        CountDownLatch lockAcquired = new CountDownLatch(1);
        CountDownLatch releaseLock = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> holderTx = pool.submit(() -> transactionTemplate.executeWithoutResult(status -> {
                jdbcTemplate.queryForObject(
                        "SELECT id FROM reservations WHERE id = ? FOR UPDATE",
                        UUID.class,
                        order.reservationId());
                lockAcquired.countDown();
                try {
                    assertThat(releaseLock.await(5, TimeUnit.SECONDS)).isTrue();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new RuntimeException(e);
                }
            }));

            assertThat(lockAcquired.await(5, TimeUnit.SECONDS)).isTrue();

            // Commit enters before deadline, then blocks on the reservation row lock.
            Future<CommitReservationResult> commitFuture =
                    pool.submit(() -> inventoryFacade.commitReservation(order.reservationId()));

            // Confirm commitReservation is blocked on PostgreSQL's row lock before advancing the clock.
            awaitLockWait();
            // Deadline passes while commitReservation is waiting on the lock.
            mutableClock.advance(Duration.ofSeconds(2));
            releaseLock.countDown();

            holderTx.get(10, TimeUnit.SECONDS);
            CommitReservationResult result = commitFuture.get(10, TimeUnit.SECONDS);

            assertThat(result.outcome()).isEqualTo(CommitOutcome.EXPIRED_ON_TOUCH);
            assertThat(result.reservation().status()).isEqualTo(ReservationStatus.EXPIRED);

            StockView stock = inventoryFacade.getStock(SKU);
            assertThat(stock.availableQuantity()).isEqualTo(10);
            assertThat(stock.reservedQuantity()).isZero();
            assertThat(stock.soldQuantity()).isZero();
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void overlappingMultiSkuExpirySweepsLockStocksInDeterministicOrderWithoutDeadlock() throws Exception {
        String skuA = "BF-2026-A";
        String skuB = "BF-2026-B";
        createAndOpenSale(skuA, 1850, 10);
        createAndOpenSale(skuB, 1850, 10);

        // Interleave SKUs across two batch-size-2 windows: [B, A] and [A, B].
        List<PlacedOrder> orders = new ArrayList<>();
        orders.add(placeOrder(skuB, 1));
        mutableClock.advance(Duration.ofMillis(10));
        orders.add(placeOrder(skuA, 1));
        mutableClock.advance(Duration.ofMillis(10));
        orders.add(placeOrder(skuA, 1));
        mutableClock.advance(Duration.ofMillis(10));
        orders.add(placeOrder(skuB, 1));

        mutableClock.advance(Duration.ofMinutes(15));

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Integer>> sweeps = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                sweeps.add(pool.submit(() -> {
                    ready.countDown();
                    start.await(5, TimeUnit.SECONDS);
                    return inventoryFacade.expireStaleReservations();
                }));
            }

            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            int totalExpired = 0;
            for (Future<Integer> sweep : sweeps) {
                totalExpired += sweep.get(10, TimeUnit.SECONDS);
            }
            assertThat(totalExpired).isEqualTo(4);

            for (PlacedOrder order : orders) {
                assertThat(inventoryFacade.getReservation(order.reservationId()).status())
                        .isEqualTo(ReservationStatus.EXPIRED);
                assertThat(getOrderStatus(order.orderId())).isEqualTo("CANCELLED");
            }

            assertThat(inventoryFacade.getStock(skuA).availableQuantity()).isEqualTo(10);
            assertThat(inventoryFacade.getStock(skuB).availableQuantity()).isEqualTo(10);
        } finally {
            pool.shutdownNow();
        }
    }

    private void createAndOpenSale(String sku, int unitPriceCents, int initialQuantity) throws Exception {
        ResponseEntity<String> createResponse = restTemplate.postForEntity(
                "/api/v1/batch-sales",
                Map.of(
                        "sku", sku,
                        "name", "Black Forest Harvest 2026 — 500g",
                        "unitPriceCents", unitPriceCents,
                        "initialQuantity", initialQuantity),
                String.class);
        assertThat(createResponse.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        String saleId = objectMapper.readTree(createResponse.getBody()).get("id").asText();

        ResponseEntity<String> openResponse =
                restTemplate.postForEntity("/api/v1/batch-sales/" + saleId + "/open", null, String.class);
        assertThat(openResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    private PlacedOrder placeOrder(String sku, int quantity) throws Exception {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("Idempotency-Key", UUID.randomUUID().toString());
        HttpEntity<Map<String, Object>> entity =
                new HttpEntity<>(Map.of("sku", sku, "quantity", quantity), headers);

        ResponseEntity<String> response = restTemplate.postForEntity("/api/v1/orders", entity, String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        JsonNode body = objectMapper.readTree(response.getBody());
        return new PlacedOrder(
                UUID.fromString(body.get("id").asText()),
                UUID.fromString(body.get("reservationId").asText()));
    }

    private String getOrderStatus(UUID orderId) throws Exception {
        ResponseEntity<String> response = restTemplate.getForEntity("/api/v1/orders/" + orderId, String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return objectMapper.readTree(response.getBody()).get("status").asText();
    }

    private record PlacedOrder(UUID orderId, UUID reservationId) {}

    private void awaitLockWait() throws InterruptedException {
        long deadlineNanos = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadlineNanos) {
            Integer waiting = jdbcTemplate.queryForObject(
                    """
                    SELECT COUNT(*)
                    FROM pg_stat_activity
                    WHERE datname = current_database()
                      AND pid <> pg_backend_pid()
                      AND state = 'active'
                      AND wait_event_type = 'Lock'
                    """,
                    Integer.class);
            if (waiting != null && waiting > 0) {
                return;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("Timed out waiting for concurrent transaction to block on PostgreSQL row lock");
    }
}
