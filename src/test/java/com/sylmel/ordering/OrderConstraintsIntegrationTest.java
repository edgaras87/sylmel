package com.sylmel.ordering;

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
class OrderConstraintsIntegrationTest {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void cleanOrders() {
        jdbcTemplate.execute("DELETE FROM orders");
    }

    @Test
    void databaseAcceptsValidOrderWithNullablePaymentFields() {
        int rows = jdbcTemplate.update(
                """
                INSERT INTO orders (id, sku, quantity, unit_price_cents, total_cents, currency, status, reservation_id, idempotency_key, payment_session_id, payment_redirect_url, created_at, updated_at)
                VALUES (?, 'BF-2026-500G', 2, 1850, 3700, 'EUR', 'AWAITING_PAYMENT', ?, ?, NULL, NULL, now(), now())
                """,
                UUID.randomUUID(),
                UUID.randomUUID(),
                "idem-" + UUID.randomUUID());

        assertThat(rows).isEqualTo(1);
    }

    @Test
    void databaseRejectsQuantityExceedingCapOfSix() {
        assertThatThrownBy(() -> jdbcTemplate.update(
                        """
                        INSERT INTO orders (id, sku, quantity, unit_price_cents, total_cents, currency, status, reservation_id, idempotency_key, payment_session_id, created_at, updated_at)
                        VALUES (?, 'BF-2026-500G', 7, 1850, 12950, 'EUR', 'AWAITING_PAYMENT', ?, ?, NULL, now(), now())
                        """,
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        "idem-" + UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void databaseRejectsZeroQuantity() {
        assertThatThrownBy(() -> jdbcTemplate.update(
                        """
                        INSERT INTO orders (id, sku, quantity, unit_price_cents, total_cents, currency, status, reservation_id, idempotency_key, payment_session_id, created_at, updated_at)
                        VALUES (?, 'BF-2026-500G', 0, 1850, 0, 'EUR', 'AWAITING_PAYMENT', ?, ?, NULL, now(), now())
                        """,
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        "idem-" + UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void databaseRejectsNonPositiveUnitPrice() {
        assertThatThrownBy(() -> jdbcTemplate.update(
                        """
                        INSERT INTO orders (id, sku, quantity, unit_price_cents, total_cents, currency, status, reservation_id, idempotency_key, payment_session_id, created_at, updated_at)
                        VALUES (?, 'BF-2026-500G', 1, 0, 0, 'EUR', 'AWAITING_PAYMENT', ?, ?, NULL, now(), now())
                        """,
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        "idem-" + UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void databaseRejectsMismatchedTotalCents() {
        assertThatThrownBy(() -> jdbcTemplate.update(
                        """
                        INSERT INTO orders (id, sku, quantity, unit_price_cents, total_cents, currency, status, reservation_id, idempotency_key, payment_session_id, created_at, updated_at)
                        VALUES (?, 'BF-2026-500G', 2, 1850, 3699, 'EUR', 'AWAITING_PAYMENT', ?, ?, NULL, now(), now())
                        """,
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        "idem-" + UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void databaseRejectsNonEurCurrency() {
        assertThatThrownBy(() -> jdbcTemplate.update(
                        """
                        INSERT INTO orders (id, sku, quantity, unit_price_cents, total_cents, currency, status, reservation_id, idempotency_key, payment_session_id, created_at, updated_at)
                        VALUES (?, 'BF-2026-500G', 1, 1850, 1850, 'USD', 'AWAITING_PAYMENT', ?, ?, NULL, now(), now())
                        """,
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        "idem-" + UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void databaseRejectsInvalidStatus() {
        assertThatThrownBy(() -> jdbcTemplate.update(
                        """
                        INSERT INTO orders (id, sku, quantity, unit_price_cents, total_cents, currency, status, reservation_id, idempotency_key, payment_session_id, created_at, updated_at)
                        VALUES (?, 'BF-2026-500G', 1, 1850, 1850, 'EUR', 'PAID', ?, ?, NULL, now(), now())
                        """,
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        "idem-" + UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void databaseRejectsDuplicateReservationId() {
        UUID sharedReservationId = UUID.randomUUID();
        jdbcTemplate.update(
                """
                INSERT INTO orders (id, sku, quantity, unit_price_cents, total_cents, currency, status, reservation_id, idempotency_key, payment_session_id, created_at, updated_at)
                VALUES (?, 'BF-2026-500G', 1, 1850, 1850, 'EUR', 'AWAITING_PAYMENT', ?, ?, NULL, now(), now())
                """,
                UUID.randomUUID(),
                sharedReservationId,
                "idem-" + UUID.randomUUID());

        assertThatThrownBy(() -> jdbcTemplate.update(
                        """
                        INSERT INTO orders (id, sku, quantity, unit_price_cents, total_cents, currency, status, reservation_id, idempotency_key, payment_session_id, created_at, updated_at)
                        VALUES (?, 'BF-2026-500G', 1, 1850, 1850, 'EUR', 'AWAITING_PAYMENT', ?, ?, NULL, now(), now())
                        """,
                        UUID.randomUUID(),
                        sharedReservationId,
                        "idem-" + UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void databaseRejectsDuplicateIdempotencyKey() {
        String sharedKey = "db-key-1";
        jdbcTemplate.update(
                """
                INSERT INTO orders (id, sku, quantity, unit_price_cents, total_cents, currency, status, reservation_id, idempotency_key, payment_session_id, created_at, updated_at)
                VALUES (?, 'BF-2026-500G', 1, 1850, 1850, 'EUR', 'AWAITING_PAYMENT', ?, ?, NULL, now(), now())
                """,
                UUID.randomUUID(),
                UUID.randomUUID(),
                sharedKey);

        assertThatThrownBy(() -> jdbcTemplate.update(
                        """
                        INSERT INTO orders (id, sku, quantity, unit_price_cents, total_cents, currency, status, reservation_id, idempotency_key, payment_session_id, created_at, updated_at)
                        VALUES (?, 'BF-2026-500G', 1, 1850, 1850, 'EUR', 'AWAITING_PAYMENT', ?, ?, NULL, now(), now())
                        """,
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        sharedKey))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void databaseRejectsBlankIdempotencyKey() {
        assertThatThrownBy(() -> jdbcTemplate.update(
                        """
                        INSERT INTO orders (id, sku, quantity, unit_price_cents, total_cents, currency, status, reservation_id, idempotency_key, payment_session_id, created_at, updated_at)
                        VALUES (?, 'BF-2026-500G', 1, 1850, 1850, 'EUR', 'AWAITING_PAYMENT', ?, '   ', NULL, now(), now())
                        """,
                        UUID.randomUUID(),
                        UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}
