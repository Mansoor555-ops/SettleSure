# SettleSure — System Overview

> **Scope**: Educational banking infrastructure simulation. SettleSure does not connect to real banking rails, process real funds, or claim regulatory compliance.

## 1. The Core Problem

In payment systems, a bank initiates an outgoing payment by sending an instruction over a network to an external payment rail. A critical failure mode occurs when:
1. The bank sends a payment request to the external rail.
2. The external rail **receives and processes** the payment.
3. A network timeout, connection reset, or process crash happens **before the bank receives the response**.

From the bank's perspective, the outcome is **`UNKNOWN`**:
- **Blindly retrying** creates a duplicate payment.
- **Assuming failure and refunding** causes an unrecoverable loss if the rail processed the payment.
- **Overwriting a single `status` column** destroys the audit trail.

SettleSure models **payment outcome resolution** as an evidence-driven state machine backed by an **append-only double-entry ledger**, **three-way CSV reconciliation**, and **Maker-Checker** dual-control approvals.

## 2. System Context

SettleSure consists of three isolated boundaries:
1. **SettleSure Bank Application (`settlesure-bank`, `:8080`)**: 14-module Spring Boot modular monolith, Operations Console, and Customer Banking Portal.
2. **SimRail (`simrail`, `:8081`)**: Independent external payment rail simulator with hidden internal truth and deterministic fault injection.
3. **SettleSure Test Oracle (`settlesure-oracle`)**: Read-only verification harness comparing the bank's financial ledger against SimRail's hidden truth.

```mermaid
flowchart LR
    OP["Bank Operator / Maker-Checker Console"] -->|"Manages exceptions & reconciliation"| SS["SettleSure Bank Application"]
    CLIENT["Customer Portal / API Client"] -->|"Submits payment instructions"| SS
    SS -->|"Dispatches payments & polls status (HTTP)"| SR["SimRail (External Rail Simulator)"]
    SR -->|"Async HMAC webhooks & CSV settlement files"| SS
    SS -->|"JdbcClient (settlesure schema)"| PG["PostgreSQL 17"]
    ORACLE["Independent Test Oracle"] -.->|"Read-only (oracle_ro)"| PG
```
