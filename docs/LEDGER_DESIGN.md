# SettleSure — Double-Entry Financial Ledger Design

## 1. Accounting Principles (Established Principles)

1. **Double-Entry Rule**: Every `JournalEntry` has 2 or more `JournalLine` rows where `SUM(DEBIT amount_minor) == SUM(CREDIT amount_minor)`.
2. **Append-Only Immutability**: Posted `journal_entries` and `journal_lines` are **never** updated or deleted. Errors are fixed by posting a new **compensating entry** (reversal or adjustment) referencing the original `journal_id`.
3. **Independent Balance Reconstruction**: The authoritative balance of any account is always equal to the sum of its `journal_lines`. Any cached `account_balances` projection (used for fast `FOR UPDATE` balance checks) must match the reconstructed sum 100%.

## 2. Chart of Accounts

| Code | Account Name | Type | Normal Balance | Financial Meaning |
| :--- | :--- | :--- | :--- | :--- |
| `1010` | `SETTLEMENT_NOSTRO_BANK` | Asset | Debit | Cash held by SettleSure Bank at the external settlement bank. |
| `1020` | `RAIL_CLEARING_RECEIVABLE` | Asset | Debit | Funds owed to the bank by the rail (e.g., confirmed returns awaiting Nostro credit). |
| `1030` | `SUSPENSE_ASSET` | Asset | Debit | Unresolved debit discrepancies (e.g., Nostro debited more than expected) under investigation. |
| `2010` | `CUSTOMER_DEPOSITS` | Liability | Credit | Demand deposits owed to customers (tracked per `sub_account_id`). |
| `2020` | `OUTGOING_PAYMENT_HOLD` | Liability | Credit | Funds debited from customer and held in-flight awaiting rail outcome. |
| `2030` | `SETTLEMENT_PAYABLE_TO_RAIL` | Liability | Credit | Confirmed obligation owed to the rail after `CONFIRMED_SUCCESS`, cleared upon Nostro settlement. |
| `2040` | `SUSPENSE_LIABILITY` | Liability | Credit | Aged unresolved payments or unallocated settlement credits under investigation. |
| `4010` | `PAYMENT_FEE_INCOME` | Revenue | Credit | *(Optional simulation extension)* Fee income earned on payments. |
| `5010` | `OPERATIONAL_LOSS_EXPENSE` | Expense | Debit | Confirmed operational write-offs approved via Maker-Checker. |

## 3. Standard Posting Scenarios (Example: `10000` paise = ₹100.00 INR)

| Event | Debit Account | Credit Account | Effect |
| :--- | :--- | :--- | :--- |
| **1. Instruction Accepted** | `2010 CUSTOMER_DEPOSITS` | `2020 OUTGOING_PAYMENT_HOLD` | Customer balance decreases; funds held in-flight. |
| **2. Outcome: CONFIRMED_SUCCESS** | `2020 OUTGOING_PAYMENT_HOLD` | `2030 SETTLEMENT_PAYABLE_TO_RAIL` | Hold converts to confirmed settlement liability. |
| **3. Nostro Settlement Confirmed** | `2030 SETTLEMENT_PAYABLE_TO_RAIL` | `1010 SETTLEMENT_NOSTRO_BANK` | Liability cleared; Nostro cash reduced. |
| **4. Outcome: CONFIRMED_FAILURE** | `2020 OUTGOING_PAYMENT_HOLD` | `2010 CUSTOMER_DEPOSITS` | Compensating entry returns funds to customer. |
| **5. Aged Unknown -> Suspense** | `2020 OUTGOING_PAYMENT_HOLD` | `2040 SUSPENSE_LIABILITY` | Isolates aged unresolved exposure from active holds. |
| **6. Suspense -> CONFIRMED_SUCCESS** | `2040 SUSPENSE_LIABILITY` | `2030 SETTLEMENT_PAYABLE_TO_RAIL` | Clears suspense into settlement payable (never re-debits `2020`). |
| **7. Suspense -> CONFIRMED_FAILURE (Maker-Checker)** | `2040 SUSPENSE_LIABILITY` | `2010 CUSTOMER_DEPOSITS` | Clears suspense and refunds customer after dual-control approval. |
| **8. Return Received (Pre-Nostro)** | `1020 RAIL_CLEARING_RECEIVABLE` | `2010 CUSTOMER_DEPOSITS` | Rail confirms return; receivable recorded and customer credited. |
| **9. Return Settled (Nostro Credit)** | `1010 SETTLEMENT_NOSTRO_BANK` | `1020 RAIL_CLEARING_RECEIVABLE` | Nostro cash increases; clearing receivable closed. |
| **10. Operational Loss Write-Off (Maker-Checker)** | `5010 OPERATIONAL_LOSS_EXPENSE` | `1030 SUSPENSE_ASSET` | Recognizes confirmed unrecoverable debit discrepancy. |

## 4. Ledger Posting Flow

```mermaid
sequenceDiagram
    participant Caller as Instruction / Resolution / Settlement
    participant L as LedgerService (JdbcClient)
    participant DB as PostgreSQL

    Caller->>L: postJournal(idempotencyKey, currency, lines)
    L->>L: Validate lines.size() >= 2, all amountMinor > 0, sum(DR) == sum(CR)
    L->>DB: INSERT INTO journal_entries (idempotency_key, ...) ON CONFLICT DO NOTHING
    alt Already Exists (Duplicate Call)
        DB-->>L: 0 rows inserted
        L-->>Caller: Return existing journalId (Idempotent!)
    else New Journal
        DB-->>L: 1 row inserted
        L->>DB: UPDATE account_balances FOR UPDATE (if customer debit, check balance >= amount)
        L->>DB: INSERT INTO journal_lines (...)
        L-->>Caller: Return new journalId
    end
```

## 5. Ledger Invariants

1. **Zero-Sum Journal**: No `JournalEntry` can commit unless `SUM(DEBIT) == SUM(CREDIT)` for every currency.
2. **Idempotent Posting**: Calling `postJournal` twice with the same `idempotencyKey` posts **at most once**.
3. **No Negative Customer Deposits**: `2010 CUSTOMER_DEPOSITS` (per `sub_account_id`) must never drop below `0` minor units.
4. **Trial Balance = 0**: Across the entire ledger, `SUM(all DEBIT lines) - SUM(all CREDIT lines) == 0` at all times.
