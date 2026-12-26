package com.settlesure.reconciliation.api;

import java.util.UUID;

public interface ReconciliationService {

    ReconciliationSummary reconcileBatch(UUID batchId);

    record ReconciliationSummary(UUID runId, int matchedCount, int breakCount) {
    }
}
