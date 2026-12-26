# SettleSure — Security Design

> **Scope**: Educational banking simulation demonstrating least privilege, dual control, webhook integrity, and immutable auditing.

## 1. Role-Based Access Control (Spring Security + BCrypt)

Users are stored in `settlesure.bank_users` with BCrypt-hashed passwords and distinct roles:
- `CUSTOMER`: Accesses `/api/v1/customer/**` (own account balance, beneficiaries, transfers, CSV statement). Blocked (`403 Forbidden`) from Operations Console endpoints (`/api/v1/ui/**`, `/api/v1/monitoring/**`).
- `OPERATOR`: Accesses Operations Console, reconciliation, and exception handling. Cannot approve Maker-Checker requests.
- `MAKER`: Proposes manual resolutions (`FORCE_REFUND`) via `ApprovalService.propose(...)`.
- `CHECKER`: Approves or rejects pending `approval_requests` (`ROLE_CHECKER` required).

## 2. Maker-Checker Dual Control (`approval` module)

- Sensitive overrides cannot be executed by a single user.
- **Database Invariant**: `CHECK (checker_id IS NULL OR maker_id <> checker_id)` enforced in PostgreSQL alongside service-level validation in `JdbcApprovalService`.

## 3. Webhook Authenticity (HMAC-SHA256)

- Incoming callbacks to `POST /api/v1/webhooks/simrail` are verified against `X-SimRail-Signature` using constant-time `MessageDigest.isEqual(...)` before recording into `inbox_events`.

## 4. Database Schema Least Privilege

- `settlesure_app` owns `settlesure` schema and has **zero** privileges on `simrail`.
- `BEFORE UPDATE OR DELETE` triggers block mutations on `journal_entries`, `journal_lines`, and `audit_logs`.
- `oracle_ro` holds read-only `SELECT` privileges across both schemas strictly for test verification.
