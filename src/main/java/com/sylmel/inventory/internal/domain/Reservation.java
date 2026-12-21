package com.sylmel.inventory.internal.domain;

import com.sylmel.inventory.ReservationStatus;
import com.sylmel.shared.DomainException;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.springframework.http.HttpStatus;

@Entity
@Table(name = "reservations")
public class Reservation {

    public static final Duration DEFAULT_TTL = Duration.ofMinutes(15);

    @Id
    @Column(name = "id", nullable = false)
    private UUID id;

    @Column(name = "sku", nullable = false, length = 64)
    private String sku;

    @Column(name = "quantity", nullable = false)
    private int quantity;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16)
    private ReservationStatus status;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Reservation() {
        // Required by JPA
    }

    private Reservation(
            UUID id,
            String sku,
            int quantity,
            ReservationStatus status,
            Instant createdAt,
            Instant expiresAt,
            Instant updatedAt) {
        this.id = id;
        this.sku = sku;
        this.quantity = quantity;
        this.status = status;
        this.createdAt = createdAt;
        this.expiresAt = expiresAt;
        this.updatedAt = updatedAt;
    }

    public static Reservation create(String sku, int quantity, Instant now, Duration ttl) {
        if (sku == null || sku.isBlank()) {
            throw new IllegalArgumentException("sku must not be blank");
        }
        if (quantity <= 0) {
            throw new IllegalArgumentException("quantity must be positive");
        }
        Objects.requireNonNull(now, "now must not be null");
        if (ttl == null || ttl.isNegative() || ttl.isZero()) {
            throw new IllegalArgumentException("ttl must be positive");
        }

        return new Reservation(
                UUID.randomUUID(),
                sku.trim(),
                quantity,
                ReservationStatus.ACTIVE,
                now,
                now.plus(ttl),
                now);
    }

    public void release(Instant now) {
        Objects.requireNonNull(now, "now must not be null");
        if (this.status != ReservationStatus.ACTIVE) {
            throw new DomainException(
                    "INVALID_STATE_TRANSITION",
                    HttpStatus.CONFLICT,
                    "Cannot release reservation " + id + " from status " + status);
        }
        this.status = ReservationStatus.RELEASED;
        this.updatedAt = now;
    }

    public void commit(Instant now) {
        Objects.requireNonNull(now, "now must not be null");
        if (this.status != ReservationStatus.ACTIVE) {
            throw new DomainException(
                    "INVALID_STATE_TRANSITION",
                    HttpStatus.CONFLICT,
                    "Cannot commit reservation " + id + " from status " + status);
        }
        this.status = ReservationStatus.COMMITTED;
        this.updatedAt = now;
    }

    public void expire(Instant now) {
        Objects.requireNonNull(now, "now must not be null");
        if (this.status != ReservationStatus.ACTIVE) {
            throw new DomainException(
                    "INVALID_STATE_TRANSITION",
                    HttpStatus.CONFLICT,
                    "Cannot expire reservation " + id + " from status " + status);
        }
        if (now.isBefore(this.expiresAt)) {
            throw new DomainException(
                    "RESERVATION_NOT_EXPIRED",
                    HttpStatus.CONFLICT,
                    "Cannot expire reservation " + id + " before expiresAt " + expiresAt);
        }
        this.status = ReservationStatus.EXPIRED;
        this.updatedAt = now;
    }

    public UUID getId() {
        return id;
    }

    public String getSku() {
        return sku;
    }

    public int getQuantity() {
        return quantity;
    }

    public ReservationStatus getStatus() {
        return status;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
