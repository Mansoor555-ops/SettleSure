<div align="center">

# SettleSure

**Payment Outcome Resolution & Settlement Assurance Platform**

![Java](https://img.shields.io/badge/Java-21-007396?style=flat-square&logo=openjdk&logoColor=white)
![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.4.3-6DB33F?style=flat-square&logo=springboot&logoColor=white)
![PostgreSQL](https://img.shields.io/badge/PostgreSQL-17-336791?style=flat-square&logo=postgresql&logoColor=white)
![Flyway](https://img.shields.io/badge/Flyway-Migrations-CC0200?style=flat-square)
![ArchUnit](https://img.shields.io/badge/ArchUnit-Enforced-111827?style=flat-square)

*An educational core-banking simulation modeling how financial backends resolve uncertain payment outcomes without duplicating debits, issuing premature refunds, or corrupting the ledger.*

[The Problem](#the-problem-processed_response_lost) &middot; [Architecture](#system-architecture) &middot; [Ledger & Invariants](#double-entry-ledger--database-invariants) &middot; [Quickstart](#quickstart) &middot; [Docs](/docs)

</div>

---

## The Problem: `PROCESSED_RESPONSE_LOST`

When a bank sends an outgoing payment to an external payment rail, the rail may **process the payment and move money**, while a network timeout or process crash drops the HTTP response before the bank receives it.

From the bank's perspective, the outcome is **`UNKNOWN`**:
- **Blindly retrying** risks charging and paying twice.
- **Assuming failure and refunding** creates a direct financial loss if the rail actually succeeded.
- **Overwriting a single `status` column** destroys the audit trail.

```mermaid
sequenceDiagram
    autonumber
    participant C as Upstream Client
    participant B as SettleSure Bank (:8080)
    participant DB as PostgreSQL (settlesure)
    participant SR as SimRail (:8081)

    C->>B: POST /api/v1/payments (Idempotency-Key)
    B->>DB: TX: Hold funds (DR 2010 / CR 2020) + OutboxEvent
    B-->>C: 202 Accepted (ACCEPTED / UNKNOWN)

    Note over B,SR: HTTP call runs strictly OUTSIDE any DB transaction
    B->>SR: POST /simrail/v1/payments (railCorrelationKey)
    SR->>SR: Hidden truth = SUCCEEDED
    SR--xB: 504 Timeout (Response Lost!)

    B->>DB: Dispatch = DISPATCH_TIMEOUT, RailOutcome = UNKNOWN
    Note over B: No premature refund! Schedule recovery poll.

    B->>SR: GET /simrail/v1/payments/{railCorrelationKey}
    SR-->>B: 200 OK (SUCCEEDED)
    B->>DB: RailOutcome = CONFIRMED_SUCCESS (DR 2020 / CR 2030)
```

---

## System Architecture

SettleSure is split into three isolated Maven modules with strict PostgreSQL role boundaries:

```mermaid
flowchart LR
    UI["Operations Console (:8080)"] --> BANK["settlesure-bank<br/>14-Module Modular Monolith"]
    BANK -->|"settlesure_app role"| PG_SS[("PostgreSQL<br/>settlesure schema")]
    BANK <-->|"HTTP/JSON + CSV"| SR["simrail (:8081)<br/>External Rail Simulator"]
    SR -->|"simrail_app role"| PG_SR[("PostgreSQL<br/>simrail schema")]
    ORACLE["settlesure-oracle<br/>Test Verifier"] -.->|"oracle_ro (Read-Only)"| PG_SS
    ORACLE -.->|"oracle_ro (Read-Only)"| PG_SR
```

- **`settlesure-bank`** (`settlesure_app`): Owns `settlesure` schema. Has **zero** `SELECT` privileges on `simrail` (enforced by PostgreSQL permissions).
- **`simrail`** (`simrail_app`): Standalone external rail simulator maintaining hidden internal truth (`rail_transactions`) and deterministic fault injection (`HAPPY_PATH`, `PROCESSED_RESPONSE_LOST`, `REQUEST_LOST`, `RECEIVED_NOT_PROCESSED`, `DELAYED_STATUS_VISIBILITY`, `TEMPORARY_OUTAGE`).
- **`settlesure-oracle`** (`oracle_ro`): Read-only verification harness that cross-checks the bank's posted ledger against SimRail's hidden truth.

---

## Double-Entry Ledger & Database Invariants

All monetary values use integer minor units (`BIGINT`, e.g., INR paise) paired with a currency-exponent registry (`CurrencyConfig`)—zero floating-point arithmetic.

### Chart of Accounts

| Code | Account | Type | Normal Balance | Role |
| :--- | :--- | :--- | :--- | :--- |
| `1010` | `SETTLEMENT_NOSTRO_BANK` | Asset | Debit | Cash held at the external settlement bank |
| `1020` | `RAIL_CLEARING_RECEIVABLE` | Asset | Debit | Confirmed returns awaiting Nostro credit |
| `1030` | `SUSPENSE_ASSET` | Asset | Debit | Unresolved debit discrepancies |
| `2010` | `CUSTOMER_DEPOSITS` | Liability | Credit | Demand deposits owed to customers (per `sub_account_id`) |
| `2020` | `OUTGOING_PAYMENT_HOLD` | Liability | Credit | In-flight funds reserved pending rail outcome |
| `2030` | `SETTLEMENT_PAYABLE_TO_RAIL` | Liability | Credit | Confirmed obligation owed to the rail until Nostro settles |
| `2040` | `SUSPENSE_LIABILITY` | Liability | Credit | Aged unresolved holds / unallocated credits |
| `4010` | `PAYMENT_FEE_INCOME` | Revenue | Credit | Payment fee income |
| `5010` | `OPERATIONAL_LOSS_EXPENSE` | Expense | Debit | Maker-Checker approved operational write-offs |

### Enforced PostgreSQL Guarantees (`V1__ledger_schema.sql`)

1. **Commit-Time Zero-Sum Trigger**: Row-level `CHECK` constraints cannot sum across multiple `journal_lines`. PostgreSQL enforces `SUM(DEBIT) == SUM(CREDIT)` and `COUNT(*) >= 2` at `COMMIT` via a deferred constraint trigger:
   ```sql
   CREATE CONSTRAINT TRIGGER trg_journal_lines_balanced
       AFTER INSERT ON journal_lines
       DEFERRABLE INITIALLY DEFERRED
       FOR EACH ROW EXECUTE FUNCTION verify_journal_balanced();
   ```
2. **Append-Only Immutability**: `BEFORE UPDATE OR DELETE` triggers block mutations on `journal_entries`, `journal_lines`, and `audit_logs`. Errors are corrected strictly with compensating entries.
3. **Deadlock-Free Concurrency**: `JdbcLedgerService` locks `account_balances` rows in deterministic sorted `(account_code, sub_account_id)` order using `SELECT ... FOR UPDATE`, backed by `CHECK (balance_minor >= 0)` on `2010`–`2040`.
4. **Non-Blocking Outbox**: Outbox workers claim pending dispatches with `FOR UPDATE SKIP LOCKED`, commit the claim, and execute HTTP calls outside any database transaction.

---

## Six Independent Payment Lifecycle Dimensions

Instead of a single `status` enum, `payment_instructions` tracks six orthogonal dimensions guarded by optimistic locking (`version`):

| Dimension | States |
| :--- | :--- |
| **Instruction** | `DRAFT` &rarr; `VALIDATED` &rarr; `ACCEPTED` / `REJECTED` / `CANCELLED` |
| **Dispatch** | `NOT_DISPATCHED` &rarr; `DISPATCH_PENDING` &rarr; `DISPATCHED` / `DISPATCH_TIMEOUT` / `DISPATCH_FAILED_RETRYABLE` / `DISPATCH_ABANDONED` |
| **Rail Outcome** | `UNKNOWN` / `PENDING_AT_RAIL` / `AMBIGUOUS` / `CONFIRMED_SUCCESS` / `CONFIRMED_FAILURE` |
| **Settlement** | `UNSETTLED` &rarr; `INCLUDED_IN_REPORT` &rarr; `SETTLED` / `DISCREPANCY` / `CORRECTED` |
| **Return** | `NONE` &rarr; `RETURN_INITIATED` &rarr; `RETURN_RECEIVED` &rarr; `RETURN_SETTLED` / `RETURN_REJECTED` |
| **Investigation** | `NONE` &rarr; `OPEN` &rarr; `AWAITING_EVIDENCE` &rarr; `PENDING_APPROVAL` &rarr; `RESOLVED` &rarr; `CLOSED` |

---

## Modular Monolith Structure (14 Modules)

Module boundaries are verified automatically on every build by **ArchUnit** (`ModuleBoundaryTest`)—no module may import another module's `.internal` package.

| Module | Responsibility |
| :--- | :--- |
| `instruction` | Payment validation, 6-dimension state transitions, pre-dispatch cancellation |
| `idempotency` | Request deduplication by `(scope, idempotency_key)` + SHA-256 payload hash |
| `messaging` | Transactional Outbox (`FOR UPDATE SKIP LOCKED`), Inbox, optional `@Profile("kafka")` bridge |
| `dispatch` & `rail` | Outbound dispatch tracking + `RestClient` anti-corruption layer to SimRail |
| `evidence` & `resolution` | HMAC-SHA256 webhook verification, evidence deduplication, contradiction escalation |
| `ledger` | Double-entry posting, balance reconstruction, trial balance verification |
| `settlement` & `reconciliation` | CSV ingestion (rail reports + Nostro statements) and 3-way matching |
| `investigation` & `approval` | Exception cases + Maker-Checker dual control (`CHECK (checker_id <> maker_id)`) |
| `audit` & `monitoring` | Immutable audit log, operational metrics, and Treasury Operations Console |

---

## Quickstart

### Option 1: Docker Compose (Fastest — Zero Local Setup)
Clone the repository and start PostgreSQL 17, SimRail (`:8081`), and SettleSure Bank (`:8080`) with one command:
```bash
git clone https://github.com/Mansoor555-ops/SettleSure.git
cd SettleSure
docker compose up --build
```
Then open:
- **Operations Console**: `http://localhost:8080/` (operator switcher for `op_vikram`, `maker_alice`, `checker_bob`)
- **Customer Banking Portal**: `http://localhost:8080/banking.html` (login: `cust_rahul` / `password`)

---

### Option 2: Native Windows + PostgreSQL 17

#### Prerequisites
- **Java 21+** (Maven Wrapper `mvnw.cmd` is included—no global Maven install required)
- **PostgreSQL 16 or 17** running locally on port `5432`

#### 1. Initialize Databases, Schemas & Roles
Run as the PostgreSQL superuser (`postgres`):
```bat
"C:\Program Files\PostgreSQL\17\bin\psql.exe" -U postgres -f scripts\db\01_init_databases_and_roles.sql
```

#### 2. Run the Full Verification Suite
Executes unit tests, Flyway migrations, PostgreSQL trigger & concurrency tests, ArchUnit boundary checks, SimRail tests, and the Read-Only Oracle:
```bat
.\mvnw.cmd test
```

#### 3. Launch Both Processes & Operations Console
Start **SimRail** (`:8081`) and **SettleSure Bank** (`:8080`) in two terminals:
```bat
.\mvnw.cmd -pl simrail spring-boot:run
```
```bat
.\mvnw.cmd -pl settlesure-bank spring-boot:run
```
Open **`http://localhost:8080/`** in your browser.

---

## Architecture Documentation

All 15 architecture & design specifications live in [`/docs`](docs):

- [System Overview](docs/SYSTEM_OVERVIEW.md) &middot; [Architecture](docs/ARCHITECTURE.md) &middot; [Module Boundaries](docs/MODULE_BOUNDARIES.md)
- [Domain Model](docs/DOMAIN_MODEL.md) &middot; [Payment Lifecycle](docs/PAYMENT_LIFECYCLE.md) &middot; [Database Design](docs/DATABASE_DESIGN.md)
- [Ledger Design](docs/LEDGER_DESIGN.md) &middot; [Evidence Resolution](docs/EVIDENCE_RESOLUTION.md) &middot; [SimRail Design](docs/SIMRAIL_DESIGN.md)
- [Reconciliation Design](docs/RECONCILIATION_DESIGN.md) &middot; [Failure & Recovery](docs/FAILURE_AND_RECOVERY.md) &middot; [Security Design](docs/SECURITY_DESIGN.md)
- [Testing Strategy](docs/TESTING_STRATEGY.md) &middot; [Development Roadmap](docs/DEVELOPMENT_ROADMAP.md) &middot; [Glossary](docs/GLOSSARY.md)

---

> **Disclaimer**: SettleSure is an educational simulation built for learning distributed systems, SQL concurrency, and double-entry financial accounting. It does not connect to real payment rails, process real funds, or claim regulatory compliance.
