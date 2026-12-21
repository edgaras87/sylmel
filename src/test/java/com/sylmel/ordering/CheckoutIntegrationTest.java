package com.sylmel.ordering;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sylmel.TestcontainersConfiguration;
import com.sylmel.inventory.InventoryFacade;
import com.sylmel.inventory.ReservationStatus;
import com.sylmel.inventory.StockView;
import com.sylmel.payments.internal.gateway.StubPaymentGateway;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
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
class CheckoutIntegrationTest {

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

    @BeforeEach
    void resetState() {
        stubPaymentGateway.reset();
        jdbcTemplate.execute("DELETE FROM orders");
        jdbcTemplate.execute("DELETE FROM reservations");
        jdbcTemplate.execute("DELETE FROM batch_sales");
        jdbcTemplate.execute("DELETE FROM stocks");
    }

    @Test
    void happyPathCheckoutReservesStockCreatesOrderAndAttachesPaymentSession() throws Exception {
        createAndOpenSale(SKU, 1850, 250);

        MvcResult result = mockMvc.perform(post("/api/v1/orders")
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "sku": "BF-2026-500G",
                                  "quantity": 2
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(header().exists("Location"))
                .andExpect(jsonPath("$.sku").value(SKU))
                .andExpect(jsonPath("$.quantity").value(2))
                .andExpect(jsonPath("$.unitPriceCents").value(1850))
                .andExpect(jsonPath("$.totalCents").value(3700))
                .andExpect(jsonPath("$.currency").value("EUR"))
                .andExpect(jsonPath("$.status").value("AWAITING_PAYMENT"))
                .andExpect(jsonPath("$.reservationId").isNotEmpty())
                .andExpect(jsonPath("$.paymentSessionId").isNotEmpty())
                .andExpect(jsonPath("$.paymentRedirectUrl").isNotEmpty())
                .andReturn();

        JsonNode body = objectMapper.readTree(result.getResponse().getContentAsString());
        String orderId = body.get("id").asText();
        String paymentSessionId = body.get("paymentSessionId").asText();
        Instant createdAt = Instant.parse(body.get("createdAt").asText());
        Instant expiresAt = Instant.parse(body.get("reservationExpiresAt").asText());
        assertThat(Duration.between(createdAt, expiresAt)).isEqualTo(Duration.ofMinutes(15));

        mockMvc.perform(get("/api/v1/orders/{id}", orderId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(orderId))
                .andExpect(jsonPath("$.status").value("AWAITING_PAYMENT"))
                .andExpect(jsonPath("$.paymentSessionId").value(paymentSessionId))
                .andExpect(jsonPath("$.totalCents").value(3700));

        StockView stock = inventoryFacade.getStock(SKU);
        assertThat(stock.availableQuantity()).isEqualTo(248);
        assertThat(stock.reservedQuantity()).isEqualTo(2);
        assertThat(stock.soldQuantity()).isZero();
    }

    @Test
    void scheduledOrClosedSaleIsRejectedWithSaleNotOpen() throws Exception {
        String batchSaleId = createSale(SKU, 1850, 50);

        // SCHEDULED
        mockMvc.perform(post("/api/v1/orders")
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "sku": "BF-2026-500G", "quantity": 1 }
                                """))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("SALE_NOT_OPEN"));

        // OPEN -> CLOSED
        mockMvc.perform(post("/api/v1/batch-sales/{id}/open", batchSaleId)).andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/batch-sales/{id}/close", batchSaleId)).andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/orders")
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "sku": "BF-2026-500G", "quantity": 1 }
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SALE_NOT_OPEN"));

        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM reservations", Integer.class)).isZero();
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM orders", Integer.class)).isZero();
    }

    @Test
    void quantityCapAndValidationErrorsAreRejected() throws Exception {
        createAndOpenSale(SKU, 1850, 50);

        mockMvc.perform(post("/api/v1/orders")
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "sku": "BF-2026-500G", "quantity": 7 }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("QUANTITY_CAP_EXCEEDED"));

        mockMvc.perform(post("/api/v1/orders")
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "sku": "BF-2026-500G", "quantity": 0 }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        StockView stock = inventoryFacade.getStock(SKU);
        assertThat(stock.availableQuantity()).isEqualTo(50);
        assertThat(stock.reservedQuantity()).isZero();
    }

    @Test
    void insufficientStockReturnsConflictAndLeavesStockUnchanged() throws Exception {
        createAndOpenSale(SKU, 1850, 3);

        mockMvc.perform(post("/api/v1/orders")
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "sku": "BF-2026-500G", "quantity": 4 }
                                """))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("INSUFFICIENT_STOCK"));

        StockView stock = inventoryFacade.getStock(SKU);
        assertThat(stock.availableQuantity()).isEqualTo(3);
        assertThat(stock.reservedQuantity()).isZero();
    }

    @Test
    void pspFailureOutsideTx1CompensatesByReleasingReservationAndCancellingOrder() throws Exception {
        createAndOpenSale(SKU, 1850, 10);
        stubPaymentGateway.failNextInitiation("Simulated PSP timeout");

        mockMvc.perform(post("/api/v1/orders")
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "sku": "BF-2026-500G", "quantity": 2 }
                                """))
                .andExpect(status().isBadGateway())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("PAYMENT_GATEWAY_ERROR"));

        // Verify Tx 1 had committed and compensation ran afterwards:
        String orderStatus = jdbcTemplate.queryForObject("SELECT status FROM orders", String.class);
        assertThat(orderStatus).isEqualTo(OrderStatus.CANCELLED.name());

        String reservationStatus = jdbcTemplate.queryForObject("SELECT status FROM reservations", String.class);
        assertThat(reservationStatus).isEqualTo(ReservationStatus.RELEASED.name());

        StockView stock = inventoryFacade.getStock(SKU);
        assertThat(stock.availableQuantity()).isEqualTo(10);
        assertThat(stock.reservedQuantity()).isZero();
    }

    @Test
    void unknownSkuAndUnknownOrderReturnNotFound() throws Exception {
        mockMvc.perform(post("/api/v1/orders")
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "sku": "MISSING-SKU", "quantity": 1 }
                                """))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("BATCH_SALE_NOT_FOUND"));

        mockMvc.perform(get("/api/v1/orders/{id}", UUID.randomUUID()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ORDER_NOT_FOUND"));
    }

    private String createSale(String sku, int unitPriceCents, int initialQuantity) throws Exception {
        MvcResult createResult = mockMvc.perform(post("/api/v1/batch-sales")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "sku": "%s",
                                  "name": "2026 Black Forest Fir Honeydew (500g)",
                                  "unitPriceCents": %d,
                                  "initialQuantity": %d
                                }
                                """.formatted(sku, unitPriceCents, initialQuantity)))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readTree(createResult.getResponse().getContentAsString()).get("id").asText();
    }

    private void createAndOpenSale(String sku, int unitPriceCents, int initialQuantity) throws Exception {
        String id = createSale(sku, unitPriceCents, initialQuantity);
        mockMvc.perform(post("/api/v1/batch-sales/{id}/open", id)).andExpect(status().isOk());
    }
}
