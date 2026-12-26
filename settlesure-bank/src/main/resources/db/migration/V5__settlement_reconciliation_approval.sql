-- ============================================================================
-- SettleSure Phase 5 — V5: Settlement CSVs, 3-Way Reconciliation & Maker-Checker
-- ============================================================================

CREATE TABLE settlement_batches (
    batch_id            UUID        PRIMARY KEY,
    file_hash           VARCHAR(64) NOT NULL UNIQUE,
    status              VARCHAR(32) NOT NULL CHECK (status IN ('IMPORTED', 'PARSE_FAILED', 'SUPERSEDED')),
    supersedes_batch_id UUID,
    error_message       TEXT,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE settlement_records (
    record_id            UUID         PRIMARY KEY,
    batch_id             UUID         NOT NULL REFERENCES settlement_batches (batch_id),
    rail_correlation_key VARCHAR(128) NOT NULL,
    amount_minor         BIGINT       NOT NULL CHECK (amount_minor > 0),
    currency             VARCHAR(3)   NOT NULL,
    rail_status          VARCHAR(32)  NOT NULL
);

CREATE INDEX idx_settlement_records_batch ON settlement_records (batch_id);
CREATE INDEX idx_settlement_records_key ON settlement_records (rail_correlation_key);

CREATE TABLE nostro_statements (
    statement_id         UUID         PRIMARY KEY,
    statement_ref        VARCHAR(128) NOT NULL UNIQUE,
    rail_correlation_key VARCHAR(128),
    amount_minor         BIGINT       NOT NULL CHECK (amount_minor > 0),
    currency             VARCHAR(3)   NOT NULL,
    direction            VARCHAR(6)   NOT NULL CHECK (direction IN ('DEBIT', 'CREDIT')),
    batch_ref            VARCHAR(128),
    created_at           TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

CREATE TABLE reconciliation_runs (
    run_id        UUID        PRIMARY KEY,
    batch_id      UUID        NOT NULL REFERENCES settlement_batches (batch_id),
    matched_count INTEGER     NOT NULL,
    break_count   INTEGER     NOT NULL,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE reconciliation_matches (
    match_id             UUID         PRIMARY KEY,
    run_id               UUID         NOT NULL REFERENCES reconciliation_runs (run_id),
    payment_id           UUID,
    rail_correlation_key VARCHAR(128) NOT NULL,
    match_type           VARCHAR(32)  NOT NULL,
    reason_code          VARCHAR(64)  NOT NULL,
    details              TEXT
);

CREATE TABLE approval_requests (
    approval_id   UUID        PRIMARY KEY,
    case_id       UUID        NOT NULL REFERENCES investigation_cases (case_id),
    action_type   VARCHAR(64) NOT NULL,
    maker_id      VARCHAR(64) NOT NULL,
    checker_id    VARCHAR(64),
    status        VARCHAR(24) NOT NULL CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED')),
    justification TEXT        NOT NULL,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    decided_at    TIMESTAMPTZ,
    CONSTRAINT chk_maker_not_checker CHECK (checker_id IS NULL OR maker_id <> checker_id)
);
