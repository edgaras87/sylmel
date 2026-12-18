package com.sylmel.inventory;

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
class ReservationConstraintsIntegrationTest {

    private static final String EXISTING_SKU = "BF-2026-500G";

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void resetTables() {
        jdbcTemplate.execute("DELETE FROM reservations");
        jdbcTemplate.execute("DELETE FROM stocks");
        jdbcTemplate.update(
                """
                INSERT INTO stocks (sku, total_quantity, available_quantity, reserved_quantity, sold_quantity, created_at, updated_at)
                VALUES (?, 100, 100, 0, 0, now(), now())
                """,
                EXISTING_SKU);
    }

    @Test
    void databaseAcceptsValidReservation() {
        UUID id = UUID.randomUUID();

        int rows = jdbcTemplate.update(
                """
                INSERT INTO reservations (id, sku, quantity, status, created_at, expires_at, updated_at)
                VALUES (?, ?, 2, 'ACTIVE', now(), now() + interval '15 minutes', now())
                """,
                id,
                EXISTING_SKU);

        assertThat(rows).isEqualTo(1);
    }

    @Test
    void databaseRejectsUnknownSkuForeignKey() {
        assertThatThrownBy(() -> jdbcTemplate.update(
                        """
                        INSERT INTO reservations (id, sku, quantity, status, created_at, expires_at, updated_at)
                        VALUES (?, 'UNKNOWN-SKU', 1, 'ACTIVE', now(), now() + interval '15 minutes', now())
                        """,
                        UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void databaseRejectsZeroOrNegativeQuantity() {
        assertThatThrownBy(() -> jdbcTemplate.update(
                        """
                        INSERT INTO reservations (id, sku, quantity, status, created_at, expires_at, updated_at)
                        VALUES (?, ?, 0, 'ACTIVE', now(), now() + interval '15 minutes', now())
                        """,
                        UUID.randomUUID(),
                        EXISTING_SKU))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void databaseRejectsInvalidStatus() {
        assertThatThrownBy(() -> jdbcTemplate.update(
                        """
                        INSERT INTO reservations (id, sku, quantity, status, created_at, expires_at, updated_at)
                        VALUES (?, ?, 1, 'PENDING', now(), now() + interval '15 minutes', now())
                        """,
                        UUID.randomUUID(),
                        EXISTING_SKU))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void databaseRejectsExpiresAtNotAfterCreatedAt() {
        assertThatThrownBy(() -> jdbcTemplate.update(
                        """
                        INSERT INTO reservations (id, sku, quantity, status, created_at, expires_at, updated_at)
                        VALUES (?, ?, 1, 'ACTIVE', TIMESTAMPTZ '2026-12-17T10:00:00Z', TIMESTAMPTZ '2026-12-17T10:00:00Z', TIMESTAMPTZ '2026-12-17T10:00:00Z')
                        """,
                        UUID.randomUUID(),
                        EXISTING_SKU))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}
