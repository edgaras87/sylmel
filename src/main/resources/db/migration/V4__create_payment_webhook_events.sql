CREATE TABLE payment_webhook_events (
    id           UUID         PRIMARY KEY,
    psp_event_id VARCHAR(128) NOT NULL,
    order_id     UUID         NOT NULL,
    outcome      VARCHAR(16)  NOT NULL,
    received_at  TIMESTAMPTZ  NOT NULL,

    CONSTRAINT chk_payment_webhook_events_psp_event_id_non_blank
        CHECK (btrim(psp_event_id) <> ''),
    CONSTRAINT chk_payment_webhook_events_outcome
        CHECK (outcome IN ('SUCCEEDED', 'FAILED')),
    CONSTRAINT uq_payment_webhook_events_psp_event_id
        UNIQUE (psp_event_id)
);
