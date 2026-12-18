package com.sylmel.inventory;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sylmel.TestcontainersConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
class StockConstraintsIntegrationTest {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void cleanStocks() {
        jdbcTemplate.execute("DELETE FROM reservations");
        jdbcTemplate.execute("DELETE FROM stocks");
    }

    @Test
    void databaseRejectsZeroOrNegativeTotalQuantity() {
        assertThatThrownBy(() -> jdbcTemplate.update(
                        """
                        INSERT INTO stocks (sku, total_quantity, available_quantity, reserved_quantity, sold_quantity, created_at, updated_at)
                        VALUES ('ZERO-SKU', 0, 0, 0, 0, now(), now())
                        """))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void databaseRejectsNegativeAvailableQuantity() {
        assertThatThrownBy(() -> jdbcTemplate.update(
                        """
                        INSERT INTO stocks (sku, total_quantity, available_quantity, reserved_quantity, sold_quantity, created_at, updated_at)
                        VALUES ('NEG-SKU', 10, -1, 11, 0, now(), now())
                        """))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void databaseRejectsUnbalancedFourBucketsOnInsert() {
        assertThatThrownBy(() -> jdbcTemplate.update(
                        """
                        INSERT INTO stocks (sku, total_quantity, available_quantity, reserved_quantity, sold_quantity, created_at, updated_at)
                        VALUES ('UNBAL-SKU', 100, 90, 5, 0, now(), now())
                        """))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void databaseRejectsUnbalancedFourBucketsOnUpdate() {
        jdbcTemplate.update(
                """
                INSERT INTO stocks (sku, total_quantity, available_quantity, reserved_quantity, sold_quantity, created_at, updated_at)
                VALUES ('VALID-SKU', 100, 100, 0, 0, now(), now())
                """);

        assertThatThrownBy(() -> jdbcTemplate.update(
                        """
                        UPDATE stocks
                        SET available_quantity = 95, reserved_quantity = 10
                        WHERE sku = 'VALID-SKU'
                        """))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}
