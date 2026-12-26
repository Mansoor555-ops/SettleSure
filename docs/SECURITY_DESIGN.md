# SettleSure — Security Design

> [!NOTE]
> SettleSure is an **educational simulation**, not a production banking system. Security controls are designed to teach core banking security principles (least privilege, dual control, integrity, and auditability) without overcomplicating the local dev setup.

## 1. Core Security Principles

1. **Maker-Checker Dual Control (`approval` module)**:
   - Sensitive operations—manual outcome override (`AMBIGUOUS -> CONFIRMED_SUCCESS/FAILURE`), forced refund, operational loss write-off, or manual suspense clearance—cannot be executed by a single operator.
   - **Maker** submits an `ApprovalRequest` with a justification note.
   - **Checker** (a different user) reviews the evidence and approves or rejects.
   - **Database Invariant**: `CHECK (maker_id <> checker_id)` enforced at both service and PostgreSQL level.
2. **Webhook Authenticity (HMAC-SHA256)**:
   - SimRail signs async webhook callbacks using a shared HMAC-SHA256 secret (`X-SimRail-Signature`).
   - SettleSure verifies the signature before persisting to `inbox_events`, preventing spoofed callbacks.
3. **Database Schema Least Privilege**:
   - `settlesure_app` DB role has read/write access **only** to `settlesure` schema, and **no** `UPDATE`/`DELETE` on `journal_entries`, `journal_lines`, or `audit_logs` (enforced by privileges/triggers).
   - `settlesure_app` has **zero** access to `simrail` schema.
4. **Immutable Audit Trail (`audit` module)**:
   - Every API call, state transition, Maker-Checker decision, and reconciliation override writes an append-only `audit_logs` row with `actor_id`, `action`, `correlation_id`, `before_state`, and `after_state`.
5. **Local Auth Simplicity**:
   - Phase 1 uses Spring Security with simple role-based users (`ROLE_OPERATOR`, `ROLE_MAKER`, `ROLE_CHECKER`, `ROLE_AUDITOR`) via HTTP Basic or dev JWT, keeping setup lightweight.
