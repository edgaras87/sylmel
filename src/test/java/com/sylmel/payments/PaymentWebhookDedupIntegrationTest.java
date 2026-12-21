package com.sylmel.payments;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sylmel.TestcontainersConfiguration;
import com.sylmel.inventory.InventoryFacade;
import com.sylmel.inventory.ReservationStatus;
import com.sylmel.inventory.StockView;
import com.sylmel.payments.internal.web.PaymentWebhookController;
import com.sylmel.payments.internal.gateway.StubPaymentGateway;
import java.util.Map;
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

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
class PaymentWebhookDedupIntegrationTest {

    private static final String SKU = "BF-2026-500G";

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

    @Value("${sylmel.payments.webhook-secret}")
    private String webhookSecret;

    @BeforeEach
    void resetState() {
        stubPaymentGateway.reset();
        jdbcTemplate.execute("DELETE FROM payment_webhook_events");
        jdbcTemplate.execute("DELETE FROM orders");
        jdbcTemplate.execute("DELETE FROM reservations");
        jdbcTemplate.execute("DELETE FROM batch_sales");
        jdbcTemplate.execute("DELETE FROM stocks");
    }

    @Test
    void sequentialDuplicatePaymentSucceededReturns200DuplicateWithoutDoubleCommitting() throws Exception {
        createAndOpenSale(SKU, 1850, 10);
        PlacedOrder order = placeOrder(SKU, 2);

        ResponseEntity<String> first = postWebhook("evt_dup_ok_1", order.orderId(), "SUCCEEDED");
        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(objectMapper.readTree(first.getBody()).get("status").asText()).isEqualTo("PROCESSED");

        ResponseEntity<String> duplicate = postWebhook("evt_dup_ok_1", order.orderId(), "SUCCEEDED");
        assertThat(duplicate.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(objectMapper.readTree(duplicate.getBody()).get("status").asText()).isEqualTo("DUPLICATE");

        assertThat(getOrderStatus(order.orderId())).isEqualTo("CONFIRMED");
        assertThat(inventoryFacade.getReservation(order.reservationId()).status())
                .isEqualTo(ReservationStatus.COMMITTED);

        StockView stock = inventoryFacade.getStock(SKU);
        assertThat(stock.availableQuantity()).isEqualTo(8);
        assertThat(stock.reservedQuantity()).isZero();
        assertThat(stock.soldQuantity()).isEqualTo(2);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM payment_webhook_events", Integer.class))
                .isEqualTo(1);
    }

    @Test
    void sequentialDuplicatePaymentFailedReturns200DuplicateWithoutDoubleReleasing() throws Exception {
        createAndOpenSale(SKU, 1850, 10);
        PlacedOrder order = placeOrder(SKU, 2);

        ResponseEntity<String> first = postWebhook("evt_dup_fail_1", order.orderId(), "FAILED");
        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(objectMapper.readTree(first.getBody()).get("status").asText()).isEqualTo("PROCESSED");

        ResponseEntity<String> duplicate = postWebhook("evt_dup_fail_1", order.orderId(), "FAILED");
        assertThat(duplicate.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(objectMapper.readTree(duplicate.getBody()).get("status").asText()).isEqualTo("DUPLICATE");

        assertThat(getOrderStatus(order.orderId())).isEqualTo("CANCELLED");
        assertThat(inventoryFacade.getReservation(order.reservationId()).status())
                .isEqualTo(ReservationStatus.RELEASED);

        StockView stock = inventoryFacade.getStock(SKU);
        assertThat(stock.availableQuantity()).isEqualTo(10);
        assertThat(stock.reservedQuantity()).isZero();
        assertThat(stock.soldQuantity()).isZero();
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM payment_webhook_events", Integer.class))
                .isEqualTo(1);
    }

    @Test
    void concurrentSameEventIdPaymentSucceededBurstProcessesExactlyOnce() throws Exception {
        createAndOpenSale(SKU, 1850, 10);
        PlacedOrder order = placeOrder(SKU, 2);

        int threads = 10;
        BurstResult result = fireConcurrentWebhooks(threads, "evt_race_ok_1", order.orderId(), "SUCCEEDED");

        assertThat(result.unexpectedErrors()).isEmpty();
        assertThat(result.okCount()).isEqualTo(threads);
        assertThat(result.processedCount()).isEqualTo(1);
        assertThat(result.duplicateCount()).isEqualTo(threads - 1);

        assertThat(getOrderStatus(order.orderId())).isEqualTo("CONFIRMED");
        assertThat(inventoryFacade.getReservation(order.reservationId()).status())
                .isEqualTo(ReservationStatus.COMMITTED);

        StockView stock = inventoryFacade.getStock(SKU);
        assertThat(stock.availableQuantity()).isEqualTo(8);
        assertThat(stock.reservedQuantity()).isZero();
        assertThat(stock.soldQuantity()).isEqualTo(2);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM payment_webhook_events", Integer.class))
                .isEqualTo(1);
    }

    @Test
    void concurrentSameEventIdPaymentFailedBurstProcessesExactlyOnce() throws Exception {
        createAndOpenSale(SKU, 1850, 10);
        PlacedOrder order = placeOrder(SKU, 2);

        int threads = 10;
        BurstResult result = fireConcurrentWebhooks(threads, "evt_race_fail_1", order.orderId(), "FAILED");

        assertThat(result.unexpectedErrors()).isEmpty();
        assertThat(result.okCount()).isEqualTo(threads);
        assertThat(result.processedCount()).isEqualTo(1);
        assertThat(result.duplicateCount()).isEqualTo(threads - 1);

        assertThat(getOrderStatus(order.orderId())).isEqualTo("CANCELLED");
        assertThat(inventoryFacade.getReservation(order.reservationId()).status())
                .isEqualTo(ReservationStatus.RELEASED);

        StockView stock = inventoryFacade.getStock(SKU);
        assertThat(stock.availableQuantity()).isEqualTo(10);
        assertThat(stock.reservedQuantity()).isZero();
        assertThat(stock.soldQuantity()).isZero();
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM payment_webhook_events", Integer.class))
                .isEqualTo(1);
    }

    @Test
    void newEventIdOnAlreadyTerminalOrderIsIgnoredIdempotentlyWith200Ok() throws Exception {
        createAndOpenSale(SKU, 1850, 10);
        PlacedOrder order = placeOrder(SKU, 2);

        ResponseEntity<String> first = postWebhook("evt_term_1", order.orderId(), "SUCCEEDED");
        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<String> conflictingFailed = postWebhook("evt_term_2", order.orderId(), "FAILED");
        assertThat(conflictingFailed.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(objectMapper.readTree(conflictingFailed.getBody()).get("status").asText()).isEqualTo("PROCESSED");

        ResponseEntity<String> extraSucceeded = postWebhook("evt_term_3", order.orderId(), "SUCCEEDED");
        assertThat(extraSucceeded.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(objectMapper.readTree(extraSucceeded.getBody()).get("status").asText()).isEqualTo("PROCESSED");

        assertThat(getOrderStatus(order.orderId())).isEqualTo("CONFIRMED");
        assertThat(inventoryFacade.getReservation(order.reservationId()).status())
                .isEqualTo(ReservationStatus.COMMITTED);

        StockView stock = inventoryFacade.getStock(SKU);
        assertThat(stock.availableQuantity()).isEqualTo(8);
        assertThat(stock.reservedQuantity()).isZero();
        assertThat(stock.soldQuantity()).isEqualTo(2);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM payment_webhook_events", Integer.class))
                .isEqualTo(3);
    }

    @Test
    void concurrentConflictingWebhooksForSameOrderSerializeCleanly() throws Exception {
        createAndOpenSale(SKU, 1850, 10);
        PlacedOrder order = placeOrder(SKU, 2);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(2);
        Queue<ResponseEntity<String>> responses = new ConcurrentLinkedQueue<>();
        Queue<Throwable> errors = new ConcurrentLinkedQueue<>();

        Runnable sendSucceeded = () -> {
            ready.countDown();
            try {
                start.await(10, TimeUnit.SECONDS);
                responses.add(postWebhook("evt_conflict_ok", order.orderId(), "SUCCEEDED"));
            } catch (Throwable t) {
                errors.add(t);
            } finally {
                done.countDown();
            }
        };

        Runnable sendFailed = () -> {
            ready.countDown();
            try {
                start.await(10, TimeUnit.SECONDS);
                responses.add(postWebhook("evt_conflict_fail", order.orderId(), "FAILED"));
            } catch (Throwable t) {
                errors.add(t);
            } finally {
                done.countDown();
            }
        };

        try {
            pool.submit(sendSucceeded);
            pool.submit(sendFailed);
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            assertThat(done.await(20, TimeUnit.SECONDS)).isTrue();
        } finally {
            pool.shutdownNow();
        }

        assertThat(errors).isEmpty();
        assertThat(responses).hasSize(2);
        assertThat(responses).allSatisfy(r -> assertThat(r.getStatusCode()).isEqualTo(HttpStatus.OK));

        String finalOrderStatus = getOrderStatus(order.orderId());
        ReservationStatus finalResStatus = inventoryFacade.getReservation(order.reservationId()).status();
        StockView stock = inventoryFacade.getStock(SKU);

        if ("CONFIRMED".equals(finalOrderStatus)) {
            assertThat(finalResStatus).isEqualTo(ReservationStatus.COMMITTED);
            assertThat(stock.availableQuantity()).isEqualTo(8);
            assertThat(stock.reservedQuantity()).isZero();
            assertThat(stock.soldQuantity()).isEqualTo(2);
        } else {
            assertThat(finalOrderStatus).isEqualTo("CANCELLED");
            assertThat(finalResStatus).isEqualTo(ReservationStatus.RELEASED);
            assertThat(stock.availableQuantity()).isEqualTo(10);
            assertThat(stock.reservedQuantity()).isZero();
            assertThat(stock.soldQuantity()).isZero();
        }
    }

    private BurstResult fireConcurrentWebhooks(int threads, String pspEventId, UUID orderId, String outcome)
            throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);

        AtomicInteger okCount = new AtomicInteger();
        AtomicInteger processedCount = new AtomicInteger();
        AtomicInteger duplicateCount = new AtomicInteger();
        Queue<String> unexpectedErrors = new ConcurrentLinkedQueue<>();

        try {
            for (int i = 0; i < threads; i++) {
                pool.submit(() -> {
                    ready.countDown();
                    try {
                        start.await(10, TimeUnit.SECONDS);
                        ResponseEntity<String> response = postWebhook(pspEventId, orderId, outcome);
                        if (response.getStatusCode().equals(HttpStatus.OK)) {
                            okCount.incrementAndGet();
                            String status = objectMapper.readTree(response.getBody()).path("status").asText();
                            if ("PROCESSED".equals(status)) {
                                processedCount.incrementAndGet();
                            } else if ("DUPLICATE".equals(status)) {
                                duplicateCount.incrementAndGet();
                            } else {
                                unexpectedErrors.add("Unexpected status field: " + status);
                            }
                        } else {
                            unexpectedErrors.add("HTTP " + response.getStatusCode() + ": " + response.getBody());
                        }
                    } catch (Throwable t) {
                        unexpectedErrors.add(t.getClass().getSimpleName() + ": " + t.getMessage());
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

        return new BurstResult(okCount.get(), processedCount.get(), duplicateCount.get(), unexpectedErrors);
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

    private record BurstResult(
            int okCount, int processedCount, int duplicateCount, Queue<String> unexpectedErrors) {}
}
