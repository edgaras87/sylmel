ALTER TABLE orders
    ADD COLUMN idempotency_key VARCHAR(128) NOT NULL,
    ADD COLUMN payment_redirect_url VARCHAR(512),
    ADD CONSTRAINT chk_orders_idempotency_key_non_blank CHECK (btrim(idempotency_key) <> ''),
    ADD CONSTRAINT uq_orders_idempotency_key UNIQUE (idempotency_key);
