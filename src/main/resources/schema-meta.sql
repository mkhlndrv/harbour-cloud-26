-- Request-level metadata for an async bulk submission. Lives on the meta shard.
CREATE TABLE IF NOT EXISTS import_request (
    id         VARCHAR(36)  PRIMARY KEY,
    store_id   VARCHAR(128) NOT NULL,
    status     VARCHAR(20)  NOT NULL,
    total      INT          NOT NULL,
    done       INT          NOT NULL DEFAULT 0,
    failed     INT          NOT NULL DEFAULT 0,
    created_at TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP
);
