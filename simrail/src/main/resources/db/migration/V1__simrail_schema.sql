CREATE TABLE rail_transactions (
    rail_correlation_key VARCHAR(128) PRIMARY KEY,
    amount_minor         BIGINT       NOT NULL CHECK (amount_minor > 0),
    currency             VARCHAR(3)   NOT NULL,
    destination_ref      VARCHAR(128) NOT NULL,
    scenario             VARCHAR(64)  NOT NULL,
    seed                 BIGINT       NOT NULL DEFAULT 0,
    hidden_truth_status  VARCHAR(32)  NOT NULL CHECK (hidden_truth_status IN ('SUCCEEDED', 'FAILED', 'NEVER_RECEIVED')),
    visible_after        TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    created_at           TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);
