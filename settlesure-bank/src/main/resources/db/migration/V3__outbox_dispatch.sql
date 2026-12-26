-- ============================================================================
-- SettleSure Phase 3 — V3: Transactional Outbox, Inbox & Dispatch Attempts
-- ============================================================================

CREATE TABLE outbox_events (
    event_id        UUID        PRIMARY KEY,
    event_type      VARCHAR(64) NOT NULL,
    aggregate_id    UUID        NOT NULL,
    payload_json    TEXT        NOT NULL,
    status          VARCHAR(24) NOT NULL DEFAULT 'PENDING'
        CHECK (status IN ('PENDING', 'PROCESSING', 'PROCESSED', 'FAILED')),
    attempt_count   INTEGER     NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    locked_until    TIMESTAMPTZ,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_outbox_pending
    ON outbox_events (next_attempt_at)
    WHERE status = 'PENDING';

CREATE TABLE inbox_events (
    external_event_id VARCHAR(128) PRIMARY KEY,
    source            VARCHAR(32)  NOT NULL,
    payload_hash      VARCHAR(64)  NOT NULL,
    received_at       TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

CREATE TABLE dispatch_attempts (
    attempt_id             UUID         PRIMARY KEY,
    payment_id             UUID         NOT NULL,
    attempt_number         INTEGER      NOT NULL,
    rail_correlation_key   VARCHAR(128) NOT NULL,
    status                 VARCHAR(32)  NOT NULL,
    outcome_classification VARCHAR(32),
    dispatched_at          TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    completed_at           TIMESTAMPTZ
);

CREATE INDEX idx_dispatch_attempts_payment ON dispatch_attempts (payment_id);
