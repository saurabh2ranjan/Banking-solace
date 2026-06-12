package com.banking.saga.account.dto;

import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@Builder
public class AccountSagaResponse {
    private String sagaId;
    private String accountId;
    private String accountNumber;
    private String status;           // COMPLETED or FAILED
    private String failureReason;
    private String customerName;
    private String accountType;
    private BigDecimal balance;      // initial balance on create, final balance on close
    private LocalDateTime completedAt;
}
