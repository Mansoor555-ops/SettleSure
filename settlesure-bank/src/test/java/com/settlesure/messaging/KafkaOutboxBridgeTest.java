package com.settlesure.messaging;

import com.settlesure.messaging.api.OutboxEventMessage;
import com.settlesure.messaging.internal.KafkaOutboxBridge;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.KafkaOperations;

import java.util.UUID;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class KafkaOutboxBridgeTest {

    @Test
    @SuppressWarnings("unchecked")
    void publishesOutboxEventToTopicNamedByEventType() {
        KafkaOperations<String, String> ops = mock(KafkaOperations.class);
        KafkaOutboxBridge bridge = new KafkaOutboxBridge(ops);
        UUID paymentId = UUID.randomUUID();

        bridge.publish(new OutboxEventMessage(UUID.randomUUID(), "DISPATCH_PAYMENT", paymentId, "{\"ok\":true}"));

        verify(ops).send("settlesure.dispatch_payment", paymentId.toString(), "{\"ok\":true}");
    }
}
