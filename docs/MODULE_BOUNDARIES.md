# SettleSure — Module Boundaries

## 1. The 14 Core Modules

All bank modules live inside a single Maven module (`settlesure-bank`) under `com.settlesure.<module>`. Modules communicate through **well-defined Java service interfaces** and **domain events** (via the internal Outbox/Spring events), **never** by directly querying another module's private database tables.

```mermaid
flowchart TD
    INST["1. instruction"] --> IDEM["2. idempotency"]
    INST --> AUD["12. audit"]
    INST --> LED["7. ledger"]
    INST --> DISP["3. dispatch"]
    DISP --> RAIL["4. rail (SimRail Client)"]
    DISP --> MSG["13. messaging (Outbox/Inbox)"]
    EVID["5. evidence"] --> MSG
    EVID --> RES["6. resolution"]
    RES --> LED
    RES --> INV["10. investigation"]
    RES --> AUD
    SETT["8. settlement"] --> RECON["9. reconciliation"]
    RECON --> LED
    RECON --> INV
    INV --> APP["11. approval (Maker-Checker)"]
    APP --> LED
    APP --> AUD
    MON["14. monitoring"] -.->|"Observes metrics/health"| INST
    MON -.->|"Observes metrics/health"| DISP
    MON -.->|"Observes metrics/health"| RECON
```

## 2. Module Responsibilities & Ownership

| # | Module (`com.settlesure.*`) | Owns Tables | Responsibilities | Does NOT Do |
| :--- | :--- | :--- | :--- | :--- |
| 1 | `instruction` | `payment_instructions` | Validates incoming requests, manages `InstructionStatus`, triggers initial funds hold. | Does not call SimRail; does not compute balances. |
| 2 | `idempotency` | `idempotency_keys` | Deduplicates API requests and internal commands by key + payload hash. | Does not contain business payment rules. |
| 3 | `dispatch` | `dispatch_attempts` | Schedules and executes dispatch attempts, enforces timeouts and safe retry rules. | Does not decide final financial outcome alone. |
| 4 | `rail` | *(none — stateless ACL)* | Anti-Corruption Layer (ACL) translating domain requests to SimRail HTTP JSON DTOs. | Does not hold state or retry loops. |
| 5 | `evidence` | `payment_evidence` | Ingests callbacks, poll responses, and file-derived facts; normalizes & deduplicates raw evidence. | Does not interpret conflicting evidence. |
| 6 | `resolution` | `resolution_decisions` | Evaluates accumulated evidence, detects contradictions, transitions `RailOutcomeStatus`. | Does not directly edit ledger tables (calls `ledger` API). |
| 7 | `ledger` | `ledger_accounts`, `account_balances`, `journal_entries`, `journal_lines` | Enforces double-entry accounting, balance checks, append-only posting, compensating entries. | Does not know about HTTP, SimRail, or UI workflows. |
| 8 | `settlement` | `settlement_batches`, `settlement_records`, `nostro_statements` | Imports external rail settlement reports and Nostro bank statements; tracks `SettlementStatus`. | Does not post ledger entries without reconciliation/rules. |
| 9 | `reconciliation` | `reconciliation_runs`, `reconciliation_matches` | Performs 3-way matching (Ledger vs. Rail Report vs. Nostro Statement); flags breaks. | Never silently alters ledger to force a match. |
| 10 | `investigation` | `investigation_cases`, `case_notes` | Manages exception cases for ambiguous outcomes, aged holds, and reconciliation breaks. | Cannot execute financial overrides without `approval`. |
| 11 | `approval` | `approval_requests` | Enforces Maker-Checker dual control for manual resolutions, write-offs, and forced refunds. | Does not allow `maker_id == checker_id`. |
| 12 | `audit` | `audit_logs` | Append-only record of who did what, when, and why (before/after state, correlation IDs). | Never updated or deleted. |
| 13 | `messaging` | `outbox_events`, `inbox_events` | Reliable transactional outbox publishing and idempotent inbox consumption. | Does not contain payment domain logic. |
| 14 | `monitoring` | *(views / metrics)* | Exposes health, unresolved payment counts, stuck outbox alerts, reconciliation break metrics. | Does not mutate business state. |

## 3. Enforcing Boundaries in Java

To keep a modular monolith from turning into a "big ball of mud":
1. **Package visibility**: Only `<module>.api` (interfaces, commands, DTOs, events) is `public`. Internal entities, repositories, and implementations live in `<module>.internal` and are package-private or checked by ArchUnit.
2. **Cross-module foreign keys vs. IDs**: Within the same PostgreSQL database, modules may reference `payment_id` as a `UUID` column, but cross-module writes must go through the owning module's `@Service` API, never via another module's repository.
3. **ArchUnit Test**: Every `mvn test` run executes `ModuleBoundaryTest` to fail the build if `internal` packages are imported across module boundaries.
