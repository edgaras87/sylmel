package com.sylmel.payments;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sylmel.TestcontainersConfiguration;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
class PaymentWebhookConstraintsIntegrationTest {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void cleanEvents() {
        jdbcTemplate.execute("DELETE FROM payment_webhook_events");
    }

    @Test
    void databaseAcceptsValidPaymentWebhookEvent() {
        int rows = jdbcTemplate.update(
                """
                INSERT INTO payment_webhook_events (id, psp_event_id, order_id, outcome, received_at)
                VALUES (?, ?, ?, 'SUCCEEDED', now())
                """,
                UUID.randomUUID(),
                "db-evt-" + UUID.randomUUID(),
                UUID.randomUUID());

        assertThat(rows).isEqualTo(1);
    }

    @Test
    void databaseRejectsDuplicatePspEventId() {
        String sharedEventId = "db-evt-dup-1";
        jdbcTemplate.update(
                """
                INSERT INTO payment_webhook_events (id, psp_event_id, order_id, outcome, received_at)
                VALUES (?, ?, ?, 'SUCCEEDED', now())
                """,
                UUID.randomUUID(),
                sharedEventId,
                UUID.randomUUID());

        assertThatThrownBy(() -> jdbcTemplate.update(
                        """
                        INSERT INTO payment_webhook_events (id, psp_event_id, order_id, outcome, received_at)
                        VALUES (?, ?, ?, 'FAILED', now())
                        """,
                        UUID.randomUUID(),
                        sharedEventId,
                        UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void databaseRejectsBlankPspEventId() {
        assertThatThrownBy(() -> jdbcTemplate.update(
                        """
                        INSERT INTO payment_webhook_events (id, psp_event_id, order_id, outcome, received_at)
                        VALUES (?, '   ', ?, 'SUCCEEDED', now())
                        """,
                        UUID.randomUUID(),
                        UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void databaseRejectsInvalidOutcome() {
        assertThatThrownBy(() -> jdbcTemplate.update(
                        """
                        INSERT INTO payment_webhook_events (id, psp_event_id, order_id, outcome, received_at)
                        VALUES (?, ?, ?, 'REFUNDED', now())
                        """,
                        UUID.randomUUID(),
                        "db-evt-" + UUID.randomUUID(),
                        UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}
