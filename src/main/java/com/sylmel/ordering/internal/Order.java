package com.sylmel.ordering.internal;

import com.sylmel.ordering.OrderStatus;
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
@Table(name = "orders")
public class Order {

    public static final int MAX_QUANTITY_PER_ORDER = 6;
    public static final String DEFAULT_CURRENCY = "EUR";

    @Id
    @Column(name = "id", nullable = false)
    private UUID id;

    @Column(name = "sku", nullable = false, length = 64)
    private String sku;

    @Column(name = "quantity", nullable = false)
    private int quantity;

    @Column(name = "unit_price_cents", nullable = false)
    private int unitPriceCents;

    @Column(name = "total_cents", nullable = false)
    private int totalCents;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "currency", nullable = false, length = 3)
    private String currency;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private OrderStatus status;

    @Column(name = "reservation_id", nullable = false, unique = true)
    private UUID reservationId;

    @Column(name = "payment_session_id", length = 128)
    private String paymentSessionId;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Order() {
        // Required by JPA
    }

    private Order(
            UUID id,
            String sku,
            int quantity,
            int unitPriceCents,
            int totalCents,
            String currency,
            OrderStatus status,
            UUID reservationId,
            Instant createdAt,
            Instant updatedAt) {
        this.id = id;
        this.sku = sku;
        this.quantity = quantity;
        this.unitPriceCents = unitPriceCents;
        this.totalCents = totalCents;
        this.currency = currency;
        this.status = status;
        this.reservationId = reservationId;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
    }

    public static Order place(
            String sku,
            int quantity,
            int unitPriceCents,
            String currency,
            UUID reservationId,
            Instant now) {
        if (sku == null || sku.isBlank()) {
            throw new IllegalArgumentException("sku must not be blank");
        }
        if (quantity <= 0) {
            throw new IllegalArgumentException("quantity must be positive");
        }
        if (quantity > MAX_QUANTITY_PER_ORDER) {
            throw new DomainException(
                    "QUANTITY_CAP_EXCEEDED",
                    HttpStatus.BAD_REQUEST,
                    "Maximum " + MAX_QUANTITY_PER_ORDER + " jars allowed per order; requested " + quantity);
        }
        if (unitPriceCents <= 0) {
            throw new IllegalArgumentException("unitPriceCents must be positive");
        }
        if (!DEFAULT_CURRENCY.equals(currency)) {
            throw new IllegalArgumentException("Only EUR currency is supported in v1");
        }
        Objects.requireNonNull(reservationId, "reservationId must not be null");
        Objects.requireNonNull(now, "now must not be null");

        int totalCents = Math.multiplyExact(unitPriceCents, quantity);
        return new Order(
                UUID.randomUUID(),
                sku.trim(),
                quantity,
                unitPriceCents,
                totalCents,
                DEFAULT_CURRENCY,
                OrderStatus.AWAITING_PAYMENT,
                reservationId,
                now,
                now);
    }

    public void attachPaymentSession(String paymentSessionId, Instant now) {
        if (paymentSessionId == null || paymentSessionId.isBlank()) {
            throw new IllegalArgumentException("paymentSessionId must not be blank");
        }
        Objects.requireNonNull(now, "now must not be null");
        if (this.status != OrderStatus.AWAITING_PAYMENT) {
            throw new DomainException(
                    "INVALID_STATE_TRANSITION",
                    HttpStatus.CONFLICT,
                    "Cannot attach payment session to order " + id + " in status " + status);
        }
        this.paymentSessionId = paymentSessionId.trim();
        this.updatedAt = now;
    }

    public void cancel(Instant now) {
        Objects.requireNonNull(now, "now must not be null");
        if (this.status != OrderStatus.AWAITING_PAYMENT) {
            throw new DomainException(
                    "INVALID_STATE_TRANSITION",
                    HttpStatus.CONFLICT,
                    "Cannot cancel order " + id + " from status " + status);
        }
        this.status = OrderStatus.CANCELLED;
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

    public int getUnitPriceCents() {
        return unitPriceCents;
    }

    public int getTotalCents() {
        return totalCents;
    }

    public String getCurrency() {
        return currency;
    }

    public OrderStatus getStatus() {
        return status;
    }

    public UUID getReservationId() {
        return reservationId;
    }

    public String getPaymentSessionId() {
        return paymentSessionId;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
