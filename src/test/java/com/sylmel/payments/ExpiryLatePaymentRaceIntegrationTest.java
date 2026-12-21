package com.sylmel.payments;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sylmel.MutableClock;
import com.sylmel.MutableClockConfiguration;
import com.sylmel.TestcontainersConfiguration;
import com.sylmel.inventory.InventoryFacade;
import com.sylmel.inventory.ReservationStatus;
import com.sylmel.inventory.StockView;
import com.sylmel.payments.internal.web.PaymentWebhookController;
import com.sylmel.payments.internal.gateway.StubPaymentGateway;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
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

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestcontainersConfiguration.class, MutableClockConfiguration.class})
@TestPropertySource(properties = "sylmel.inventory.expiry-sweep-enabled=false")
class ExpiryLatePaymentRaceIntegrationTest {

    private static final String SKU = "BF-2026-500G";
    private static final int UNIT_PRICE_CENTS = 1850;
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

    @Value("${sylmel.payments.webhook-secret}")
    private String webhookSecret;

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
    void onTouchExpiryGuardRejectsLatePaymentBeforeSweeperAndTriggersRefund() throws Exception {
        createAndOpenSale(SKU, UNIT_PRICE_CENTS, 10);
        PlacedOrder order = placeOrder(SKU, 2);

        // Advance past 15-minute deadline WITHOUT running the sweeper.
        mutableClock.advance(Duration.ofMinutes(15).plusSeconds(1));

        ResponseEntity<String> response = postWebhook("evt_ontouch_late_1", order.orderId(), "SUCCEEDED");
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);

        assertThat(inventoryFacade.getReservation(order.reservationId()).status())
                .isEqualTo(ReservationStatus.EXPIRED);
        assertThat(getOrderStatus(order.orderId())).isEqualTo("CANCELLED");

        StockView stock = inventoryFacade.getStock(SKU);
        assertThat(stock.availableQuantity()).isEqualTo(10);
        assertThat(stock.reservedQuantity()).isZero();
        assertThat(stock.soldQuantity()).isZero();

        assertThat(stubPaymentGateway.getRecordedRefunds()).hasSize(1);
        RefundResult refund = stubPaymentGateway.getRecordedRefunds().getFirst();
        assertThat(refund.orderId()).isEqualTo(order.orderId());
        assertThat(refund.pspEventId()).isEqualTo("evt_ontouch_late_1");
        assertThat(refund.amountCents()).isEqualTo(UNIT_PRICE_CENTS * 2);
        assertThat(refund.currency()).isEqualTo("EUR");
    }

    @Test
    void latePaymentAfterSweeperAlreadyExpiredOrderNeverResurrectsAndTriggersSingleRefund() throws Exception {
        createAndOpenSale(SKU, UNIT_PRICE_CENTS, 10);
        PlacedOrder order = placeOrder(SKU, 2);

        mutableClock.advance(Duration.ofMinutes(15));
        assertThat(inventoryFacade.expireStaleReservations()).isEqualTo(1);
        assertThat(getOrderStatus(order.orderId())).isEqualTo("CANCELLED");

        ResponseEntity<String> first = postWebhook("evt_after_sweep_1", order.orderId(), "SUCCEEDED");
        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(objectMapper.readTree(first.getBody()).get("status").asText()).isEqualTo("PROCESSED");

        // Duplicate delivery of the same late pspEventId must NOT issue a second refund.
        ResponseEntity<String> duplicate = postWebhook("evt_after_sweep_1", order.orderId(), "SUCCEEDED");
        assertThat(duplicate.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(objectMapper.readTree(duplicate.getBody()).get("status").asText()).isEqualTo("DUPLICATE");

        assertThat(inventoryFacade.getReservation(order.reservationId()).status())
                .isEqualTo(ReservationStatus.EXPIRED);
        assertThat(getOrderStatus(order.orderId())).isEqualTo("CANCELLED");

        StockView stock = inventoryFacade.getStock(SKU);
        assertThat(stock.availableQuantity()).isEqualTo(10);
        assertThat(stock.reservedQuantity()).isZero();
        assertThat(stock.soldQuantity()).isZero();

        assertThat(stubPaymentGateway.getRecordedRefunds()).hasSize(1);
        assertThat(stubPaymentGateway.getRecordedRefunds().getFirst().orderId()).isEqualTo(order.orderId());
    }

    @Test
    void concurrentExpirySweepAndLatePaymentWebhookRaceSettlesCleanlyWithZeroDeadlocks() throws Exception {
        int orderCount = 20;
        createAndOpenSale(SKU, UNIT_PRICE_CENTS, orderCount);

        List<PlacedOrder> orders = new ArrayList<>();
        for (int i = 0; i < orderCount; i++) {
            orders.add(placeOrder(SKU, 1));
        }
        assertThat(inventoryFacade.getStock(SKU).availableQuantity()).isZero();
        assertThat(inventoryFacade.getStock(SKU).reservedQuantity()).isEqualTo(orderCount);

        // Advance to exact expiry deadline so sweeper and late webhooks collide on the exact same 20 rows.
        mutableClock.advance(Duration.ofMinutes(15));

        int sweeperThreads = 3;
        int totalThreads = orderCount + sweeperThreads;
        ExecutorService pool = Executors.newFixedThreadPool(totalThreads);
        CountDownLatch ready = new CountDownLatch(totalThreads);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(totalThreads);
        Queue<String> unexpectedErrors = new ConcurrentLinkedQueue<>();

        try {
            for (int i = 0; i < sweeperThreads; i++) {
                pool.submit(() -> {
                    ready.countDown();
                    try {
                        start.await(10, TimeUnit.SECONDS);
                        inventoryFacade.expireStaleReservations();
                    } catch (Throwable t) {
                        unexpectedErrors.add("Sweeper error: " + t.getClass().getSimpleName() + ": " + t.getMessage());
                    } finally {
                        done.countDown();
                    }
                });
            }

            for (int i = 0; i < orderCount; i++) {
                PlacedOrder order = orders.get(i);
                String eventId = "evt_race_expired_" + i;
                pool.submit(() -> {
                    ready.countDown();
                    try {
                        start.await(10, TimeUnit.SECONDS);
                        ResponseEntity<String> response = postWebhook(eventId, order.orderId(), "SUCCEEDED");
                        if (!response.getStatusCode().equals(HttpStatus.OK)) {
                            unexpectedErrors.add(
                                    "Webhook HTTP " + response.getStatusCode() + ": " + response.getBody());
                        }
                    } catch (Throwable t) {
                        unexpectedErrors.add("Webhook error: " + t.getClass().getSimpleName() + ": " + t.getMessage());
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
        }

        assertThat(unexpectedErrors).isEmpty();

        for (PlacedOrder order : orders) {
            assertThat(inventoryFacade.getReservation(order.reservationId()).status())
                    .isEqualTo(ReservationStatus.EXPIRED);
            assertThat(getOrderStatus(order.orderId())).isEqualTo("CANCELLED");
        }

        StockView stock = inventoryFacade.getStock(SKU);
        assertThat(stock.totalQuantity()).isEqualTo(orderCount);
        assertThat(stock.availableQuantity()).isEqualTo(orderCount);
        assertThat(stock.reservedQuantity()).isZero();
        assertThat(stock.soldQuantity()).isZero();

        assertThat(stubPaymentGateway.getRecordedRefunds()).hasSize(orderCount);
    }

    @Test
    void concurrentExpirySweepAndMixedValidAndExpiredWebhooksRaceWithZeroDeadlocks() throws Exception {
        int expiredCount = 10;
        int validCount = 10;
        int totalJars = expiredCount + validCount;
        createAndOpenSale(SKU, UNIT_PRICE_CENTS, totalJars);

        // Batch 1 at 12:00:00 -> expires at 12:15:00.
        List<PlacedOrder> expiredOrders = new ArrayList<>();
        for (int i = 0; i < expiredCount; i++) {
            expiredOrders.add(placeOrder(SKU, 1));
        }

        // Batch 2 at 12:05:00 -> expires at 12:20:00 (still valid at 12:15:00).
        mutableClock.advance(Duration.ofMinutes(5));
        List<PlacedOrder> validOrders = new ArrayList<>();
        for (int i = 0; i < validCount; i++) {
            validOrders.add(placeOrder(SKU, 1));
        }

        // Jump to 12:15:00: Batch 1 is expired, Batch 2 is still valid.
        mutableClock.advance(Duration.ofMinutes(10));

        List<PlacedOrder> allOrders = new ArrayList<>();
        allOrders.addAll(expiredOrders);
        allOrders.addAll(validOrders);

        int sweeperThreads = 2;
        int totalThreads = allOrders.size() + sweeperThreads;
        ExecutorService pool = Executors.newFixedThreadPool(totalThreads);
        CountDownLatch ready = new CountDownLatch(totalThreads);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(totalThreads);
        Queue<String> unexpectedErrors = new ConcurrentLinkedQueue<>();

        try {
            for (int i = 0; i < sweeperThreads; i++) {
                pool.submit(() -> {
                    ready.countDown();
                    try {
                        start.await(10, TimeUnit.SECONDS);
                        inventoryFacade.expireStaleReservations();
                    } catch (Throwable t) {
                        unexpectedErrors.add("Sweeper error: " + t.getClass().getSimpleName() + ": " + t.getMessage());
                    } finally {
                        done.countDown();
                    }
                });
            }

            for (int i = 0; i < allOrders.size(); i++) {
                PlacedOrder order = allOrders.get(i);
                String eventId = "evt_mixed_" + i;
                pool.submit(() -> {
                    ready.countDown();
                    try {
                        start.await(10, TimeUnit.SECONDS);
                        ResponseEntity<String> response = postWebhook(eventId, order.orderId(), "SUCCEEDED");
                        if (!response.getStatusCode().equals(HttpStatus.OK)) {
                            unexpectedErrors.add(
                                    "Webhook HTTP " + response.getStatusCode() + ": " + response.getBody());
                        }
                    } catch (Throwable t) {
                        unexpectedErrors.add("Webhook error: " + t.getClass().getSimpleName() + ": " + t.getMessage());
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
        }

        assertThat(unexpectedErrors).isEmpty();

        for (PlacedOrder order : expiredOrders) {
            assertThat(inventoryFacade.getReservation(order.reservationId()).status())
                    .isEqualTo(ReservationStatus.EXPIRED);
            assertThat(getOrderStatus(order.orderId())).isEqualTo("CANCELLED");
        }
        for (PlacedOrder order : validOrders) {
            assertThat(inventoryFacade.getReservation(order.reservationId()).status())
                    .isEqualTo(ReservationStatus.COMMITTED);
            assertThat(getOrderStatus(order.orderId())).isEqualTo("CONFIRMED");
        }

        StockView stock = inventoryFacade.getStock(SKU);
        assertThat(stock.totalQuantity()).isEqualTo(totalJars);
        assertThat(stock.availableQuantity()).isEqualTo(expiredCount);
        assertThat(stock.reservedQuantity()).isZero();
        assertThat(stock.soldQuantity()).isEqualTo(validCount);

        assertThat(stubPaymentGateway.getRecordedRefunds()).hasSize(expiredCount);
    }

    @Test
    void refundGatewayFailureAfterCommitDoesNotRollBackCancelledOrderOrDedup() throws Exception {
        createAndOpenSale(SKU, UNIT_PRICE_CENTS, 10);
        PlacedOrder order = placeOrder(SKU, 2);

        mutableClock.advance(Duration.ofMinutes(15));
        assertThat(inventoryFacade.expireStaleReservations()).isEqualTo(1);

        stubPaymentGateway.failNextRefund("Simulated PSP refund timeout");

        ResponseEntity<String> response = postWebhook("evt_refund_fail_1", order.orderId(), "SUCCEEDED");
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);

        // Refund was attempted outside the DB tx; failure must not roll back DB state.
        assertThat(stubPaymentGateway.getRefundAttemptCount()).isEqualTo(1);
        assertThat(stubPaymentGateway.getRecordedRefunds()).isEmpty();
        assertThat(inventoryFacade.getReservation(order.reservationId()).status())
                .isEqualTo(ReservationStatus.EXPIRED);
        assertThat(getOrderStatus(order.orderId())).isEqualTo("CANCELLED");
        assertThat(inventoryFacade.getStock(SKU).availableQuantity()).isEqualTo(10);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM payment_webhook_events", Integer.class))
                .isEqualTo(1);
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

    private ResponseEntity<String> postWebhook(String pspEventId, UUID orderId, String outcome) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set(PaymentWebhookController.WEBHOOK_SECRET_HEADER, webhookSecret);
        HttpEntity<Map<String, Object>> entity = new HttpEntity<>(
                Map.of("pspEventId", pspEventId, "orderId", orderId.toString(), "outcome", outcome),
                headers);
        return restTemplate.postForEntity("/api/v1/webhooks/payments", entity, String.class);
    }

    private String getOrderStatus(UUID orderId) throws Exception {
        ResponseEntity<String> response = restTemplate.getForEntity("/api/v1/orders/" + orderId, String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return objectMapper.readTree(response.getBody()).get("status").asText();
    }

    private record PlacedOrder(UUID orderId, UUID reservationId) {}
}
