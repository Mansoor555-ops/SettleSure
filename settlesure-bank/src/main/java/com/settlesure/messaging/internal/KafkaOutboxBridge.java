package com.settlesure.messaging.internal;

import com.settlesure.messaging.api.OutboxEventMessage;
import org.springframework.context.annotation.Profile;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.stereotype.Component;

/**
 * Optional Phase 6 Kafka extension: publishes outbox events to Kafka
 * when the 'kafka' Spring profile is active.
 */
@Component
@Profile("kafka")
public class KafkaOutboxBridge {

    private final KafkaOperations<String, String> kafkaOperations;

    public KafkaOutboxBridge(KafkaOperations<String, String> kafkaOperations) {
        this.kafkaOperations = kafkaOperations;
    }

    public void publish(OutboxEventMessage message) {
        String topic = "settlesure." + message.eventType().toLowerCase();
        kafkaOperations.send(topic, message.aggregateId().toString(), message.payloadJson());
    }
}
