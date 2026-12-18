package com.sylmel.catalog;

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
class BatchSaleIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void cleanDatabase() {
        jdbcTemplate.execute("DELETE FROM reservations");
        jdbcTemplate.execute("DELETE FROM batch_sales");
        jdbcTemplate.execute("DELETE FROM stocks");
    }

    @Test
    void operatorCreatesOpensClosesBatchSaleAndShopperReadsAvailability() throws Exception {
        String createPayload =
                """
                {
                  "sku": "BF-2026-500G",
                  "name": "2026 Black Forest Fir Honeydew (500g)",
                  "unitPriceCents": 1850,
                  "initialQuantity": 250
                }
                """;

        MvcResult createResult = mockMvc.perform(post("/api/v1/batch-sales")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createPayload))
                .andExpect(status().isCreated())
                .andExpect(header().exists("Location"))
                .andExpect(jsonPath("$.sku").value("BF-2026-500G"))
                .andExpect(jsonPath("$.unitPriceCents").value(1850))
                .andExpect(jsonPath("$.currency").value("EUR"))
                .andExpect(jsonPath("$.status").value("SCHEDULED"))
                .andExpect(jsonPath("$.totalQuantity").value(250))
                .andExpect(jsonPath("$.availableQuantity").value(250))
                .andExpect(jsonPath("$.createdAt").isNotEmpty())
                .andExpect(jsonPath("$.openedAt").isEmpty())
                .andExpect(jsonPath("$.closedAt").isEmpty())
                .andReturn();

        JsonNode createdJson = objectMapper.readTree(createResult.getResponse().getContentAsString());
        String id = createdJson.get("id").asText();

        // Verify 4-bucket stock row in PostgreSQL
        Integer reserved = jdbcTemplate.queryForObject(
                "SELECT reserved_quantity FROM stocks WHERE sku = 'BF-2026-500G'", Integer.class);
        Integer sold = jdbcTemplate.queryForObject(
                "SELECT sold_quantity FROM stocks WHERE sku = 'BF-2026-500G'", Integer.class);
        assertThat(reserved).isZero();
        assertThat(sold).isZero();

        // Shopper availability while SCHEDULED
        mockMvc.perform(get("/api/v1/batch-sales/BF-2026-500G/availability"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.batchSaleId").value(id))
                .andExpect(jsonPath("$.status").value("SCHEDULED"))
                .andExpect(jsonPath("$.unitPriceCents").value(1850))
                .andExpect(jsonPath("$.currency").value("EUR"))
                .andExpect(jsonPath("$.availableQuantity").value(250));

        // Operator opens sale (SCHEDULED -> OPEN)
        mockMvc.perform(post("/api/v1/batch-sales/{id}/open", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("OPEN"))
                .andExpect(jsonPath("$.openedAt").isNotEmpty())
                .andExpect(jsonPath("$.closedAt").isEmpty());

        // Shopper availability while OPEN
        mockMvc.perform(get("/api/v1/batch-sales/BF-2026-500G/availability"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("OPEN"))
                .andExpect(jsonPath("$.availableQuantity").value(250));

        // Operator closes sale (OPEN -> CLOSED)
        mockMvc.perform(post("/api/v1/batch-sales/{id}/close", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CLOSED"))
                .andExpect(jsonPath("$.openedAt").isNotEmpty())
                .andExpect(jsonPath("$.closedAt").isNotEmpty());

        // Shopper availability while CLOSED
        mockMvc.perform(get("/api/v1/batch-sales/BF-2026-500G/availability"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CLOSED"));
    }

    @Test
    void rejectsInvalidStateTransitionsWith409ProblemDetail() throws Exception {
        String id = createBatchSale("BF-2026-500G", 1850, 100);

        // SCHEDULED -> CLOSED rejected
        mockMvc.perform(post("/api/v1/batch-sales/{id}/close", id))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"));

        // Open once, then OPEN -> OPEN rejected
        mockMvc.perform(post("/api/v1/batch-sales/{id}/open", id)).andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/batch-sales/{id}/open", id))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"));

        // Close once, then CLOSED -> OPEN rejected
        mockMvc.perform(post("/api/v1/batch-sales/{id}/close", id)).andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/batch-sales/{id}/open", id))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"));
    }

    @Test
    void rejectsDuplicateSkuWith409Conflict() throws Exception {
        createBatchSale("BF-2026-500G", 1850, 100);

        String duplicatePayload =
                """
                {
                  "sku": "BF-2026-500G",
                  "name": "Duplicate Batch",
                  "unitPriceCents": 1850,
                  "initialQuantity": 50
                }
                """;

        mockMvc.perform(post("/api/v1/batch-sales")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(duplicatePayload))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("BATCH_SALE_ALREADY_EXISTS"));
    }

    @Test
    void returns404ForUnknownIdOrSku() throws Exception {
        mockMvc.perform(post("/api/v1/batch-sales/{id}/open", UUID.randomUUID()))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("BATCH_SALE_NOT_FOUND"));

        mockMvc.perform(get("/api/v1/batch-sales/UNKNOWN-SKU/availability"))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("BATCH_SALE_NOT_FOUND"));
    }

    @Test
    void rejectsInvalidCreatePayloadWith400ValidationError() throws Exception {
        String invalidPayload =
                """
                {
                  "sku": "",
                  "name": "Bad Batch",
                  "unitPriceCents": 0,
                  "initialQuantity": -5
                }
                """;

        mockMvc.perform(post("/api/v1/batch-sales")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(invalidPayload))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.errors.sku").exists())
                .andExpect(jsonPath("$.errors.unitPriceCents").exists())
                .andExpect(jsonPath("$.errors.initialQuantity").exists());
    }

    private String createBatchSale(String sku, int unitPriceCents, int initialQuantity) throws Exception {
        String payload =
                """
                {
                  "sku": "%s",
                  "name": "2026 Black Forest Fir Honeydew (500g)",
                  "unitPriceCents": %d,
                  "initialQuantity": %d
                }
                """
                        .formatted(sku, unitPriceCents, initialQuantity);

        MvcResult result = mockMvc.perform(post("/api/v1/batch-sales")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andReturn();

        return objectMapper.readTree(result.getResponse().getContentAsString()).get("id").asText();
    }
}
