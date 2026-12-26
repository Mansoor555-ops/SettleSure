package com.settlesure.instruction.api;

public enum DispatchStatus {
    NOT_DISPATCHED,
    DISPATCH_PENDING,
    DISPATCHED,
    DISPATCH_TIMEOUT,
    DISPATCH_FAILED_RETRYABLE,
    DISPATCH_ABANDONED
}
