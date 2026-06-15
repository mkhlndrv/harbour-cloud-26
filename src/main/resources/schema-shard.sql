-- One payment row per item in a bulk request. This table is sharded: the same
-- DDL runs on every shard, and rows are routed by loyalty card id.
CREATE TABLE IF NOT EXISTS payment (
    id                VARCHAR(36)   PRIMARY KEY,
    request_id        VARCHAR(36)   NOT NULL,
    store_id          VARCHAR(128)  NOT NULL,
    coffee_type       VARCHAR(40)   NOT NULL,
    price             NUMERIC(12,2) NOT NULL,
    currency          VARCHAR(3)    NOT NULL,
    loyalty_card_id   VARCHAR(128)  NOT NULL,
    shard_key         VARCHAR(128)  NOT NULL,
    status            VARCHAR(20)   NOT NULL,
    remote_payment_id VARCHAR(64),
    idempotency_key   VARCHAR(64)   NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_payment_status ON payment(status);
CREATE INDEX IF NOT EXISTS idx_payment_request ON payment(request_id);
