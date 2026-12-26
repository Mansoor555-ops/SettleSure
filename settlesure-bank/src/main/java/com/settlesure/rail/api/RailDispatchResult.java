package com.settlesure.rail.api;

public record RailDispatchResult(
        Classification classification,
        String externalRef,
        String rawPayloadJson
) {
    public enum Classification {
        SUCCEEDED,
        FAILED,
        PENDING,
        TIMEOUT,
        RETRYABLE_UNAVAILABLE,
        NOT_FOUND
    }
}
