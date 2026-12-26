# SettleSure — Implementation Milestones

1. **Core Ledger (`ledger`)**: Maven multi-module structure, `Money` & `CurrencyConfig` (INR paise + currency exponents), Flyway `V1`, `JdbcClient` double-entry posting, immutability & deferred zero-sum triggers, concurrency overdraft tests. *(Implemented)*
2. **Payment Initiation & Audit (`instruction`, `idempotency`, `audit`)**: Flyway `V2`, `Idempotency-Key` + SHA-256 payload hashing, 6-dimension lifecycle transitions, optimistic locking, immutable audit log. *(Implemented)*
3. **SimRail & Outbox Dispatch (`simrail`, `messaging`, `dispatch`, `rail`)**: Standalone `simrail` simulator (`:8081`), Flyway `V3`, `FOR UPDATE SKIP LOCKED` outbox workers, `@Scheduled` background dispatch, non-transactional HTTP `RestClient`. *(Implemented)*
4. **Evidence, Resolution & Oracle (`evidence`, `resolution`, `investigation`, `settlesure-oracle`)**: Flyway `V4`, HMAC-SHA256 webhook verification, inbox deduplication, contradiction escalation, crash recovery, read-only Oracle verification. *(Implemented)*
5. **Settlement, 3-Way Reconciliation & Maker-Checker (`settlement`, `reconciliation`, `approval`, `monitoring`)**: Flyway `V5`, CSV parsing & validation, 3-way matching, dual-control approvals, Operations Console. *(Implemented)*
6. **Customer Portal, RBAC & Kafka Bridge (`customer`, `security`, `messaging`)**: Flyway `V6`, Spring Security BCrypt RBAC, Customer Banking Portal (`/banking.html`), post-settlement returns (`1020`), ArchUnit boundary tests, optional `@Profile("kafka")` outbox bridge. *(Implemented)*
