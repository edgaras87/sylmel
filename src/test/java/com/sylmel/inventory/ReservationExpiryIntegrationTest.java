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
                .contains("expires_at")
                .contains("ACTIVE");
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
}
