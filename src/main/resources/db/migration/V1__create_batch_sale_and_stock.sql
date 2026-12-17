CREATE TABLE batch_sales (
    id UUID PRIMARY KEY,
    sku VARCHAR(64) NOT NULL,
    name VARCHAR(255) NOT NULL,
    unit_price_cents INTEGER NOT NULL,
    currency CHAR(3) NOT NULL DEFAULT 'EUR',
    status VARCHAR(16) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    opened_at TIMESTAMPTZ,
    closed_at TIMESTAMPTZ,

    CONSTRAINT uq_batch_sales_sku UNIQUE (sku),
    CONSTRAINT chk_batch_sales_unit_price_positive CHECK (unit_price_cents > 0),
    CONSTRAINT chk_batch_sales_currency_eur CHECK (currency = 'EUR'),
    CONSTRAINT chk_batch_sales_status CHECK (status IN ('SCHEDULED', 'OPEN', 'CLOSED'))
);

CREATE TABLE stocks (
    sku VARCHAR(64) PRIMARY KEY,
    total_quantity INTEGER NOT NULL,
    available_quantity INTEGER NOT NULL,
    reserved_quantity INTEGER NOT NULL DEFAULT 0,
    sold_quantity INTEGER NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,

    CONSTRAINT chk_stocks_total_positive CHECK (total_quantity > 0),
    CONSTRAINT chk_stocks_available_non_negative CHECK (available_quantity >= 0),
    CONSTRAINT chk_stocks_reserved_non_negative CHECK (reserved_quantity >= 0),
    CONSTRAINT chk_stocks_sold_non_negative CHECK (sold_quantity >= 0),
    CONSTRAINT chk_stocks_bucket_balance CHECK (
        available_quantity + reserved_quantity + sold_quantity = total_quantity
    )
);
