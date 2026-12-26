# SettleSure — Failure Modes & Crash Recovery

## 1. Crash-Safe Transaction Design

SettleSure assumes the JVM can be killed (`kill -9` / power loss) at **any line of code**.

### The Golden Rule: Never Hold a DB Transaction Across Network I/O
- **Wrong**: Open DB transaction -> Call SimRail HTTP -> Commit DB transaction. (If SimRail hangs 30s, DB connections exhaust; if JVM crashes after SimRail processes, DB rolls back and forgets it ever tried to send!)
- **Right (Persist-Before-Send / Outbox Pattern)**:
  1. **TX 1**: Persist `PaymentInstruction` + `JournalEntry` (Hold) + `OutboxEvent(DISPATCH_PAYMENT)` -> **Commit**.
  2. **Worker**: Claim `OutboxEvent` -> **TX 2**: Insert `DispatchAttempt` (`DISPATCH_PENDING`) -> **Commit**.
  3. **Network Call** (no DB transaction open): Call SimRail HTTP.
  4. **TX 3**: Record `PaymentEvidence` + update `DispatchStatus` & `RailOutcomeStatus` -> **Commit**.

## 2. Crash Recovery Flow

```mermaid
flowchart TD
    CRASH["JVM Crash / Restart"] --> BOOT["Application Startup Recovery Job"]
    BOOT --> STUCK_OUT["Find outbox_events stuck in PROCESSING > lease_timeout"]
    STUCK_OUT --> REQUEUE["Reset to PENDING for retry"]
    BOOT --> STUCK_DISP["Find dispatch_attempts stuck in DISPATCH_PENDING > timeout"]
    STUCK_DISP --> MARK_TO["Mark DISPATCH_TIMEOUT & RailOutcome = UNKNOWN"]
    MARK_TO --> POLL["Schedule STATUS_POLL OutboxEvent"]
```

## 3. Outbox & Inbox Pattern (`messaging` module)

- **Outbox (`outbox_events`)**: Guarantees that if a payment is committed, its dispatch or notification event is **never lost**, even if the process crashes 1ms after commit.
- **Inbox (`inbox_events`)**: Incoming SimRail webhooks are stored in `inbox_events` with a unique `external_event_id` before processing. Duplicate deliveries are ignored idempotently.

## 4. Failure Scenarios & Mitigations

| Failure Scenario | Impact Without Mitigation | SettleSure Mitigation |
| :--- | :--- | :--- |
| Crash after DB commit, before HTTP call | Payment stuck `ACCEPTED` forever. | Outbox worker picks up `PENDING` `outbox_events` on restart. |
| Crash after SimRail processes, before Bank records response | Bank doesn't know payment was sent. | `DISPATCH_PENDING` was committed *before* HTTP call; startup recovery marks `DISPATCH_TIMEOUT` and triggers `STATUS_POLL`. |
| Duplicate webhook delivery | Double ledger posting. | `inbox_events` + `payment_evidence` + `journal_entries.idempotency_key` all enforce uniqueness. |
| Two threads process same payment concurrently | Lost update or double refund. | Optimistic locking (`version`) on `payment_instructions` + `FOR UPDATE SKIP LOCKED` on outbox. |
