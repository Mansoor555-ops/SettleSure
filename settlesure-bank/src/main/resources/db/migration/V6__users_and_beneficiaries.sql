-- ============================================================================
-- SettleSure V6: Users, Roles & Customer Beneficiaries
-- ============================================================================

CREATE TABLE bank_users (
    username          VARCHAR(64)  PRIMARY KEY,
    password_hash     VARCHAR(128) NOT NULL,
    role              VARCHAR(32)  NOT NULL CHECK (role IN ('CUSTOMER', 'OPERATOR', 'MAKER', 'CHECKER')),
    linked_account_id VARCHAR(64),
    full_name         VARCHAR(100) NOT NULL
);

CREATE TABLE beneficiaries (
    beneficiary_id   UUID         PRIMARY KEY,
    owner_account_id VARCHAR(64)  NOT NULL,
    beneficiary_ref  VARCHAR(128) NOT NULL,
    display_name     VARCHAR(100) NOT NULL,
    bank_name        VARCHAR(100) NOT NULL,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_owner_benef_ref UNIQUE (owner_account_id, beneficiary_ref)
);
