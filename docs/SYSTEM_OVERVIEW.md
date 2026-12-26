# SettleSure — System Overview

> [!NOTE]
> **Classification**: Educational Banking Infrastructure Simulation. SettleSure does **not** connect to real banking rails, process real money, or claim regulatory compliance. It is not production-ready.

## 1. The Core Problem

In modern payment systems, a bank initiates an outgoing payment by sending an instruction over a network to an external payment rail (such as an interbank clearing network, card network, or instant payment scheme).

Networks are unreliable. A critical failure mode occurs when:
1. The bank sends a payment request to the external rail.
2. The external rail **receives and processes** the payment, moving real money.
3. A network timeout, connection reset, or process crash happens **before the bank receives the response**.

From the bank's perspective, the outcome is **unknown**.

### Why Naive Approaches Fail
- **Blindly retrying** creates a **duplicate payment** (the customer is charged twice, or the bank sends money twice).
- **Assuming failure and refunding** creates a **free-money loss** (the rail processed the payment, and the bank also refunded the customer).
- **Assuming success** leaves the customer charged for a payment that may never have reached the rail.
- **Overwriting a single `status` column** destroys the audit trail and hides partial progress (e.g., a payment that was rejected by the rail vs. one that settled and was later returned).

SettleSure solves this by treating **payment outcome resolution** as an evidence-driven state machine backed by an **append-only double-entry ledger**, **three-way reconciliation**, and **maker-checker human investigation** for ambiguous cases.

## 2. System Context

SettleSure consists of three distinct boundaries:
1. **SettleSure Bank Application** (Modular Monolith): The core banking system under study.
2. **SimRail** (Independent External Process): A deterministic external payment rail simulator with hidden internal truth and configurable failure modes.
3. **SettleSure Test Oracle** (Verification Harness): An independent verifier used during testing to compare the bank's financial ledger and decisions against SimRail's hidden truth.

```mermaid
flowchart LR
    OP["Bank Operator / Maker-Checker UI"] -->|"Initiates & investigates payments"| SS["SettleSure Bank Application"]
    CLIENT["Upstream Channel / API Client"] -->|"Submits payment instructions"| SS
    SS -->|"Dispatches payments & queries status (HTTP)"| SR["SimRail (External Rail Simulator)"]
    SR -->|"Sends async callbacks & settlement files"| SS
    SS -->|"Reads/Writes authoritative financial state"| PG["PostgreSQL Database"]
    ORACLE["Independent Test Oracle"] -.->|"Verifies ledger vs hidden truth (Test only)"| SS
    ORACLE -.->|"Reads hidden truth after test run"| SR
```

## 3. Target Audience & Learning Philosophy

SettleSure is designed for a **third-year IT engineering student** learning backend engineering, distributed systems, and financial architecture from first principles.

- **No hidden magic**: Every architectural choice (why PostgreSQL transactions matter, why double-entry accounting prevents silent corruption, why outbox tables exist) is documented with plain-language explanations, alternatives, and trade-offs.
- **Lightweight local footprint**: Runs on a laptop with **8 GB RAM** using Java 21, Spring Boot, Maven, and a single PostgreSQL instance (via Docker or local install).
- **Incremental complexity**: Starts as a clean **modular monolith** without Kafka, Redis, or Kubernetes.

## 4. Epistemic Classification Used Across All Docs

Throughout `/docs`, every claim and design choice is categorized into one of four labels:
- **Established Principle**: Standard computer science or double-entry accounting fact (e.g., `Debits == Credits`, ACID transactions).
- **Recommended Design Choice**: Engineering trade-off chosen for SettleSure (e.g., modular monolith over microservices, jOOQ/JDBC for ledger).
- **Simulation Assumption**: Simplification made because this is an educational simulator (e.g., single currency `INR` initially, HTTP JSON instead of ISO 20022 XML, CSV for settlement/Nostro batch files).
- **Unverified Assumption Requiring Research**: Area where real-world bank implementations vary by jurisdiction or rail scheme (e.g., exact SLA cutoff windows, regulatory reporting schemas).
