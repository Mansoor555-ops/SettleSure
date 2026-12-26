package com.settlesure.audit.api;

public interface AuditService {
    void record(AuditRecordCommand command);
}
