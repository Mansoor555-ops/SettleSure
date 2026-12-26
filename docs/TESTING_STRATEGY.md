# SettleSure — Testing Strategy

## 1. Testing Pyramid

1. **Unit Tests (JUnit 5 + Mockito, fast, no DB)**:
   - Double-entry balance validation (`sum(DR) == sum(CR)`).
   - State machine transition guards (e.g., cannot cancel after dispatch).
   - Evidence resolution rules (contradictions, grace window for `NOT_FOUND`).
   - Three-way reconciliation matching algorithms.
2. **Architecture Tests (ArchUnit)**:
   - Enforces module boundaries (`com.settlesure.<mod>.internal` cannot be imported by other modules).
3. **Database & Integration Tests (JUnit 5 + Native PostgreSQL initially, Testcontainers later)**:
   - Phases 1–2 run against a dedicated `settlesure_test` database/schema on your native PostgreSQL 16 installation (zero Docker RAM overhead).
   - Once we reach multi-service integration testing (Phase 3/4), we will introduce **Docker + Testcontainers** (with a dedicated setup walkthrough) for ephemeral, clean-room CI-style runs.
   - Verifies Flyway migrations, `BEFORE UPDATE OR DELETE` immutability triggers, `DEFERRABLE` zero-sum journal triggers, `CHECK` constraints against overdrafts, concurrent `FOR UPDATE` locking, and `FOR UPDATE SKIP LOCKED` outbox workers.
4. **End-to-End Scenario & Oracle Tests**:
   - Spins up `settlesure-bank` + `simrail` (or SimRail test container/process) with deterministic `(Scenario ID, Seed)`.
   - Runs failure scenarios (`PROCESSED_RESPONSE_LOST`, `DUPLICATE_CALLBACKS`, `DELAYED_STATUS_VISIBILITY`, `CORRECTED_SETTLEMENT_FILE`).
   - Runs the **Independent Test Oracle** to assert:
     - Bank ledger net effect matches SimRail hidden truth.
     - Global Trial Balance == `0`.
     - Zero duplicate postings or premature refunds.
