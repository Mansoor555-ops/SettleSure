-- ============================================================================
-- SettleSure Phase 4 — V4: Evidence, Resolution Decisions & Investigation Cases
-- ============================================================================

CREATE TABLE payment_evidence (
    evidence_id      UUID         PRIMARY KEY,
    payment_id       UUID         NOT NULL,
    source           VARCHAR(32)  NOT NULL,
    external_ref     VARCHAR(128) NOT NULL,
    claimed_outcome  VARCHAR(32)  NOT NULL,
    payload_hash     VARCHAR(64)  NOT NULL,
    raw_payload_json TEXT         NOT NULL,
    observed_at      TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_evidence_dedup UNIQUE (source, external_ref, payload_hash)
);

CREATE INDEX idx_payment_evidence_payment ON payment_evidence (payment_id);

CREATE TABLE resolution_decisions (
    decision_id      UUID        PRIMARY KEY,
    payment_id       UUID        NOT NULL,
    previous_outcome VARCHAR(32) NOT NULL,
    new_outcome      VARCHAR(32) NOT NULL,
    reason           TEXT        NOT NULL,
    decided_at       TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE investigation_cases (
    case_id     UUID        PRIMARY KEY,
    payment_id  UUID        NOT NULL,
    reason_code VARCHAR(64) NOT NULL,
    status      VARCHAR(32) NOT NULL,
    notes       TEXT,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_investigation_cases_payment ON investigation_cases (payment_id);
