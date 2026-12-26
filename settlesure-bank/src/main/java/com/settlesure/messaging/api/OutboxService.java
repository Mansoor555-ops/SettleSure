package com.settlesure.messaging.api;

import java.util.UUID;

public interface OutboxService {

    void enqueue(String eventType, UUID aggregateId, String payloadJson);

    int pollAndProcessBatch(int batchSize);

    int recoverStuckProcessing();
}
