package com.settlesure.idempotency.api;

public record IdempotentResponse(int statusCode, String responseBody) {
}
