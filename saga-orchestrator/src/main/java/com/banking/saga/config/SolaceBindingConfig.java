package com.banking.saga.config;

import com.banking.events.AccountEvents.AccountClosedEvent;
import com.banking.events.AccountEvents.AccountCreatedEvent;
import com.banking.events.PaymentEvents.PaymentCompletedEvent;
import com.banking.events.PaymentEvents.PaymentFailedEvent;
import com.banking.saga.account.AccountSagaOrchestrator;
import com.banking.saga.payment.PaymentSagaOrchestrator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.function.Consumer;

@Configuration
@RequiredArgsConstructor
@Slf4j
public class SolaceBindingConfig {

    private final PaymentSagaOrchestrator paymentOrchestrator;
    private final AccountSagaOrchestrator accountOrchestrator;

    // banking/v1/payment/completed → saga-orchestrator-group
    @Bean
    public Consumer<PaymentCompletedEvent> handlePaymentCompleted() {
        return event -> {
            log.debug("[Solace] PaymentCompletedEvent paymentId={}", event.getPaymentId());
            paymentOrchestrator.onPaymentCompleted(event);
        };
    }

    // banking/v1/payment/failed → saga-orchestrator-group
    @Bean
    public Consumer<PaymentFailedEvent> handlePaymentFailed() {
        return event -> {
            log.debug("[Solace] PaymentFailedEvent paymentId={}", event.getPaymentId());
            paymentOrchestrator.onPaymentFailed(event);
        };
    }

    // banking/v1/account/created → saga-orchestrator-group
    @Bean
    public Consumer<AccountCreatedEvent> handleAccountCreated() {
        return event -> {
            log.debug("[Solace] AccountCreatedEvent accountId={}", event.getAccountId());
            accountOrchestrator.onAccountCreated(event);
        };
    }

    // banking/v1/account/closed → saga-orchestrator-group
    @Bean
    public Consumer<AccountClosedEvent> handleAccountClosed() {
        return event -> {
            log.debug("[Solace] AccountClosedEvent accountId={}", event.getAccountId());
            accountOrchestrator.onAccountClosed(event);
        };
    }
}
