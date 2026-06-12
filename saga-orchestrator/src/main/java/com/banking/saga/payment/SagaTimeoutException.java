package com.banking.saga.payment;

public class SagaTimeoutException extends RuntimeException {
    public SagaTimeoutException(String correlationId, int timeoutSeconds) {
        super("Saga timed out after " + timeoutSeconds + "s waiting for reply on correlationId=" + correlationId);
    }
}
