package com.settlesure.messaging.api;

import java.util.UUID;

public record OutboxEventMessage(
        UUID eventId,
        String eventType,
        UUID aggregateId,
        String payloadJson
) {
}
