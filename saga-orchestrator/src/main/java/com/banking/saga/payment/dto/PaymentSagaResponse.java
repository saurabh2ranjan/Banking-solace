package com.banking.saga.payment.dto;

import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@Builder
public class PaymentSagaResponse {
    private String sagaId;
    private String paymentId;
    private String status;           // COMPLETED or FAILED
    private String failureReason;    // populated on FAILED
    private BigDecimal amount;
    private BigDecimal fromNewBalance;
    private BigDecimal toNewBalance;
    private LocalDateTime completedAt;
}
