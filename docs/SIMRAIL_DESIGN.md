# SettleSure — SimRail Design

## 1. Purpose of SimRail

**SimRail** is an independently running Java/Spring Boot process that simulates an external payment rail. It maintains **hidden internal truth** (`simrail.rail_transactions`) that SettleSure **cannot access directly**.

This forces SettleSure to behave like a real bank: inferring truth solely from unreliable network responses, delayed callbacks, status queries, and settlement files.

## 2. Deterministic Scenarios & Reproducibility

Every simulation run or test can pass a **Scenario ID** and **Seed** (e.g., via HTTP header `X-SimRail-Scenario: TIMEOUT_AFTER_PROCESS` and `X-SimRail-Seed: 42`, or configured per test profile).

Supported failure modes:
1. `HAPPY_PATH`: Sync `SUCCEEDED`, callback sent, included in settlement file.
2. `REQUEST_LOST`: SimRail drops request before processing; returns timeout; hidden truth = `NEVER_RECEIVED`.
3. `RECEIVED_NOT_PROCESSED`: SimRail records receipt, fails internally before debiting/clearing; hidden truth = `FAILED`.
4. `PROCESSED_RESPONSE_LOST`: SimRail **processes** payment (hidden truth = `SUCCEEDED`), then intentionally drops/delays HTTP response past bank timeout!
5. `DELAYED_RESPONSE`: Slow response (e.g., 8 seconds).
6. `DUPLICATE_CALLBACKS`: Sends identical webhook 3 times.
7. `OUT_OF_ORDER_CALLBACKS`: Sends `SETTLED` or `SUCCEEDED` before `PENDING` callback.
8. `CONTRADICTORY_EVIDENCE`: Sends `FAILED` callback even though hidden truth is `SUCCEEDED` (or vice versa).
9. `DELAYED_STATUS_VISIBILITY`: `GET /status` returns `NOT_FOUND` for the first 30 seconds, then `SUCCEEDED`.
10. `TEMPORARY_OUTAGE`: Returns HTTP `503` for N requests.
11. `MISSING_SETTLEMENT_RECORD`: Payment succeeded, but omitted from settlement report.
12. `DUPLICATE_SETTLEMENT_RECORD`: Same payment appears twice in settlement report.
13. `CORRECTED_SETTLEMENT_FILE`: Initial report has wrong amount or missing row; later `v2` corrected file fixes it.

## 3. SimRail Communication Protocol

```mermaid
sequenceDiagram
    participant Bank as SettleSure Bank App
    participant SR as SimRail API
    participant Truth as SimRail Hidden Truth

    Bank->>SR: POST /simrail/v1/payments (railCorrelationKey, amount, X-SimRail-Scenario)
    SR->>Truth: Execute deterministic scenario logic
    alt Scenario = PROCESSED_RESPONSE_LOST
        Truth->>Truth: Persist status = SUCCEEDED
        SR--xBank: Hang / Drop connection (Bank sees Timeout)
    else Scenario = HAPPY_PATH
        Truth->>Truth: Persist status = SUCCEEDED
        SR-->>Bank: 200 OK (SUCCEEDED)
    end
    Bank->>SR: GET /simrail/v1/payments/{railCorrelationKey} (Recovery Poll)
    SR->>Truth: Lookup status (respecting DELAYED_STATUS_VISIBILITY)
    SR-->>Bank: 200 OK (status) or 404 NOT_FOUND
```

## 4. Independent Test Oracle

During automated integration tests, the **SettleSure Test Oracle** runs *after* the bank finishes processing and recovery:
1. Reads SimRail's **hidden truth** (`simrail.rail_transactions`).
2. Reads SettleSure's **ledger** (`settlesure.journal_lines`) and **lifecycle state** (`settlesure.payment_instructions`).
3. Asserts financial correctness:
   - If Hidden Truth = `SUCCEEDED`: Customer was debited **exactly once**, no refund was posted, and either `SETTLEMENT_PAYABLE_TO_RAIL` or `SETTLEMENT_NOSTRO_BANK` reflects the exact `amountMinor`.
   - If Hidden Truth = `NEVER_RECEIVED` or `FAILED`: Customer net balance change is **0** (hold released/refunded once).
   - Trial balance across all accounts equals **0**.
