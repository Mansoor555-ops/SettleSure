package com.settlesure.audit.internal;

import com.settlesure.audit.api.AuditRecordCommand;
import com.settlesure.audit.api.AuditService;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class JdbcAuditService implements AuditService {

    private final JdbcClient jdbcClient;

    public JdbcAuditService(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public void record(AuditRecordCommand cmd) {
        jdbcClient.sql("""
                INSERT INTO audit_logs (
                    audit_id, actor_id, action, entity_type, entity_id,
                    correlation_id, before_state, after_state
                )
                VALUES (:auditId, :actorId, :action, :entityType, :entityId,
                        :correlationId, :beforeState, :afterState)
                """)
                .param("auditId", UUID.randomUUID())
                .param("actorId", cmd.actorId())
                .param("action", cmd.action())
                .param("entityType", cmd.entityType())
                .param("entityId", cmd.entityId())
                .param("correlationId", cmd.correlationId())
                .param("beforeState", cmd.beforeState())
                .param("afterState", cmd.afterState())
                .update();
    }
}
