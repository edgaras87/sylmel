package com.sylmel.catalog.internal;

import com.sylmel.catalog.BatchSaleStatus;
import com.sylmel.shared.DomainException;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.springframework.http.HttpStatus;

@Entity
@Table(name = "batch_sales")
public class BatchSale {

    public static final String DEFAULT_CURRENCY = "EUR";

    @Id
    @Column(name = "id", nullable = false)
    private UUID id;

    @Column(name = "sku", nullable = false, unique = true, length = 64)
    private String sku;

    @Column(name = "name", nullable = false, length = 255)
    private String name;

    @Column(name = "unit_price_cents", nullable = false)
    private int unitPriceCents;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "currency", nullable = false, length = 3)
    private String currency;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16)
    private BatchSaleStatus status;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "opened_at")
    private Instant openedAt;

    @Column(name = "closed_at")
    private Instant closedAt;

    protected BatchSale() {
        // Required by JPA
    }

    private BatchSale(
            UUID id,
            String sku,
            String name,
            int unitPriceCents,
            String currency,
            BatchSaleStatus status,
            Instant createdAt) {
        this.id = id;
        this.sku = sku;
        this.name = name;
        this.unitPriceCents = unitPriceCents;
        this.currency = currency;
        this.status = status;
        this.createdAt = createdAt;
    }

    public static BatchSale schedule(String sku, String name, int unitPriceCents, Instant now) {
        String normalizedSku = requireNonBlank(sku, "sku");
        String normalizedName = requireNonBlank(name, "name");
        if (unitPriceCents <= 0) {
            throw new IllegalArgumentException("unitPriceCents must be positive");
        }
        Objects.requireNonNull(now, "now must not be null");

        return new BatchSale(
                UUID.randomUUID(),
                normalizedSku,
                normalizedName,
                unitPriceCents,
                DEFAULT_CURRENCY,
                BatchSaleStatus.SCHEDULED,
                now);
    }

    public void open(Instant now) {
        Objects.requireNonNull(now, "now must not be null");
        if (this.status != BatchSaleStatus.SCHEDULED) {
            throw new DomainException(
                    "INVALID_STATE_TRANSITION",
                    HttpStatus.CONFLICT,
                    "Cannot open batch sale from status " + this.status);
        }
        this.status = BatchSaleStatus.OPEN;
        this.openedAt = now;
    }

    public void close(Instant now) {
        Objects.requireNonNull(now, "now must not be null");
        if (this.status != BatchSaleStatus.OPEN) {
            throw new DomainException(
                    "INVALID_STATE_TRANSITION",
                    HttpStatus.CONFLICT,
                    "Cannot close batch sale from status " + this.status);
        }
        this.status = BatchSaleStatus.CLOSED;
        this.closedAt = now;
    }

    private static String requireNonBlank(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }

    public UUID getId() {
        return id;
    }

    public String getSku() {
        return sku;
    }

    public String getName() {
        return name;
    }

    public int getUnitPriceCents() {
        return unitPriceCents;
    }

    public String getCurrency() {
        return currency;
    }

    public BatchSaleStatus getStatus() {
        return status;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getOpenedAt() {
        return openedAt;
    }

    public Instant getClosedAt() {
        return closedAt;
    }
}
