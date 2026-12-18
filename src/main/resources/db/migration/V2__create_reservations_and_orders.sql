CREATE TABLE reservations (
    id UUID PRIMARY KEY,
    sku VARCHAR(64) NOT NULL,
    quantity INTEGER NOT NULL,
    status VARCHAR(16) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,

    CONSTRAINT fk_reservations_sku FOREIGN KEY (sku) REFERENCES stocks (sku),
    CONSTRAINT chk_reservations_quantity_positive CHECK (quantity > 0),
    CONSTRAINT chk_reservations_status CHECK (status IN ('ACTIVE', 'COMMITTED', 'RELEASED', 'EXPIRED')),
    CONSTRAINT chk_reservations_expires_after_created CHECK (expires_at > created_at)
);

CREATE INDEX idx_reservations_sku ON reservations (sku);

CREATE TABLE orders (
    id UUID PRIMARY KEY,
    sku VARCHAR(64) NOT NULL,
    quantity INTEGER NOT NULL,
    unit_price_cents INTEGER NOT NULL,
    total_cents INTEGER NOT NULL,
    currency CHAR(3) NOT NULL DEFAULT 'EUR',
    status VARCHAR(20) NOT NULL,
    reservation_id UUID NOT NULL,
    payment_session_id VARCHAR(128),
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,

    CONSTRAINT uq_orders_reservation_id UNIQUE (reservation_id),
    CONSTRAINT chk_orders_quantity_range CHECK (quantity >= 1 AND quantity <= 6),
    CONSTRAINT chk_orders_unit_price_positive CHECK (unit_price_cents > 0),
    CONSTRAINT chk_orders_total_matches CHECK (total_cents = unit_price_cents * quantity),
    CONSTRAINT chk_orders_currency_eur CHECK (currency = 'EUR'),
    CONSTRAINT chk_orders_status CHECK (status IN ('AWAITING_PAYMENT', 'CONFIRMED', 'CANCELLED'))
);
