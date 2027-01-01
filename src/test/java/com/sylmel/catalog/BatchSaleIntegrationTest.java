package com.sylmel.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sylmel.TestcontainersConfiguration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.support.TransactionTemplate;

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

    @Autowired
    private TransactionTemplate transactionTemplate;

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

    @Test
    void overlongNameDoesNotMapToDuplicateSkuConflict() throws Exception {
        String overlongName = "A".repeat(256);
        String payload =
                """
                {
                  "sku": "BF-2026-LONG-NAME",
                  "name": "%s",
                  "unitPriceCents": 1850,
                  "initialQuantity": 10
                }
                """
                        .formatted(overlongName);

        assertThatThrownBy(() -> mockMvc.perform(post("/api/v1/batch-sales")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload)))
                .hasCauseInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void concurrentDuplicateSkuCreationReturnsSingle201And409ForOthers() throws Exception {
        int threads = 4;
        String payload =
                """
                {
                  "sku": "BF-2026-RACE",
                  "name": "Concurrent Batch Sale",
                  "unitPriceCents": 1850,
                  "initialQuantity": 100
                }
                """;

        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<MvcResult>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await(5, TimeUnit.SECONDS);
                    return mockMvc.perform(post("/api/v1/batch-sales")
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(payload))
                            .andReturn();
                }));
            }

            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            int createdCount = 0;
            int conflictCount = 0;
            for (Future<MvcResult> future : futures) {
                MvcResult result = future.get(10, TimeUnit.SECONDS);
                int status = result.getResponse().getStatus();
                if (status == 201) {
                    createdCount++;
                } else if (status == 409) {
                    conflictCount++;
                    JsonNode body = objectMapper.readTree(result.getResponse().getContentAsString());
                    assertThat(body.get("code").asText()).isEqualTo("BATCH_SALE_ALREADY_EXISTS");
                } else {
                    throw new AssertionError("Unexpected status " + status + ": "
                            + result.getResponse().getContentAsString());
                }
            }

            assertThat(createdCount).isEqualTo(1);
            assertThat(conflictCount).isEqualTo(threads - 1);
            Integer saleCount = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM batch_sales WHERE sku = 'BF-2026-RACE'", Integer.class);
            assertThat(saleCount).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void delayedOpenBlockedByRowLockCannotReopenClosedBatchSale() throws Exception {
        String id = createBatchSale("BF-2026-LOCK", 1850, 100);
        UUID saleId = UUID.fromString(id);

        CountDownLatch lockAcquired = new CountDownLatch(1);
        CountDownLatch releaseLock = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            // Tx 1 locks the batch_sales row, transitions it to CLOSED, and commits.
            Future<?> closingTx = pool.submit(() -> transactionTemplate.executeWithoutResult(status -> {
                jdbcTemplate.queryForObject(
                        "SELECT id FROM batch_sales WHERE id = ? FOR UPDATE", UUID.class, saleId);
                lockAcquired.countDown();
                try {
                    assertThat(releaseLock.await(5, TimeUnit.SECONDS)).isTrue();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new RuntimeException(e);
                }
                jdbcTemplate.update(
                        "UPDATE batch_sales SET status = 'CLOSED', opened_at = NOW(), closed_at = NOW() WHERE id = ?",
                        saleId);
            }));

            assertThat(lockAcquired.await(5, TimeUnit.SECONDS)).isTrue();

            // Tx 2 attempts to open while Tx 1 holds the FOR UPDATE lock.
            Future<MvcResult> openAttempt = pool.submit(() -> mockMvc.perform(
                            post("/api/v1/batch-sales/{id}/open", id))
                    .andReturn());

            // Confirm Tx 2 is blocked on PostgreSQL's row lock before Tx 1 closes and commits.
            awaitLockWait();
            releaseLock.countDown();

            closingTx.get(10, TimeUnit.SECONDS);
            MvcResult openResult = openAttempt.get(10, TimeUnit.SECONDS);

            assertThat(openResult.getResponse().getStatus()).isEqualTo(409);
            JsonNode body = objectMapper.readTree(openResult.getResponse().getContentAsString());
            assertThat(body.get("code").asText()).isEqualTo("INVALID_STATE_TRANSITION");

            String finalStatus = jdbcTemplate.queryForObject(
                    "SELECT status FROM batch_sales WHERE id = ?", String.class, saleId);
            assertThat(finalStatus).isEqualTo("CLOSED");
        } finally {
            pool.shutdownNow();
        }
    }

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
