package com.sylmel.inventory.internal.domain;

import com.sylmel.shared.DomainException;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import org.springframework.http.HttpStatus;

@Entity
@Table(name = "stocks")
public class Stock {

    @Id
    @Column(name = "sku", nullable = false, length = 64)
    private String sku;

    @Column(name = "total_quantity", nullable = false)
    private int totalQuantity;

    @Column(name = "available_quantity", nullable = false)
    private int availableQuantity;

    @Column(name = "reserved_quantity", nullable = false)
    private int reservedQuantity;

    @Column(name = "sold_quantity", nullable = false)
    private int soldQuantity;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Stock() {
        // Required by JPA
    }

    private Stock(
            String sku,
            int totalQuantity,
            int availableQuantity,
            int reservedQuantity,
            int soldQuantity,
            Instant now) {
        this.sku = sku;
        this.totalQuantity = totalQuantity;
        this.availableQuantity = availableQuantity;
        this.reservedQuantity = reservedQuantity;
        this.soldQuantity = soldQuantity;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public static Stock initialize(String sku, int initialQuantity, Instant now) {
        if (sku == null || sku.isBlank()) {
            throw new IllegalArgumentException("sku must not be blank");
        }
        if (initialQuantity <= 0) {
            throw new IllegalArgumentException("initialQuantity must be positive");
        }
        Objects.requireNonNull(now, "now must not be null");

        Stock stock = new Stock(sku.trim(), initialQuantity, initialQuantity, 0, 0, now);
        stock.assertInvariants();
        return stock;
    }

    public void reserve(int quantity, Instant now) {
        if (quantity <= 0) {
            throw new IllegalArgumentException("quantity must be positive");
        }
        Objects.requireNonNull(now, "now must not be null");
        if (availableQuantity < quantity) {
            throw new DomainException(
                    "INSUFFICIENT_STOCK",
                    HttpStatus.CONFLICT,
                    "Insufficient stock for SKU " + sku + ": requested " + quantity + ", available " + availableQuantity);
        }

        this.availableQuantity -= quantity;
        this.reservedQuantity += quantity;
        this.updatedAt = now;
        assertInvariants();
    }

    public void release(int quantity, Instant now) {
        if (quantity <= 0) {
            throw new IllegalArgumentException("quantity must be positive");
        }
        Objects.requireNonNull(now, "now must not be null");
        if (reservedQuantity < quantity) {
            throw new IllegalStateException(
                    "Cannot release " + quantity + " for SKU " + sku + ": only " + reservedQuantity + " reserved");
        }

        this.reservedQuantity -= quantity;
        this.availableQuantity += quantity;
        this.updatedAt = now;
        assertInvariants();
    }

    public void commit(int quantity, Instant now) {
        if (quantity <= 0) {
            throw new IllegalArgumentException("quantity must be positive");
        }
        Objects.requireNonNull(now, "now must not be null");
        if (reservedQuantity < quantity) {
            throw new IllegalStateException(
                    "Cannot commit " + quantity + " for SKU " + sku + ": only " + reservedQuantity + " reserved");
        }

        this.reservedQuantity -= quantity;
        this.soldQuantity += quantity;
        this.updatedAt = now;
        assertInvariants();
    }

    private void assertInvariants() {
        if (totalQuantity <= 0
                || availableQuantity < 0
                || reservedQuantity < 0
                || soldQuantity < 0
                || (long) availableQuantity + reservedQuantity + soldQuantity != totalQuantity) {
            throw new IllegalStateException(
                    "Stock 4-bucket invariant violated for SKU " + sku
                            + ": total=" + totalQuantity
                            + ", available=" + availableQuantity
                            + ", reserved=" + reservedQuantity
                            + ", sold=" + soldQuantity);
        }
    }

    public String getSku() {
        return sku;
    }

    public int getTotalQuantity() {
        return totalQuantity;
    }

    public int getAvailableQuantity() {
        return availableQuantity;
    }

    public int getReservedQuantity() {
        return reservedQuantity;
    }

    public int getSoldQuantity() {
        return soldQuantity;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
