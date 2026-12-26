# SettleSure — Payment Lifecycle

## 1. Why One Status Column Is Broken

A naive payment system uses a single `status` enum: `PENDING -> SENT -> SUCCESS / FAILED`.
This breaks immediately in real banking:
- What if the payment **succeeded** at the rail, **settled** in Nostro, and was **returned** 2 days later?
- What if the dispatch **timed out** (we don't know if it was sent), while an **investigation** is open?
- What if the rail says **success**, but the **settlement report** is missing the record?

SettleSure models **6 independent lifecycle dimensions** on `PaymentInstruction`.

## 2. The 6 Independent Lifecycle Dimensions

### Dimension 1: `InstructionStatus`
Tracks validity and acceptance of the customer's payment request.
- `DRAFT` -> `VALIDATED` -> `ACCEPTED` (funds reserved in `2020 OUTGOING_PAYMENT_HOLD`)
- `DRAFT` / `VALIDATED` -> `REJECTED` (validation or insufficient funds failure)
- `ACCEPTED` -> `CANCELLED` (only allowed **before** any dispatch attempt leaves the bank)

### Dimension 2: `DispatchStatus`
Tracks network transmission attempts to SimRail.
- `NOT_DISPATCHED` -> `DISPATCH_PENDING` -> `DISPATCHED` (HTTP 2xx/ack received)
- `DISPATCH_PENDING` -> `DISPATCH_TIMEOUT` (network timeout / connection reset — **outcome unknown!**)
- `DISPATCH_PENDING` -> `DISPATCH_FAILED_RETRYABLE` (explicit HTTP 503/connection refused *before* processing)
- `DISPATCH_TIMEOUT` / `DISPATCH_FAILED_RETRYABLE` -> `DISPATCH_ABANDONED` (retry budget exhausted or unsafe to retry)

### Dimension 3: `RailOutcomeStatus`
Tracks what SettleSure knows about whether the external rail processed the payment.
- `UNKNOWN` (initial state; also entered on `DISPATCH_TIMEOUT`)
- `PENDING_AT_RAIL` (rail acknowledged receipt, processing asynchronously)
- `CONFIRMED_SUCCESS` (consistent, validated evidence confirms rail processed payment)
- `CONFIRMED_FAILURE` (consistent, validated evidence confirms rail rejected or never received payment)
- `AMBIGUOUS` (contradictory evidence received, e.g., callback says success, status query says not found)

```mermaid
stateDiagram-v2
    [*] --> UNKNOWN
    UNKNOWN --> PENDING_AT_RAIL: "Sync ack ACCEPTED_ASYNC"
    UNKNOWN --> CONFIRMED_SUCCESS: "Sync/Async/File SUCCEEDED"
    UNKNOWN --> CONFIRMED_FAILURE: "Explicit rail REJECTED or confirmed never received"
    UNKNOWN --> AMBIGUOUS: "Conflicting evidence"
    PENDING_AT_RAIL --> CONFIRMED_SUCCESS: "Callback or Poll SUCCEEDED"
    PENDING_AT_RAIL --> CONFIRMED_FAILURE: "Callback or Poll FAILED"
    PENDING_AT_RAIL --> AMBIGUOUS: "Conflicting evidence"
    AMBIGUOUS --> CONFIRMED_SUCCESS: "Maker-Checker approved resolution"
    AMBIGUOUS --> CONFIRMED_FAILURE: "Maker-Checker approved resolution"
```

### Dimension 4: `SettlementStatus`
Tracks clearing and cash settlement against external reports and Nostro statements.
- `UNSETTLED` -> `INCLUDED_IN_REPORT` -> `SETTLED` (3-way match complete)
- `INCLUDED_IN_REPORT` / `UNSETTLED` -> `DISCREPANCY` (missing record, amount mismatch, or Nostro mismatch)
- `DISCREPANCY` -> `CORRECTED` (corrected settlement file or Maker-Checker resolution applied)

### Dimension 5: `ReturnStatus`
Tracks post-settlement returns / reversals initiated by the beneficiary bank or rail.
- `NONE` -> `RETURN_INITIATED` -> `RETURN_RECEIVED` -> `RETURN_SETTLED`
- `RETURN_INITIATED` -> `RETURN_REJECTED`

### Dimension 6: `InvestigationStatus`
Tracks human exception handling.
- `NONE` -> `OPEN` -> `AWAITING_EVIDENCE` -> `PENDING_APPROVAL` -> `RESOLVED` -> `CLOSED`

## 3. Payment Initiation & Dispatch Flows

```mermaid
sequenceDiagram
    participant C as Client
    participant I as instruction + idempotency
    participant L as ledger
    participant O as messaging (Outbox)
    participant D as dispatch + rail
    participant SR as SimRail

    C->>I: POST /payments (Idempotency-Key)
    I->>I: Check idempotency_keys
    I->>L: Post Reserve Hold (DR 2010 / CR 2020)
    I->>O: Insert OutboxEvent(DISPATCH_PAYMENT)
    Note over I,O: Single ACID PostgreSQL Commit
    I-->>C: 202 Accepted (paymentId, ACCEPTED)

    O->>D: Poll & claim DISPATCH_PAYMENT
    D->>D: Mark DISPATCH_PENDING (commit)
    D->>SR: POST /simrail/payments (railCorrelationKey)
    alt Response Received (200 OK)
        SR-->>D: SUCCEEDED / FAILED / PENDING
        D->>D: Record Evidence & Update DispatchStatus
    else Network Timeout / Crash
        SR--xD: Timeout!
        D->>D: Mark DISPATCH_TIMEOUT, RailOutcome=UNKNOWN
        Note over D: Do NOT refund! Schedule status query.
    end
```

## 4. Key Lifecycle & Cross-Dimension Invariants

1. **No Premature Refund**: A payment with `RailOutcomeStatus == UNKNOWN` or `AMBIGUOUS` must **never** be refunded to `2010 CUSTOMER_DEPOSITS`.
2. **No Blind Retry After Ambiguity**: Once a dispatch attempt reaches `DISPATCH_TIMEOUT`, SettleSure must **query status** (`GET /simrail/v1/payments/{railCorrelationKey}`) rather than blindly re-sending a new payment request unless SimRail guarantees idempotent deduplication AND policy permits it.
3. **Cancel Cutoff**: `InstructionStatus` cannot transition to `CANCELLED` if `DispatchStatus != NOT_DISPATCHED`.
4. **Pre-Dispatch Guard**: If `InstructionStatus` is `REJECTED` or `CANCELLED`, `DispatchStatus` must remain `NOT_DISPATCHED`, `RailOutcomeStatus` must remain `UNKNOWN`, and `SettlementStatus` must remain `UNSETTLED`.
5. **Settlement Requires Confirmed Success**: `SettlementStatus` must **never** transition to `SETTLED` if `RailOutcomeStatus != CONFIRMED_SUCCESS`; an unexpected settlement record for a non-succeeded payment must transition to `DISCREPANCY` and open an `InvestigationCase`.
6. **Return Requires Settled Payment**: `ReturnStatus` can only leave `NONE` when `RailOutcomeStatus == CONFIRMED_SUCCESS` and `SettlementStatus == SETTLED`.
7. **Investigation Lock**: While `InvestigationStatus` is `OPEN`, `AWAITING_EVIDENCE`, or `PENDING_APPROVAL`, automated jobs must not refund or mark the payment `SETTLED`.
