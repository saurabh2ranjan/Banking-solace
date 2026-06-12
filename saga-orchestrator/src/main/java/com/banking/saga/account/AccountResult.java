package com.banking.saga.account;

import com.banking.events.AccountEvents.AccountClosedEvent;
import com.banking.events.AccountEvents.AccountCreatedEvent;
import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;

@Data
@Builder
public class AccountResult {
    private boolean success;
    private String reason;
    private String accountId;
    private String accountNumber;
    private String customerName;
    private String accountType;
    private BigDecimal balance;

    public static AccountResult fromCreated(AccountCreatedEvent event) {
        return AccountResult.builder()
                .success(true)
                .accountId(event.getAccountId())
                .accountNumber(event.getAccountNumber())
                .customerName(event.getCustomerName())
                .accountType(event.getAccountType())
                .balance(event.getBalance())
                .build();
    }

    public static AccountResult fromClosed(AccountClosedEvent event) {
        return AccountResult.builder()
                .success(true)
                .accountId(event.getAccountId())
                .accountNumber(event.getAccountNumber())
                .customerName(event.getCustomerName())
                .balance(event.getFinalBalance())
                .build();
    }
}
