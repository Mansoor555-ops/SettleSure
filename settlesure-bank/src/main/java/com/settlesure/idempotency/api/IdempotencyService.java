package com.settlesure.idempotency.api;

import java.util.Optional;

public interface IdempotencyService {

    Optional<IdempotentResponse> findExisting(String scope, String key, String payloadHash);

    void record(String scope, String key, String payloadHash, int statusCode, String responseBody);

    String sha256(String canonicalPayload);
}
