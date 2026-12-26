package com.settlesure.messaging.internal;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.settlesure.instruction.api.PaymentAcceptedEvent;
import com.settlesure.messaging.api.OutboxEventHandler;
import com.settlesure.messaging.api.OutboxEventMessage;
import com.settlesure.messaging.api.OutboxService;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class JdbcOutboxService implements OutboxService {

    private final JdbcClient jdbcClient;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate txTemplate;
    private final Map<String, OutboxEventHandler> handlers;

    public JdbcOutboxService(
            JdbcClient jdbcClient,
            ObjectMapper objectMapper,
            TransactionTemplate txTemplate,
            List<OutboxEventHandler> handlerList) {
        this.jdbcClient = jdbcClient;
        this.objectMapper = objectMapper;
        this.txTemplate = txTemplate;
        this.handlers = handlerList.stream()
                .collect(Collectors.toMap(OutboxEventHandler::supportedEventType, Function.identity()));
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public void enqueue(String eventType, UUID aggregateId, String payloadJson) {
        jdbcClient.sql("""
                INSERT INTO outbox_events (event_id, event_type, aggregate_id, payload_json, status)
                VALUES (:eventId, :eventType, :aggregateId, :payloadJson, 'PENDING')
                """)
                .param("eventId", UUID.randomUUID())
                .param("eventType", eventType)
                .param("aggregateId", aggregateId)
                .param("payloadJson", payloadJson)
                .update();
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void onPaymentAccepted(PaymentAcceptedEvent event) {
        try {
            enqueue("DISPATCH_PAYMENT", event.paymentId(), objectMapper.writeValueAsString(event));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize PaymentAcceptedEvent", e);
        }
    }

    /**
     * Claims up to batchSize pending events in a short transaction, releases the DB
     * connection before invoking handlers (which may make HTTP calls), then marks PROCESSED.
     */
    public int pollAndProcessBatch(int batchSize) {
        List<OutboxEventMessage> claimed = txTemplate.execute(status -> jdbcClient.sql("""
                WITH next_events AS (
                    SELECT event_id
                      FROM outbox_events
                     WHERE status = 'PENDING'
                       AND next_attempt_at <= NOW()
                     ORDER BY next_attempt_at
                     LIMIT :limit
                       FOR UPDATE SKIP LOCKED
                )
                UPDATE outbox_events o
                   SET status = 'PROCESSING',
                       attempt_count = attempt_count + 1,
                       locked_until = NOW() + INTERVAL '30 seconds'
                  FROM next_events n
                 WHERE o.event_id = n.event_id
                RETURNING o.event_id, o.event_type, o.aggregate_id, o.payload_json
                """)
                .param("limit", batchSize)
                .query((rs, rowNum) -> new OutboxEventMessage(
                        rs.getObject("event_id", UUID.class),
                        rs.getString("event_type"),
                        rs.getObject("aggregate_id", UUID.class),
                        rs.getString("payload_json")
                ))
                .list());

        if (claimed == null || claimed.isEmpty()) {
            return 0;
        }

        for (OutboxEventMessage msg : claimed) {
            try {
                OutboxEventHandler handler = handlers.get(msg.eventType());
                if (handler != null) {
                    handler.handle(msg);
                }
                txTemplate.executeWithoutResult(s -> jdbcClient.sql("""
                        UPDATE outbox_events SET status = 'PROCESSED', locked_until = NULL WHERE event_id = :id
                        """)
                        .param("id", msg.eventId())
                        .update());
            } catch (Exception ex) {
                txTemplate.executeWithoutResult(s -> jdbcClient.sql("""
                        UPDATE outbox_events
                           SET status = CASE WHEN attempt_count >= 5 THEN 'FAILED' ELSE 'PENDING' END,
                               next_attempt_at = NOW() + INTERVAL '2 seconds',
                               locked_until = NULL
                         WHERE event_id = :id
                        """)
                        .param("id", msg.eventId())
                        .update());
            }
        }
        return claimed.size();
    }

    @Override
    @Transactional
    public int recoverStuckProcessing() {
        return jdbcClient.sql("""
                UPDATE outbox_events
                   SET status = 'PENDING',
                       locked_until = NULL
                 WHERE status = 'PROCESSING'
                   AND locked_until < NOW()
                """)
                .update();
    }
}
