# SettleSure — Architecture

## 1. Architectural Style: Modular Monolith

**Decision**: Build the SettleSure Bank Application as a **single Spring Boot deployable (modular monolith)** backed by **one PostgreSQL database**, with **SimRail** running as a separate OS process.

- **Why it is necessary**: Financial correctness requires atomic database transactions across multiple concerns (for example: recording an idempotency key, updating payment lifecycle state, posting a double-entry journal, and inserting an outbox event in a single ACID commit). A modular monolith gives us strict module boundaries in code without the operational overhead, distributed transaction complexity, or RAM consumption of microservices.
- **Alternatives**:
  1. *Microservices per module* (e.g., separate Ledger Service, Dispatch Service, Reconciliation Service).
  2. *Unstructured layered monolith* (controllers calling repositories directly).
- **Trade-offs**:
  - *Pros*: Single JVM (~300–500 MB RAM), ACID transactions across modules, simple debugging, easy refactoring.
  - *Cons*: Disciplined package boundaries must be enforced by convention and ArchUnit tests; all modules scale together.
- **Risks**: Accidental tight coupling between modules (e.g., `reconciliation` directly mutating `ledger` tables). Mitigated via strict module APIs and automated architecture tests.
- **How it will be tested**: ArchUnit tests verifying package dependency rules; Testcontainers integration tests verifying cross-module ACID rollbacks.

*(Classification: **Recommended Design Choice** built on **Established Principle** of ACID local transactions.)*

## 2. Container Architecture

```mermaid
flowchart TB
    subgraph Laptop["Developer Laptop (8 GB RAM Budget)"]
        subgraph BankProc["Process 1: SettleSure Bank App (Java 21 / Spring Boot)"]
            API["REST Controllers & Security"]
            MODS["14 Domain Modules"]
            SCHED["Spring Schedulers (Outbox, Dispatch, Reconciliation)"]
        end
        subgraph RailProc["Process 2: SimRail (Java 21 / Spring Boot)"]
            RAPI["Rail HTTP API & Callback Sender"]
            RTRUTH["Hidden Truth Engine & Fault Injector"]
            RFILES["Settlement & Statement File Generator"]
        end
        PG["PostgreSQL 16 (Native Windows, Schemas: settlesure, simrail)"]
    end

    API --> MODS
    SCHED --> MODS
    MODS -->|"Spring JdbcClient / JdbcTemplate"| PG
    MODS -->|"HTTP/JSON (RestClient)"| RAPI
    RAPI -->|"Async Webhooks"| API
    RTRUTH -->|"Isolated schema"| PG
```

> [!IMPORTANT]
> **Strict Isolation Rule**: Both processes share a native PostgreSQL 16 server locally, but `settlesure` and `simrail` use separate database schemas and separate database credentials. The SettleSure Bank Application (`settlesure_app`) **never** has `SELECT` permission on `simrail` tables, and `simrail_app` has **zero** access to `settlesure` tables.

## 3. Technology Stack Decisions

| Technology | Decision | Why Necessary | Alternatives | Trade-offs / Risks | Verification |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **Java 21** | Primary language | LTS, virtual threads, records, sealed interfaces, pattern matching for state machines. | Java 17, Kotlin | Beginner learning curve on records/sealed types; mitigated by clear examples. | Maven compiler target 21. |
| **Spring Boot 3.x** | Application framework | Industry standard DI, scheduling, HTTP client, transaction management. | Quarkus, Micronaut | Magic annotations can hide transaction boundaries; documented explicitly. | Spring Boot test slice & integration tests. |
| **PostgreSQL 16 (Native)** | Authoritative DB | True ACID, `READ COMMITTED` / `SERIALIZABLE`, `SELECT ... FOR UPDATE`, deferred constraint triggers. Native Windows install avoids Docker RAM overhead during daily dev. | Docker Postgres, H2 | Requires local Postgres setup; Testcontainers (with Docker) will be introduced later for isolated integration tests. | `psql` verification & integration tests. |
| **Flyway** | Schema migrations | Version-controlled, repeatable DDL; prevents schema drift. | Liquibase, Hibernate `ddl-auto` | `ddl-auto=update` is unsafe for financial schemas. | Flyway migration test on empty DB. |
| **Spring `JdbcClient` / `JdbcTemplate`** | Database access (all modules initially) | Explicit SQL, full control over transactions, constraints, and `FOR UPDATE` row locking; ideal for learning SQL and concurrency without ORM magic. | jOOQ, JPA/Hibernate | Manual row mapping; jOOQ or JPA will only be reassessed later if a specific module justifies it. | Integration tests with real PostgreSQL. |
| **Maven** | Build & dependency tool | Deterministic builds, simple multi-module support (`settlesure-bank`, `simrail`, `oracle`). | Gradle | Verbose XML, but very predictable for beginners. | `mvn verify` in CI/local. |
| **No Redis / No Kafka (Phase 1)** | Deferred | Reduces RAM (< 2 GB total) and removes distributed failure modes while learning core consistency. | Kafka + Redis from day 1 | Polling DB outbox has slightly higher latency (e.g., 500ms) than Kafka; acceptable for simulation. | Outbox throughput & latency tests. |

## 4. Key Architectural Invariants

1. **Single Authoritative Source of Truth**: PostgreSQL (`settlesure` schema) is the sole source of truth for bank financial state. In-memory caches must never hold authoritative balances.
2. **No Silent Ledger Mutation**: Posted ledger entries are immutable. Errors are corrected only via compensating journal entries.
3. **No Direct Truth Access**: SettleSure never reads SimRail's hidden state; it only observes HTTP responses, callbacks, status queries, and settlement/statement files.
4. **Transaction-Scoped Side Effects**: External HTTP calls to SimRail must **never** happen inside an open PostgreSQL transaction (holding a DB lock during a 10-second network timeout exhausts the connection pool).
