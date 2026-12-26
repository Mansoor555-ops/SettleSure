# SettleSure — Database Design

## 1. Schema Strategy

- **PostgreSQL 16** with **Flyway** migrations (`src/main/resources/db/migration/V1__...sql`).
- Two isolated schemas when sharing a local Postgres instance:
  - `settlesure`: Bank application tables (owned by `settlesure_app` DB user).
  - `simrail`: SimRail simulator tables (owned by `simrail_app` DB user; `settlesure_app` has **zero** privileges).

## 2. Entity Relationship Diagram

```mermaid
erDiagram
    PAYMENT_INSTRUCTIONS ||--o{ DISPATCH_ATTEMPTS : has
    PAYMENT_INSTRUCTIONS ||--o{ PAYMENT_EVIDENCE : collects
    PAYMENT_INSTRUCTIONS ||--o{ RESOLUTION_DECISIONS : produces
    PAYMENT_INSTRUCTIONS ||--o{ JOURNAL_ENTRIES : generates
    PAYMENT_INSTRUCTIONS ||--o{ INVESTIGATION_CASES : triggers
    JOURNAL_ENTRIES ||--|{ JOURNAL_LINES : contains
    LEDGER_ACCOUNTS ||--o{ JOURNAL_LINES : tracks
    SETTLEMENT_BATCHES ||--o{ SETTLEMENT_RECORDS : contains
    RECONCILIATION_RUNS ||--o{ RECONCILIATION_MATCHES : produces
    INVESTIGATION_CASES ||--o{ APPROVAL_REQUESTS : requires

    PAYMENT_INSTRUCTIONS {
        uuid payment_id PK
        varchar client_reference UK
        varchar rail_correlation_key UK
        varchar source_account_id
        bigint amount_minor
        varchar currency
        varchar instruction_status
        varchar dispatch_status
        varchar rail_outcome_status
        varchar settlement_status
        varchar return_status
        varchar investigation_status
        bigint version
        timestamptz created_at
    }
    JOURNAL_ENTRIES {
        uuid journal_id PK
        varchar idempotency_key UK
        uuid payment_id FK
        varchar currency
        varchar entry_type
        varchar description
        timestamptz posted_at
    }
    JOURNAL_LINES {
        uuid line_id PK
        uuid journal_id FK
        varchar account_code FK
        varchar sub_account_id
        varchar direction
        bigint amount_minor
    }
    LEDGER_ACCOUNTS {
        varchar account_code PK
        varchar account_name
        varchar account_type
        varchar normal_balance
    }
    ACCOUNT_BALANCES {
        varchar account_code PK
        varchar sub_account_id PK
        varchar currency PK
        bigint balance_minor
        timestamptz updated_at
    }
```

## 3. Critical Constraints & Indexes

1. **Idempotency Uniqueness**:
   - `idempotency_keys (scope, idempotency_key)` has a `UNIQUE` constraint.
   - `journal_entries (idempotency_key)` has a `UNIQUE` constraint so the same financial event can **never** be posted twice.
2. **Positive Monetary Amounts & Single-Currency Journals**:
   - `CHECK (amount_minor > 0)` on `payment_instructions` and `journal_lines`.
   - `CHECK (direction IN ('DEBIT', 'CREDIT'))` on `journal_lines`.
   - `currency VARCHAR(3) NOT NULL` lives on `journal_entries` so all lines of a journal entry share one currency by schema design.
3. **Database-Enforced Double-Entry Balance (`DEFERRABLE` Constraint Trigger)**:
   - Row-level `CHECK` constraints cannot sum across multiple rows. Therefore, a `CONSTRAINT TRIGGER ... DEFERRABLE INITIALLY DEFERRED` on `journal_lines` (firing at `COMMIT`) verifies `SUM(DEBIT amount_minor) = SUM(CREDIT amount_minor)` and `COUNT(*) >= 2` for every `journal_id` modified in the transaction.
4. **No Negative Customer / Hold Balances**:
   - `account_balances` includes `CHECK (balance_minor >= 0 OR account_code NOT IN ('2010', '2020', '2030', '2040'))` so PostgreSQL itself rejects any overdraft on customer deposits or hold accounts.
5. **Append-Only Ledger Protection**:
   - No `UPDATE` or `DELETE` queries in application code on `journal_entries`, `journal_lines`, or `audit_logs`.
   - Reinforced by a PostgreSQL trigger (`BEFORE UPDATE OR DELETE`) that raises an exception on `journal_entries` and `journal_lines`.
6. **Evidence Deduplication**:
   - `payment_evidence (source, external_ref, payload_hash)` has a `UNIQUE` constraint to safely ignore duplicate webhooks or re-imported files.
7. **Outbox Polling Index**:
   - Partial index on `outbox_events (next_attempt_at) WHERE status = 'PENDING'` for fast, low-overhead polling without scanning processed rows.

## 4. Concurrency & Locking Rules

- **Payment Instruction Updates**: Optimistic locking via `WHERE payment_id = ? AND version = ?`.
- **Customer Balance Check**: When reserving funds from `2010 CUSTOMER_DEPOSITS`, acquire a pessimistic row lock on the customer's account row (`SELECT ... FROM account_balances WHERE account_id = ? FOR UPDATE`) so two concurrent payments cannot both pass a balance check and overdraft the account.
- **Outbox Workers**: Use `SELECT ... FOR UPDATE SKIP LOCKED` so multiple worker threads never pick up the same outbox event.
