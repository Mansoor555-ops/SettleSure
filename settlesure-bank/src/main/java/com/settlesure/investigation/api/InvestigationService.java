package com.settlesure.investigation.api;

import java.util.UUID;

public interface InvestigationService {

    UUID openCase(UUID paymentId, String reasonCode, String notes);

    void markPendingApproval(UUID caseId);

    void resolveCase(UUID caseId, String resolutionNotes);
}
