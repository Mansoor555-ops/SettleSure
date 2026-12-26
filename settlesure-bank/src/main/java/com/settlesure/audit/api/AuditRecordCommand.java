package com.settlesure.audit.api;

public record AuditRecordCommand(
        String actorId,
        String action,
        String entityType,
        String entityId,
        String correlationId,
        String beforeState,
        String afterState
) {
}
