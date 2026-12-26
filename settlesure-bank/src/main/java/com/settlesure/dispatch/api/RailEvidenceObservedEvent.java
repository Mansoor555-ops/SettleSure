package com.settlesure.dispatch.api;

import java.util.UUID;

public record RailEvidenceObservedEvent(
        UUID paymentId,
        String source,
        String externalRef,
        String claimedOutcome,
        String rawPayloadJson
) {
}
