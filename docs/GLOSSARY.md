# SettleSure — Glossary

- **Ambiguous Outcome (`AMBIGUOUS`)**: A state where SettleSure has received contradictory evidence about a payment (e.g., one source says `SUCCEEDED`, another says `FAILED`), requiring human investigation.
- **Compensating Entry**: A new append-only journal entry posted to reverse or adjust a previous journal entry without mutating history.
- **Double-Entry Accounting**: An accounting system where every transaction posts equal debits and credits (`SUM(DEBIT) == SUM(CREDIT)`).
- **Idempotency Key**: A unique client or system-generated key ensuring that retrying an operation produces the exact same result without duplicating side effects.
- **Independent Test Oracle**: A test-only verifier that compares SettleSure's ledger and payment states against SimRail's hidden truth.
- **Maker-Checker**: A dual-control security pattern requiring one user (Maker) to propose a sensitive action and a second user (Checker) to approve it.
- **Minor Currency Units**: Integer representation of money in its smallest unit (e.g., paise for INR: `100` = `₹1.00`) to avoid floating-point rounding errors.
- **Nostro Account**: A bank's own cash account held at another bank (the settlement/clearing bank) used to settle interbank obligations.
- **Outbox Pattern**: Storing outgoing events in a database table within the same ACID transaction as business state changes, then publishing them asynchronously.
- **Rail Correlation Key**: A unique identifier sent to SimRail so requests, callbacks, status polls, and settlement records can be correlated.
- **SimRail**: SettleSure's independent external payment rail simulator with hidden internal truth and deterministic fault injection.
- **Suspense Account**: A temporary holding account (`1030 SUSPENSE_ASSET` or `2040 SUSPENSE_LIABILITY`) used to isolate unresolved discrepancies until investigated.
- **Three-Way Reconciliation**: Matching internal ledger records, external rail settlement reports, and Nostro bank statements.
