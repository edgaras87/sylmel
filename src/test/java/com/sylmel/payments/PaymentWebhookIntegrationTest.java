package com.sylmel.payments;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sylmel.TestcontainersConfiguration;
import com.sylmel.inventory.InventoryFacade;
import com.sylmel.inventory.ReservationStatus;
import com.sylmel.inventory.StockView;
import com.sylmel.payments.internal.web.PaymentWebhookController;
import com.sylmel.payments.internal.gateway.StubPaymentGateway;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class PaymentWebhookIntegrationTest {

    private static final String SKU = "BF-2026-500G";

    @Autowired
    private MockMvc mockMvc;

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
    void rejectsMissingOrInvalidWebhookSecretWith401() throws Exception {
        createAndOpenSale(SKU, 1850, 10);
        PlacedOrder order = placeOrder(SKU, 2);

        String payload = """
                {
                  "pspEventId": "evt_unauth_1",
                  "orderId": "%s",
                  "outcome": "SUCCEEDED"
                }
                """.formatted(order.orderId());

        mockMvc.perform(post("/api/v1/webhooks/payments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_WEBHOOK_SECRET"));

        mockMvc.perform(post("/api/v1/webhooks/payments")
                        .header(PaymentWebhookController.WEBHOOK_SECRET_HEADER, "wrong-secret")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_WEBHOOK_SECRET"));

        mockMvc.perform(get("/api/v1/orders/" + order.orderId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("AWAITING_PAYMENT"));

        StockView stock = inventoryFacade.getStock(SKU);
        assertThat(stock.availableQuantity()).isEqualTo(8);
        assertThat(stock.reservedQuantity()).isEqualTo(2);
        assertThat(stock.soldQuantity()).isZero();
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM payment_webhook_events", Integer.class))
                .isZero();
    }

    @Test
    void paymentSucceededCommitsReservationAndConfirmsOrder() throws Exception {
        createAndOpenSale(SKU, 1850, 10);
        PlacedOrder order = placeOrder(SKU, 2);

        mockMvc.perform(post("/api/v1/webhooks/payments")
                        .header(PaymentWebhookController.WEBHOOK_SECRET_HEADER, webhookSecret)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "pspEventId": "evt_ok_1",
                                  "orderId": "%s",
                                  "outcome": "SUCCEEDED"
                                }
                                """.formatted(order.orderId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pspEventId").value("evt_ok_1"))
                .andExpect(jsonPath("$.status").value("PROCESSED"));

        mockMvc.perform(get("/api/v1/orders/" + order.orderId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED"));

        assertThat(inventoryFacade.getReservation(order.reservationId()).status())
                .isEqualTo(ReservationStatus.COMMITTED);

        StockView stock = inventoryFacade.getStock(SKU);
        assertThat(stock.totalQuantity()).isEqualTo(10);
        assertThat(stock.availableQuantity()).isEqualTo(8);
        assertThat(stock.reservedQuantity()).isZero();
        assertThat(stock.soldQuantity()).isEqualTo(2);
    }

    @Test
    void paymentFailedReleasesReservationAndCancelsOrder() throws Exception {
        createAndOpenSale(SKU, 1850, 10);
        PlacedOrder order = placeOrder(SKU, 2);

        mockMvc.perform(post("/api/v1/webhooks/payments")
                        .header(PaymentWebhookController.WEBHOOK_SECRET_HEADER, webhookSecret)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "pspEventId": "evt_fail_1",
                                  "orderId": "%s",
                                  "outcome": "FAILED"
                                }
                                """.formatted(order.orderId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pspEventId").value("evt_fail_1"))
                .andExpect(jsonPath("$.status").value("PROCESSED"));

        mockMvc.perform(get("/api/v1/orders/" + order.orderId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        assertThat(inventoryFacade.getReservation(order.reservationId()).status())
                .isEqualTo(ReservationStatus.RELEASED);

        StockView stock = inventoryFacade.getStock(SKU);
        assertThat(stock.totalQuantity()).isEqualTo(10);
        assertThat(stock.availableQuantity()).isEqualTo(10);
        assertThat(stock.reservedQuantity()).isZero();
        assertThat(stock.soldQuantity()).isZero();
    }

    @Test
    void unknownOrderIdReturns404NotFound() throws Exception {
        mockMvc.perform(post("/api/v1/webhooks/payments")
                        .header(PaymentWebhookController.WEBHOOK_SECRET_HEADER, webhookSecret)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "pspEventId": "evt_unknown_1",
                                  "orderId": "%s",
                                  "outcome": "SUCCEEDED"
                                }
                                """.formatted(UUID.randomUUID())))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ORDER_NOT_FOUND"));

        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM payment_webhook_events", Integer.class))
                .isZero();
    }

    private void createAndOpenSale(String sku, int unitPriceCents, int initialQuantity) throws Exception {
        MvcResult createResult = mockMvc.perform(post("/api/v1/batch-sales")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "sku": "%s",
                                  "name": "Black Forest Harvest 2026 — 500g",
                                  "unitPriceCents": %d,
                                  "initialQuantity": %d
                                }
                                """.formatted(sku, unitPriceCents, initialQuantity)))
                .andExpect(status().isCreated())
                .andReturn();

        String saleId = objectMapper.readTree(createResult.getResponse().getContentAsString()).get("id").asText();
        mockMvc.perform(post("/api/v1/batch-sales/{id}/open", saleId))
                .andExpect(status().isOk());
    }

    private PlacedOrder placeOrder(String sku, int quantity) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/orders")
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "sku": "%s",
                                  "quantity": %d
                                }
                                """.formatted(sku, quantity)))
                .andExpect(status().isCreated())
                .andReturn();

        JsonNode body = objectMapper.readTree(result.getResponse().getContentAsString());
        return new PlacedOrder(
                UUID.fromString(body.get("id").asText()),
                UUID.fromString(body.get("reservationId").asText()));
    }

    private record PlacedOrder(UUID orderId, UUID reservationId) {}
}
