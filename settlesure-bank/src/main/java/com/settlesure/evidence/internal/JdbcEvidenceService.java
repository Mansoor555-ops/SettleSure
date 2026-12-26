package com.settlesure.evidence.internal;

import com.settlesure.dispatch.api.RailEvidenceObservedEvent;
import com.settlesure.evidence.api.EvidenceRecordedEvent;
import com.settlesure.evidence.api.EvidenceService;
import com.settlesure.idempotency.api.IdempotencyService;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
public class JdbcEvidenceService implements EvidenceService {

    private final JdbcClient jdbcClient;
    private final IdempotencyService idempotencyService;
    private final ApplicationEventPublisher eventPublisher;

    public JdbcEvidenceService(
            JdbcClient jdbcClient,
            IdempotencyService idempotencyService,
            ApplicationEventPublisher eventPublisher) {
        this.jdbcClient = jdbcClient;
        this.idempotencyService = idempotencyService;
        this.eventPublisher = eventPublisher;
    }

    @EventListener
    public void onRailEvidenceObserved(RailEvidenceObservedEvent event) {
        recordEvidence(
                event.paymentId(),
                event.source(),
                event.externalRef(),
                event.claimedOutcome(),
                event.rawPayloadJson());
    }

    @Override
    @Transactional
    public boolean recordEvidence(
            UUID paymentId, String source, String externalRef, String claimedOutcome, String rawPayloadJson) {
        String payloadHash = idempotencyService.sha256(rawPayloadJson == null ? "" : rawPayloadJson);
        int inserted = jdbcClient.sql("""
                INSERT INTO payment_evidence (
                    evidence_id, payment_id, source, external_ref, claimed_outcome, payload_hash, raw_payload_json
                )
                VALUES (:eid, :pid, :src, :ref, :outcome, :hash, :raw)
                ON CONFLICT (source, external_ref, payload_hash) DO NOTHING
                """)
                .param("eid", UUID.randomUUID())
                .param("pid", paymentId)
                .param("src", source)
                .param("ref", externalRef)
                .param("outcome", claimedOutcome)
                .param("hash", payloadHash)
                .param("raw", rawPayloadJson == null ? "{}" : rawPayloadJson)
                .update();

        if (inserted > 0) {
            eventPublisher.publishEvent(new EvidenceRecordedEvent(paymentId));
            return true;
        }
        return false;
    }

    @Override
    @Transactional(readOnly = true)
    public List<String> getDistinctClaimedOutcomes(UUID paymentId) {
        return jdbcClient.sql("""
                SELECT DISTINCT claimed_outcome
                  FROM payment_evidence
                 WHERE payment_id = :pid
                """)
                .param("pid", paymentId)
                .query(String.class)
                .list();
    }
}
