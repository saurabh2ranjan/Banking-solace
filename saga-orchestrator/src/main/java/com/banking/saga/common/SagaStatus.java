package com.banking.saga.common;

public enum SagaStatus {
    INITIATED,
    PROCESSING,
    COMPLETED,
    FAILED,
    TIMEOUT
}
