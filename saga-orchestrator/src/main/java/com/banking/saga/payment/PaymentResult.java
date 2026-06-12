package com.banking.saga.payment;

import com.banking.events.PaymentEvents.PaymentCompletedEvent;
import com.banking.events.PaymentEvents.PaymentFailedEvent;
import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;

@Data
@Builder
public class PaymentResult {
    private boolean success;
    private String reason;
    private BigDecimal amount;
    private BigDecimal fromNewBalance;
    private BigDecimal toNewBalance;

    public static PaymentResult success(PaymentCompletedEvent event) {
        return PaymentResult.builder()
                .success(true)
                .amount(event.getAmount())
                .fromNewBalance(event.getFromNewBalance())
                .toNewBalance(event.getToNewBalance())
                .build();
    }

    public static PaymentResult failure(PaymentFailedEvent event) {
        return PaymentResult.builder()
                .success(false)
                .reason(event.getReason())
                .amount(event.getAmount())
                .build();
    }
}
