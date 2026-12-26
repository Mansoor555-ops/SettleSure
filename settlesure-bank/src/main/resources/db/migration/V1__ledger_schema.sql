-- ============================================================================
-- SettleSure Phase 1 — V1: Double-Entry Financial Ledger Schema
-- Enforces:
--   1. Append-only immutability on journal_entries & journal_lines
--   2. Zero-sum double-entry balance (SUM(DEBIT) == SUM(CREDIT)) at COMMIT
--   3. Non-negative balances for customer deposits & liability hold accounts
-- ============================================================================

CREATE TABLE ledger_accounts (
    account_code   VARCHAR(10)  PRIMARY KEY,
    account_name   VARCHAR(100) NOT NULL UNIQUE,
    account_type   VARCHAR(20)  NOT NULL CHECK (account_type IN ('ASSET', 'LIABILITY', 'EQUITY', 'REVENUE', 'EXPENSE')),
    normal_balance VARCHAR(10)  NOT NULL CHECK (normal_balance IN ('DEBIT', 'CREDIT'))
);

INSERT INTO ledger_accounts (account_code, account_name, account_type, normal_balance) VALUES
    ('1010', 'SETTLEMENT_NOSTRO_BANK',     'ASSET',     'DEBIT'),
    ('1020', 'RAIL_CLEARING_RECEIVABLE',   'ASSET',     'DEBIT'),
    ('1030', 'SUSPENSE_ASSET',             'ASSET',     'DEBIT'),
    ('2010', 'CUSTOMER_DEPOSITS',          'LIABILITY', 'CREDIT'),
    ('2020', 'OUTGOING_PAYMENT_HOLD',      'LIABILITY', 'CREDIT'),
    ('2030', 'SETTLEMENT_PAYABLE_TO_RAIL', 'LIABILITY', 'CREDIT'),
    ('2040', 'SUSPENSE_LIABILITY',         'LIABILITY', 'CREDIT'),
    ('4010', 'PAYMENT_FEE_INCOME',         'REVENUE',   'CREDIT'),
    ('5010', 'OPERATIONAL_LOSS_EXPENSE',   'EXPENSE',   'DEBIT');

CREATE TABLE account_balances (
    account_code   VARCHAR(10) NOT NULL REFERENCES ledger_accounts (account_code),
    sub_account_id VARCHAR(64) NOT NULL DEFAULT 'DEFAULT',
    currency       VARCHAR(3)  NOT NULL,
    balance_minor  BIGINT      NOT NULL DEFAULT 0,
    updated_at     TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (account_code, sub_account_id, currency),
    CONSTRAINT chk_non_negative_liability_holds
        CHECK (balance_minor >= 0 OR account_code NOT IN ('2010', '2020', '2030', '2040'))
);

CREATE TABLE journal_entries (
    journal_id      UUID         PRIMARY KEY,
    idempotency_key VARCHAR(128) NOT NULL UNIQUE,
    payment_id      UUID,
    currency        VARCHAR(3)   NOT NULL,
    entry_type      VARCHAR(40)  NOT NULL,
    description     TEXT         NOT NULL,
    posted_at       TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

CREATE TABLE journal_lines (
    line_id        UUID        PRIMARY KEY,
    journal_id     UUID        NOT NULL REFERENCES journal_entries (journal_id),
    account_code   VARCHAR(10) NOT NULL REFERENCES ledger_accounts (account_code),
    sub_account_id VARCHAR(64) NOT NULL DEFAULT 'DEFAULT',
    direction      VARCHAR(6)  NOT NULL CHECK (direction IN ('DEBIT', 'CREDIT')),
    amount_minor   BIGINT      NOT NULL CHECK (amount_minor > 0)
);

CREATE INDEX idx_journal_lines_journal_id ON journal_lines (journal_id);
CREATE INDEX idx_journal_lines_account ON journal_lines (account_code, sub_account_id);

-- ----------------------------------------------------------------------------
-- Trigger 1: Prevent UPDATE or DELETE on posted ledger tables (Append-Only)
-- ----------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION forbid_ledger_mutation()
RETURNS TRIGGER AS $$
BEGIN
    RAISE EXCEPTION 'Ledger tables are append-only; % on % is forbidden', TG_OP, TG_TABLE_NAME;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_journal_entries_immutable
    BEFORE UPDATE OR DELETE ON journal_entries
    FOR EACH ROW EXECUTE FUNCTION forbid_ledger_mutation();

CREATE TRIGGER trg_journal_lines_immutable
    BEFORE UPDATE OR DELETE ON journal_lines
    FOR EACH ROW EXECUTE FUNCTION forbid_ledger_mutation();

-- ----------------------------------------------------------------------------
-- Trigger 2: Enforce SUM(DEBIT) == SUM(CREDIT) and >= 2 lines at COMMIT time
-- ----------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION verify_journal_balanced()
RETURNS TRIGGER AS $$
DECLARE
    line_count INTEGER;
    net_diff   BIGINT;
BEGIN
    SELECT COUNT(*),
           COALESCE(SUM(CASE WHEN direction = 'DEBIT' THEN amount_minor ELSE -amount_minor END), 0)
      INTO line_count, net_diff
      FROM journal_lines
     WHERE journal_id = NEW.journal_id;

    IF line_count < 2 THEN
        RAISE EXCEPTION 'Journal % must have at least 2 lines, found %', NEW.journal_id, line_count;
    END IF;

    IF net_diff <> 0 THEN
        RAISE EXCEPTION 'Journal % is unbalanced (DEBIT - CREDIT = %)', NEW.journal_id, net_diff;
    END IF;

    RETURN NULL;
END;
$$ LANGUAGE plpgsql;

CREATE CONSTRAINT TRIGGER trg_journal_entries_balanced
    AFTER INSERT ON journal_entries
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION verify_journal_balanced();

CREATE CONSTRAINT TRIGGER trg_journal_lines_balanced
    AFTER INSERT ON journal_lines
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION verify_journal_balanced();
