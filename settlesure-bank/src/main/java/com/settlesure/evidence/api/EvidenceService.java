package com.settlesure.evidence.api;

import java.util.List;
import java.util.UUID;

public interface EvidenceService {

    boolean recordEvidence(UUID paymentId, String source, String externalRef, String claimedOutcome, String rawPayloadJson);

    List<String> getDistinctClaimedOutcomes(UUID paymentId);
}
