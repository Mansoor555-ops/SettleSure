package com.settlesure.messaging.api;

public interface OutboxEventHandler {
    String supportedEventType();
    void handle(OutboxEventMessage message);
}
