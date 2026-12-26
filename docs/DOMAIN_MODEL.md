# SettleSure — Domain Model

## 1. Core Domain Entities

SettleSure separates **what the customer asked for** (`PaymentInstruction`), **what we tried to send** (`DispatchAttempt`), **what we heard back** (`PaymentEvidence`), **what we concluded** (`ResolutionDecision`), and **what moved financially** (`JournalEntry`).

```mermaid
classDiagram
    class PaymentInstruction {
        +UUID paymentId
        +String clientReference
        +String sourceAccountId
        +String destinationAccountRef
        +long amountMinor
        +String currency
        +InstructionStatus instructionStatus
        +DispatchStatus dispatchStatus
        +RailOutcomeStatus railOutcomeStatus
        +SettlementStatus settlementStatus
        +ReturnStatus returnStatus
        +InvestigationStatus investigationStatus
        +long version
    }
    class DispatchAttempt {
        +UUID attemptId
        +UUID paymentId
        +int attemptNumber
        +String railCorrelationKey
        +Instant dispatchedAt
        +String outcomeClassification
    }
    class PaymentEvidence {
        +UUID evidenceId
        +UUID paymentId
        +EvidenceSource source
        +String externalRef
        +String claimedOutcome
        +Instant observedAt
        +String rawPayloadJson
    }
    class JournalEntry {
        +UUID journalId
        +String idempotencyKey
        +UUID paymentId
        +JournalType entryType
        +Instant postedAt
    }
    class InvestigationCase {
        +UUID caseId
        +UUID paymentId
        +String reasonCode
        +InvestigationStatus status
    }

    PaymentInstruction "1" --> "0..*" DispatchAttempt
    PaymentInstruction "1" --> "0..*" PaymentEvidence
    PaymentInstruction "1" --> "0..*" JournalEntry
    PaymentInstruction "1" --> "0..*" InvestigationCase
```

## 2. Key Value Objects & Design Rules

### Monetary Amounts (`Money` & `CurrencyConfig`)
- **Decision**: Represent all money as `long amountMinor` (integer minor currency units, e.g., `10050` paise = `₹100.50`) paired with a 3-letter ISO-4217 `String currency` (initially `"INR"` in simulation).
- **Currency-Specific Decimal Exponents**: Do **not** hardcode `/ 100` or assume every currency has 2 decimal places. A `CurrencyConfig` / `CurrencyUnit` registry maps each supported currency code to its minor-unit exponent (e.g., `INR -> 2`, `JPY -> 0`, `BHD -> 3`) for display formatting and validation. Multi-currency FX conversion is outside initial scope.
- **Why**: Floating-point types (`double`, `float`) cannot represent base-10 decimals accurately, causing rounding drift. `long` is exact and maps cleanly to PostgreSQL `BIGINT`.
- **Alternative**: `BigDecimal` in Java + `NUMERIC(19,4)` in PostgreSQL.
- **Trade-off**: `long` minor units require explicit currency-exponent configuration, which keeps all arithmetic integer-exact.
- **Invariant**: `amountMinor > 0` for all payment instructions and journal lines.

### Correlation Keys
Every outgoing payment carries two distinct identifiers:
1. `paymentId` (`UUID`): Internal SettleSure primary key.
2. `railCorrelationKey` (`String` / `UUID`): Deterministic key sent to SimRail so SimRail can deduplicate retries if SettleSure ever re-sends, and so SettleSure can match callbacks and settlement records back to `paymentId`.

### Optimistic Locking (`version`)
`PaymentInstruction` carries a `version` (`BIGINT`) column. Any concurrent state transition increments `version` and fails fast (`OptimisticLockingFailureException`) if another thread modified the payment simultaneously.
