# SettleSure — Incremental Development Roadmap

Designed for a **third-year IT engineering student** to learn each concept step-by-step while building a working, testable system on an 8 GB RAM laptop.

## Phase 1: Skeleton & Core Ledger (Weeks 1–2)
- **Learn**: Maven multi-module structure, Java 21 records, native PostgreSQL 16 + Flyway, Spring `JdbcClient` / `JdbcTemplate`, Double-Entry Accounting, INR minor units (paise) & currency exponent config.
- **Build**: `ledger` module (`ledger_accounts`, `account_balances`, `journal_entries`, `journal_lines`), immutability & deferred balance triggers, Trial Balance query, JUnit 5 tests against native PostgreSQL.

## Phase 2: Payment Initiation & Idempotency (Weeks 3–4)
- **Learn**: Spring Boot REST controllers, HTTP Idempotency-Key pattern, ACID transactions, pessimistic vs. optimistic locking.
- **Build**: `instruction`, `idempotency`, and `audit` modules; reserve funds (`DR 2010 / CR 2020`); concurrency tests proving no overdrafts.

## Phase 3: SimRail & Transactional Outbox Dispatch (Weeks 5–6)
- **Learn**: Why network calls must stay outside DB transactions, Transactional Outbox pattern, `FOR UPDATE SKIP LOCKED`, Spring `RestClient`.
- **Build**: Standalone `simrail` app (with hidden truth + `HAPPY_PATH`, `PROCESSED_RESPONSE_LOST`, `REQUEST_LOST`), `messaging` (Outbox), `dispatch`, and `rail` modules.

## Phase 4: Evidence Ingestion, Resolution & Recovery (Weeks 7–8)
- **Learn**: Webhook HMAC verification, Inbox deduplication, state machines, crash recovery.
- **Build**: `evidence` and `resolution` modules, status polling with grace windows, startup crash recovery, and the **Independent Test Oracle**.

## Phase 5: Settlement, 3-Way Reconciliation & Maker-Checker (Weeks 9–10)
- **Learn**: Batch file parsing, 3-way reconciliation, dual-control workflows.
- **Build**: `settlement`, `reconciliation`, `investigation`, `approval` (Maker-Checker), and `monitoring` modules.

## Phase 6: Optional Kafka Extension (Post-Core)
- **Learn**: Event streaming vs. DB outbox.
- **Build**: Replace or augment internal outbox polling with Kafka once all core invariants pass.
