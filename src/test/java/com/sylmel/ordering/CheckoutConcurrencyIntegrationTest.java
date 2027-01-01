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
class CheckoutConcurrencyIntegrationTest {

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

    @BeforeEach
    void resetState() {
        stubPaymentGateway.reset();
        jdbcTemplate.execute("DELETE FROM orders");
        jdbcTemplate.execute("DELETE FROM reservations");
        jdbcTemplate.execute("DELETE FROM batch_sales");
        jdbcTemplate.execute("DELETE FROM stocks");
    }

    @Test
    void fiftyConcurrentCheckoutRequestsForFiveJarsCreateExactlyFiveOrders() throws Exception {
        createAndOpenSale(SKU, 1850, 5);

        int threadCount = 50;
        CountDownLatch ready = new CountDownLatch(threadCount);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threadCount);

        AtomicInteger createdCount = new AtomicInteger();
        AtomicInteger insufficientStockCount = new AtomicInteger();
        Queue<String> unexpectedResponses = new ConcurrentLinkedQueue<>();

        ExecutorService pool = Executors.newFixedThreadPool(threadCount);
        try {
            for (int i = 0; i < threadCount; i++) {
                pool.submit(() -> {
                    ready.countDown();
                    try {
                        start.await();
                        HttpHeaders headers = new HttpHeaders();
                        headers.setContentType(MediaType.APPLICATION_JSON);
                        headers.set("Idempotency-Key", UUID.randomUUID().toString());
                        HttpEntity<Map<String, Object>> request =
                                new HttpEntity<>(Map.of("sku", SKU, "quantity", 1), headers);

                        ResponseEntity<String> response =
                                restTemplate.postForEntity("/api/v1/orders", request, String.class);

                        if (response.getStatusCode() == HttpStatus.CREATED) {
                            JsonNode body = objectMapper.readTree(response.getBody());
                            JsonNode paymentSessionId = body.path("paymentSessionId");
                            if ("AWAITING_PAYMENT".equals(body.path("status").asText())
                                    && paymentSessionId.isTextual()
                                    && !paymentSessionId.asText().isBlank()) {
                                createdCount.incrementAndGet();
                            } else {
                                unexpectedResponses.add("201 with invalid body: " + response.getBody());
                            }
                        } else if (response.getStatusCode() == HttpStatus.CONFLICT) {
                            JsonNode body = objectMapper.readTree(response.getBody());
                            if ("INSUFFICIENT_STOCK".equals(body.path("code").asText())) {
                                insufficientStockCount.incrementAndGet();
                            } else {
                                unexpectedResponses.add("409 with unexpected code: " + response.getBody());
                            }
                        } else {
                            unexpectedResponses.add(
                                    response.getStatusCode() + ": " + response.getBody());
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
        assertThat(createdCount.get()).isEqualTo(5);
        assertThat(insufficientStockCount.get()).isEqualTo(45);

        StockView stock = inventoryFacade.getStock(SKU);
        assertThat(stock.totalQuantity()).isEqualTo(5);
        assertThat(stock.availableQuantity()).isZero();
        assertThat(stock.reservedQuantity()).isEqualTo(5);
        assertThat(stock.soldQuantity()).isZero();

        Integer orderCount = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM orders", Integer.class);
        Integer activeReservedSum = jdbcTemplate.queryForObject(
                "SELECT COALESCE(SUM(quantity), 0) FROM reservations WHERE sku = ? AND status = 'ACTIVE'",
                Integer.class,
                SKU);
        assertThat(orderCount).isEqualTo(5);
        assertThat(activeReservedSum).isEqualTo(5);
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
