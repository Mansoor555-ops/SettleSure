# SettleSure

**Payment Outcome Resolution & Settlement Assurance Platform**

> Educational banking infrastructure simulation built with **Java 21**, **Spring Boot 3.4**, **Spring `JdbcClient`**, **Flyway**, **PostgreSQL 17**, and **ArchUnit**. Not connected to real banking rails and not production-ready.

---

## The Problem SettleSure Solves

A bank initiates an outgoing payment to an external payment rail. The rail processes the payment and moves funds—**but the HTTP response is lost** due to a network timeout or process crash.

From the bank's perspective, the outcome is **unknown**:
- **Blindly retrying** risks a duplicate payment.
- **Assuming failure and refunding** causes an unrecoverable loss if the rail actually processed it.
- **Overwriting a single `status` column** destroys the audit trail.

SettleSure models how core banking and treasury systems handle uncertainty safely using **evidence-based outcome resolution**, an **append-only double-entry ledger**, **3-way CSV reconciliation**, and **Maker-Checker dual control**.

---

## System Architecture

```mermaid
flowchart LR
    UI["Operations Console (HTML/CSS/JS)"] --> BANK["SettleSure Bank (:8080)<br/>14-Module Modular Monolith"]
    CLIENT["Upstream API Client"] -->|"POST /api/v1/payments (Idempotency-Key)"| BANK
    BANK -->|"JdbcClient (settlesure schema)"| PG["PostgreSQL 17"]
    BANK -->|"Outbox HTTP Dispatch / Poll"| SR["SimRail (:8081)<br/>External Rail Simulator"]
    SR -->|"Webhooks (HMAC-SHA256) + CSVs"| BANK
    SR -->|"Isolated schema (simrail)"| PG
    ORACLE["SettleSure Oracle (Test Only)"] -.->|"Read-only (oracle_ro)"| PG
```

### Security & Process Isolation
- **`settlesure` schema (`settlesure_app`)**: Authoritative bank state. Has **zero** `SELECT` privileges on `simrail`.
- **`simrail` schema (`simrail_app`)**: Hidden external rail truth (`rail_transactions`).
- **`oracle_ro`**: Read-only test role used solely by `settlesure-oracle` during verification to prove the bank's ledger matches SimRail's hidden truth.

---

## Core Engineering Highlights

### 1. Append-Only Double-Entry Ledger (`ledger` module)
- **Integer Minor Units**: All amounts stored as `BIGINT` minor units (`INR` paise), paired with a currency-exponent registry (`CurrencyConfig`) so 0-, 2-, and 3-decimal currencies never rely on hardcoded `/ 100`.
- **Database-Enforced Zero-Sum Journals**: A `DEFERRABLE INITIALLY DEFERRED` PostgreSQL constraint trigger (`verify_journal_balanced`) enforces `SUM(DEBIT) == SUM(CREDIT)` and `COUNT(*) >= 2` at `COMMIT` time.
- **Immutability Triggers**: `BEFORE UPDATE OR DELETE` triggers forbid mutations on `journal_entries`, `journal_lines`, and `audit_logs`. Errors are fixed strictly with compensating entries.
- **Deadlock-Free Concurrency**: `JdbcLedgerService` locks `account_balances` rows in deterministic sorted `(account_code, sub_account_id)` order using `SELECT ... FOR UPDATE`, backed by `CHECK (balance_minor >= 0)` on customer deposits and holds.

### 2. Six Independent Payment Lifecycle Dimensions (`instruction` module)
Instead of a single linear `status` enum, every `PaymentInstruction` tracks:
1. `InstructionStatus` (`DRAFT`, `VALIDATED`, `ACCEPTED`, `REJECTED`, `CANCELLED`)
2. `DispatchStatus` (`NOT_DISPATCHED`, `DISPATCH_PENDING`, `DISPATCHED`, `DISPATCH_TIMEOUT`, `DISPATCH_FAILED_RETRYABLE`, `DISPATCH_ABANDONED`)
3. `RailOutcomeStatus` (`UNKNOWN`, `PENDING_AT_RAIL`, `AMBIGUOUS`, `CONFIRMED_SUCCESS`, `CONFIRMED_FAILURE`)
4. `SettlementStatus` (`UNSETTLED`, `INCLUDED_IN_REPORT`, `SETTLED`, `DISCREPANCY`, `CORRECTED`)
5. `ReturnStatus` (`NONE`, `RETURN_INITIATED`, `RETURN_RECEIVED`, `RETURN_SETTLED`, `RETURN_REJECTED`)
6. `InvestigationStatus` (`NONE`, `OPEN`, `AWAITING_EVIDENCE`, `PENDING_APPROVAL`, `RESOLVED`, `CLOSED`)

### 3. Crash-Safe Outbox & Evidence Resolution (`messaging`, `dispatch`, `evidence`, `resolution`)
- **No HTTP Inside DB Transactions**: `PaymentAcceptedEvent` enqueues `outbox_events` in the same ACID commit as the funds hold (`DR 2010 / CR 2020`). Workers claim batches with `FOR UPDATE SKIP LOCKED`, release the DB connection, and then call SimRail.
- **Contradiction Protection**: Duplicate HMAC-signed webhooks are ignored via `inbox_events` + `payment_evidence` uniqueness. Contradictory outcomes (`SUCCEEDED` vs `FAILED`) never trigger automatic refunds—they freeze the payment as `AMBIGUOUS` and open an `InvestigationCase`.

### 4. Three-Way Reconciliation & Maker-Checker (`settlement`, `reconciliation`, `approval`)
- Matches **Internal Ledger** vs. **External Rail Settlement CSV** vs. **Nostro Bank Statement CSV**.
- Malformed, duplicated, or mismatched records never silently alter the ledger; they create explainable breaks and investigation cases.
- Manual overrides require dual control (`CHECK (checker_id IS NULL OR maker_id <> checker_id)` enforced in PostgreSQL).

---

## Maven Modules

| Module | Purpose |
| :--- | :--- |
| `settlesure-bank` | 14-module modular monolith (`instruction`, `idempotency`, `dispatch`, `rail`, `evidence`, `resolution`, `ledger`, `settlement`, `reconciliation`, `investigation`, `approval`, `audit`, `messaging`, `monitoring`) + Operations Console |
| `simrail` | Independent external rail simulator with deterministic fault modes (`PROCESSED_RESPONSE_LOST`, `REQUEST_LOST`, `DELAYED_STATUS_VISIBILITY`, `TEMPORARY_OUTAGE`) |
| `settlesure-oracle` | Read-only test verifier comparing bank ledger state against SimRail's hidden truth |

Module boundaries are enforced automatically by **ArchUnit** (`ModuleBoundaryTest`), ensuring no module imports another module's `.internal` package.

---

## Quickstart (Windows + Native PostgreSQL 17)

### 1. Initialize PostgreSQL Databases, Schemas & Roles
Run as the PostgreSQL superuser (`postgres`):
```bat
"C:\Program Files\PostgreSQL\17\bin\psql.exe" -U postgres -f scripts\db\01_init_databases_and_roles.sql
```

### 2. Run the Full Test Suite (Unit, DB Constraints, Concurrency, ArchUnit, Oracle)
```bat
.\mvnw.cmd test
```

### 3. Run Locally
Start **SimRail** (`:8081`) and **SettleSure Bank** (`:8080`) in two terminals:
```bat
.\mvnw.cmd -pl simrail spring-boot:run
```
```bat
.\mvnw.cmd -pl settlesure-bank spring-boot:run
```
Open **`http://localhost:8080/`** to access the Operations Console.

---

## Architecture Documentation (`/docs`)

- [System Overview](docs/SYSTEM_OVERVIEW.md) | [Architecture](docs/ARCHITECTURE.md) | [Module Boundaries](docs/MODULE_BOUNDARIES.md)
- [Domain Model](docs/DOMAIN_MODEL.md) | [Payment Lifecycle](docs/PAYMENT_LIFECYCLE.md) | [Database Design](docs/DATABASE_DESIGN.md)
- [Ledger Design](docs/LEDGER_DESIGN.md) | [Evidence Resolution](docs/EVIDENCE_RESOLUTION.md) | [SimRail Design](docs/SIMRAIL_DESIGN.md)
- [Reconciliation Design](docs/RECONCILIATION_DESIGN.md) | [Failure & Recovery](docs/FAILURE_AND_RECOVERY.md) | [Security Design](docs/SECURITY_DESIGN.md)
- [Testing Strategy](docs/TESTING_STRATEGY.md) | [Development Roadmap](docs/DEVELOPMENT_ROADMAP.md) | [Glossary](docs/GLOSSARY.md)
