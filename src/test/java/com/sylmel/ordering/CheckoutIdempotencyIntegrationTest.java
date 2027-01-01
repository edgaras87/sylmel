package com.sylmel.ordering;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sylmel.TestcontainersConfiguration;
import com.sylmel.inventory.InventoryFacade;
import com.sylmel.inventory.StockView;
import com.sylmel.payments.internal.gateway.StubPaymentGateway;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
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
class CheckoutIdempotencyIntegrationTest {

    private static final String SKU = "BF-2026-500G";
    private static final String IDEMPOTENCY_HEADER = "Idempotency-Key";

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

    @BeforeEach
    void resetState() {
        stubPaymentGateway.reset();
        jdbcTemplate.execute("DELETE FROM orders");
        jdbcTemplate.execute("DELETE FROM reservations");
        jdbcTemplate.execute("DELETE FROM batch_sales");
        jdbcTemplate.execute("DELETE FROM stocks");
    }

    @Test
    void missingOrBlankIdempotencyKeyIsRejectedWithBadRequest() throws Exception {
        createAndOpenSale(SKU, 1850, 10);

        ResponseEntity<String> missingHeader = postOrder(null, SKU, 1);
        assertThat(missingHeader.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(objectMapper.readTree(missingHeader.getBody()).path("code").asText())
                .isEqualTo("INVALID_IDEMPOTENCY_KEY");

        ResponseEntity<String> blankHeader = postOrder("   ", SKU, 1);
        assertThat(blankHeader.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(objectMapper.readTree(blankHeader.getBody()).path("code").asText())
                .isEqualTo("INVALID_IDEMPOTENCY_KEY");

        StockView stock = inventoryFacade.getStock(SKU);
        assertThat(stock.availableQuantity()).isEqualTo(10);
        assertThat(stock.reservedQuantity()).isZero();
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM orders", Integer.class)).isZero();
    }

    @Test
    void sequentialRetryWithSameKeyAndSamePayloadReplaysExistingOrderWithoutDoubleReserving() throws Exception {
        createAndOpenSale(SKU, 1850, 10);

        ResponseEntity<String> first = postOrder("key-1", SKU, 2);
        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        JsonNode firstBody = objectMapper.readTree(first.getBody());

        ResponseEntity<String> replay = postOrder("key-1", SKU, 2);
        assertThat(replay.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode replayBody = objectMapper.readTree(replay.getBody());

        assertThat(replayBody.get("id").asText()).isEqualTo(firstBody.get("id").asText());
        assertThat(replayBody.get("reservationId").asText()).isEqualTo(firstBody.get("reservationId").asText());
        assertThat(replayBody.get("reservationExpiresAt").asText())
                .isEqualTo(firstBody.get("reservationExpiresAt").asText());
        assertThat(replayBody.get("paymentSessionId").asText()).isEqualTo(firstBody.get("paymentSessionId").asText());
        assertThat(replayBody.get("paymentRedirectUrl").asText())
                .isEqualTo(firstBody.get("paymentRedirectUrl").asText());
        assertThat(replayBody.get("createdAt").asText()).isEqualTo(firstBody.get("createdAt").asText());

        StockView stock = inventoryFacade.getStock(SKU);
        assertThat(stock.availableQuantity()).isEqualTo(8);
        assertThat(stock.reservedQuantity()).isEqualTo(2);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM orders", Integer.class)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM reservations", Integer.class)).isEqualTo(1);
        assertThat(stubPaymentGateway.getInitiationCount()).isEqualTo(1);
    }

    @Test
    void sameKeyWithDifferentPayloadReturnsConflictWithoutMutatingState() throws Exception {
        createAndOpenSale(SKU, 1850, 10);

        ResponseEntity<String> first = postOrder("key-2", SKU, 2);
        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.CREATED);

        ResponseEntity<String> diffQty = postOrder("key-2", SKU, 3);
        assertThat(diffQty.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(objectMapper.readTree(diffQty.getBody()).path("code").asText())
                .isEqualTo("IDEMPOTENCY_CONFLICT");

        ResponseEntity<String> diffSku = postOrder("key-2", "OTHER-SKU", 2);
        assertThat(diffSku.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(objectMapper.readTree(diffSku.getBody()).path("code").asText())
                .isEqualTo("IDEMPOTENCY_CONFLICT");

        StockView stock = inventoryFacade.getStock(SKU);
        assertThat(stock.availableQuantity()).isEqualTo(8);
        assertThat(stock.reservedQuantity()).isEqualTo(2);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM orders", Integer.class)).isEqualTo(1);
        assertThat(stubPaymentGateway.getInitiationCount()).isEqualTo(1);
    }

    @Test
    void replayAfterPspFailureCompensationReturnsExistingCancelledOrderWithoutReReserving() throws Exception {
        createAndOpenSale(SKU, 1850, 10);
        stubPaymentGateway.failNextInitiation("Simulated PSP timeout");

        ResponseEntity<String> failed = postOrder("key-3", SKU, 2);
        assertThat(failed.getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY);

        ResponseEntity<String> replay = postOrder("key-3", SKU, 2);
        assertThat(replay.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode replayBody = objectMapper.readTree(replay.getBody());

        assertThat(replayBody.get("status").asText()).isEqualTo(OrderStatus.CANCELLED.name());
        assertThat(replayBody.path("paymentSessionId").isNull()).isTrue();
        assertThat(replayBody.path("paymentRedirectUrl").isNull()).isTrue();

        StockView stock = inventoryFacade.getStock(SKU);
        assertThat(stock.availableQuantity()).isEqualTo(10);
        assertThat(stock.reservedQuantity()).isZero();
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM orders", Integer.class)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM reservations", Integer.class)).isEqualTo(1);
        assertThat(stubPaymentGateway.getInitiationCount()).isEqualTo(1);
    }

    @Test
    void tenSimultaneousDoubleClicksWithSameKeyCreateExactlyOneOrderAndOneReservation() throws Exception {
        createAndOpenSale(SKU, 1850, 10);

        int threadCount = 10;
        CountDownLatch ready = new CountDownLatch(threadCount);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threadCount);

        AtomicInteger createdCount = new AtomicInteger();
        AtomicInteger replayedCount = new AtomicInteger();
        Set<String> observedOrderIds = ConcurrentHashMap.newKeySet();
        Set<String> observedReservationIds = ConcurrentHashMap.newKeySet();
        Queue<String> unexpectedResponses = new ConcurrentLinkedQueue<>();

        ExecutorService pool = Executors.newFixedThreadPool(threadCount);
        try {
            for (int i = 0; i < threadCount; i++) {
                pool.submit(() -> {
                    ready.countDown();
                    try {
                        start.await();
                        ResponseEntity<String> response = postOrder("key-race", SKU, 2);
                        if (response.getStatusCode() == HttpStatus.CREATED) {
                            JsonNode body = objectMapper.readTree(response.getBody());
                            observedOrderIds.add(body.get("id").asText());
                            observedReservationIds.add(body.get("reservationId").asText());
                            createdCount.incrementAndGet();
                        } else if (response.getStatusCode() == HttpStatus.OK) {
                            JsonNode body = objectMapper.readTree(response.getBody());
                            observedOrderIds.add(body.get("id").asText());
                            observedReservationIds.add(body.get("reservationId").asText());
                            replayedCount.incrementAndGet();
                        } else {
                            unexpectedResponses.add(response.getStatusCode() + ": " + response.getBody());
                        }
                    } catch (Throwable t) {
                        unexpectedResponses.add(t.getClass().getSimpleName() + ": " + t.getMessage());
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

        assertThat(unexpectedResponses).isEmpty();
        assertThat(createdCount.get()).isEqualTo(1);
        assertThat(replayedCount.get()).isEqualTo(threadCount - 1);
        assertThat(observedOrderIds).hasSize(1);
        assertThat(observedReservationIds).hasSize(1);

        StockView stock = inventoryFacade.getStock(SKU);
        assertThat(stock.availableQuantity()).isEqualTo(8);
        assertThat(stock.reservedQuantity()).isEqualTo(2);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM orders", Integer.class)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM reservations", Integer.class)).isEqualTo(1);
        assertThat(stubPaymentGateway.getInitiationCount()).isEqualTo(1);
    }

    @Test
    void simultaneousDoubleClickForLastAvailableUnitReplaysWinningOrderInsteadOfInsufficientStock() throws Exception {
        createAndOpenSale(SKU, 1850, 1);

        int threadCount = 10;
        CountDownLatch ready = new CountDownLatch(threadCount);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threadCount);

        AtomicInteger createdCount = new AtomicInteger();
        AtomicInteger replayedCount = new AtomicInteger();
        Set<String> observedOrderIds = ConcurrentHashMap.newKeySet();
        Set<String> observedReservationIds = ConcurrentHashMap.newKeySet();
        Queue<String> unexpectedResponses = new ConcurrentLinkedQueue<>();

        ExecutorService pool = Executors.newFixedThreadPool(threadCount);
        try {
            for (int i = 0; i < threadCount; i++) {
                pool.submit(() -> {
                    ready.countDown();
                    try {
                        start.await();
                        ResponseEntity<String> response = postOrder("key-last-unit", SKU, 1);
                        if (response.getStatusCode() == HttpStatus.CREATED) {
                            JsonNode body = objectMapper.readTree(response.getBody());
                            observedOrderIds.add(body.get("id").asText());
                            observedReservationIds.add(body.get("reservationId").asText());
                            createdCount.incrementAndGet();
                        } else if (response.getStatusCode() == HttpStatus.OK) {
                            JsonNode body = objectMapper.readTree(response.getBody());
                            observedOrderIds.add(body.get("id").asText());
                            observedReservationIds.add(body.get("reservationId").asText());
                            replayedCount.incrementAndGet();
                        } else {
                            unexpectedResponses.add(response.getStatusCode() + ": " + response.getBody());
                        }
                    } catch (Throwable t) {
                        unexpectedResponses.add(t.getClass().getSimpleName() + ": " + t.getMessage());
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

        assertThat(unexpectedResponses).isEmpty();
        assertThat(createdCount.get()).isEqualTo(1);
        assertThat(replayedCount.get()).isEqualTo(threadCount - 1);
        assertThat(observedOrderIds).hasSize(1);
        assertThat(observedReservationIds).hasSize(1);

        StockView stock = inventoryFacade.getStock(SKU);
        assertThat(stock.availableQuantity()).isZero();
        assertThat(stock.reservedQuantity()).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM orders", Integer.class)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM reservations", Integer.class)).isEqualTo(1);
        assertThat(stubPaymentGateway.getInitiationCount()).isEqualTo(1);
    }

    private ResponseEntity<String> postOrder(String idempotencyKey, String sku, int quantity) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (idempotencyKey != null) {
            headers.set(IDEMPOTENCY_HEADER, idempotencyKey);
        }
        HttpEntity<Map<String, Object>> request =
                new HttpEntity<>(Map.of("sku", sku, "quantity", quantity), headers);
        return restTemplate.postForEntity("/api/v1/orders", request, String.class);
    }

    private void createAndOpenSale(String sku, int unitPriceCents, int initialQuantity) throws Exception {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        HttpEntity<Map<String, Object>> createReq = new HttpEntity<>(
                Map.of(
                        "sku", sku,
                        "name", "Black Forest Honey 2026 (500g)",
                        "unitPriceCents", unitPriceCents,
                        "initialQuantity", initialQuantity),
                headers);

        ResponseEntity<String> created =
                restTemplate.postForEntity("/api/v1/batch-sales", createReq, String.class);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        String id = objectMapper.readTree(created.getBody()).get("id").asText();

        ResponseEntity<String> opened =
                restTemplate.postForEntity("/api/v1/batch-sales/" + id + "/open", null, String.class);
        assertThat(opened.getStatusCode()).isEqualTo(HttpStatus.OK);
    }
}
