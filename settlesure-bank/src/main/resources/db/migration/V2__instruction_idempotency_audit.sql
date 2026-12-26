-- ============================================================================
-- SettleSure Phase 2 — V2: Payment Instructions, Idempotency Keys & Audit Logs
-- ============================================================================

CREATE TABLE idempotency_keys (
    scope           VARCHAR(64)  NOT NULL,
    idempotency_key VARCHAR(128) NOT NULL,
    payload_hash    VARCHAR(64)  NOT NULL,
    response_status INTEGER      NOT NULL,
    response_body   TEXT         NOT NULL,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    PRIMARY KEY (scope, idempotency_key)
);

CREATE TABLE payment_instructions (
    payment_id           UUID         PRIMARY KEY,
    client_reference     VARCHAR(128) NOT NULL UNIQUE,
    rail_correlation_key VARCHAR(128) NOT NULL UNIQUE,
    source_account_id    VARCHAR(64)  NOT NULL,
    destination_ref      VARCHAR(128) NOT NULL,
    amount_minor         BIGINT       NOT NULL CHECK (amount_minor > 0),
    currency             VARCHAR(3)   NOT NULL,
    instruction_status   VARCHAR(32)  NOT NULL,
    dispatch_status      VARCHAR(32)  NOT NULL,
    rail_outcome_status  VARCHAR(32)  NOT NULL,
    settlement_status    VARCHAR(32)  NOT NULL,
    return_status        VARCHAR(32)  NOT NULL,
    investigation_status VARCHAR(32)  NOT NULL,
    version              BIGINT       NOT NULL DEFAULT 0,
    created_at           TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    updated_at           TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_payment_instructions_source ON payment_instructions (source_account_id);
CREATE INDEX idx_payment_instructions_statuses ON payment_instructions (rail_outcome_status, settlement_status);

CREATE INDEX idx_journal_entries_payment_id ON journal_entries (payment_id);

CREATE TABLE audit_logs (
    audit_id       UUID         PRIMARY KEY,
    actor_id       VARCHAR(64)  NOT NULL,
    action         VARCHAR(64)  NOT NULL,
    entity_type    VARCHAR(64)  NOT NULL,
    entity_id      VARCHAR(128) NOT NULL,
    correlation_id VARCHAR(128),
    before_state   TEXT,
    after_state    TEXT,
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_audit_logs_entity ON audit_logs (entity_type, entity_id);

CREATE TRIGGER trg_audit_logs_immutable
    BEFORE UPDATE OR DELETE ON audit_logs
    FOR EACH ROW EXECUTE FUNCTION forbid_ledger_mutation();
