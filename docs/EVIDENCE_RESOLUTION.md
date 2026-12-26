# SettleSure — Evidence Ingestion & Outcome Resolution Engine

## 1. The Core Problem

When a payment's `DispatchStatus` becomes `DISPATCH_TIMEOUT` (or `PENDING_AT_RAIL`), SettleSure may receive multiple pieces of evidence over time:
1. **Sync HTTP Response** (if received before timeout).
2. **Async Webhook Callback** from SimRail (may arrive out-of-order or duplicated).
3. **Active Status Poll** (`GET /simrail/payments/{railCorrelationKey}`) scheduled after timeout.
4. **Settlement File Record** imported later in the day.

These sources can be **delayed**, **duplicated**, **incomplete**, or **contradictory** (e.g., a callback says `FAILED` while a status poll says `SUCCEEDED`).

## 2. Evidence Normalization & Deduplication (`evidence` module)

Every external observation is first persisted in `payment_evidence` as an immutable fact:
- `source`: `SYNC_RESPONSE`, `WEBHOOK_CALLBACK`, `STATUS_POLL`, `SETTLEMENT_FILE`, `MANUAL_OVERRIDE`
- `external_ref`: SimRail's event/trace ID
- `claimed_outcome`: `SUCCEEDED`, `FAILED`, `PENDING`, `NOT_FOUND`, `UNKNOWN`
- `payload_hash`: SHA-256 of canonical payload
- **Deduplication**: `UNIQUE (source, external_ref, payload_hash)` ensures duplicate webhooks or re-imported files are acknowledged `200 OK` without re-triggering resolution.

## 3. Resolution Engine (`resolution` module)

```mermaid
flowchart TD
    E["New Validated Evidence"] --> LOAD["Load Payment + All Prior Evidence"]
    LOAD --> CHECK{"Consistent with prior evidence?"}
    CHECK -->|"Yes & Terminal (SUCCEEDED)"| SUCC["Set RailOutcome = CONFIRMED_SUCCESS & Post Ledger"]
    CHECK -->|"Yes & Terminal (FAILED / NOT_FOUND after grace window)"| FAIL["Set RailOutcome = CONFIRMED_FAILURE & Refund Customer"]
    CHECK -->|"Non-terminal (PENDING / UNKNOWN)"| WAIT["Keep PENDING_AT_RAIL or UNKNOWN; Schedule Next Poll"]
    CHECK -->|"No (Contradicts prior evidence or settled state)"| AMB["Set RailOutcome = AMBIGUOUS & Open InvestigationCase"]
```

### Handling `NOT_FOUND` Carefully (Simulation + Real-World Principle)
If a status poll returns `NOT_FOUND` 2 seconds after a timeout, **it might just be delayed visibility** (SimRail simulates delayed status visibility!).
- **Rule**: A single `NOT_FOUND` early on keeps `RailOutcomeStatus = UNKNOWN` and schedules a retry poll with exponential backoff. Only after the configured **visibility grace window** expires (or SimRail explicitly returns `REJECTED_NEVER_PROCESSED`) does it resolve to `CONFIRMED_FAILURE` — or escalate to `InvestigationCase` if policy requires human review.

### Handling Contradictions
If SettleSure already recorded `SUCCEEDED` (or `FAILED`) from one source and another source reports the opposite:
- **Never** automatically flip `CONFIRMED_SUCCESS` to `CONFIRMED_FAILURE` or issue an automatic refund!
- Transition `RailOutcomeStatus` to `AMBIGUOUS` (or open an `InvestigationCase` if already `CONFIRMED_SUCCESS` and ledger posted).
- Require **Maker-Checker** human approval to post any compensating ledger entry.

## 4. Resolution Invariants

1. **Evidence Is Append-Only**: New evidence never deletes or overwrites old evidence.
2. **Contradiction Escalation**: Conflicting terminal evidence always halts automated settlement/refunds and opens an `InvestigationCase`.
3. **Grace Window Before `NOT_FOUND` Failure**: `NOT_FOUND` never triggers an immediate refund without respecting the visibility grace window.
