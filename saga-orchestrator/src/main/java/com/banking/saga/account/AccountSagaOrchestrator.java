package com.banking.saga.account;

import com.banking.events.AccountEvents.AccountClosedEvent;
import com.banking.events.AccountEvents.AccountCreatedEvent;
import com.banking.saga.account.dto.CloseAccountRequest;
import com.banking.saga.account.dto.CreateAccountRequest;
import com.banking.saga.account.dto.AccountSagaResponse;
import com.banking.saga.client.AccountServiceClient;
import com.banking.saga.common.SagaState;
import com.banking.saga.common.SagaStateRepository;
import com.banking.saga.common.SagaStatus;
import com.banking.saga.common.SagaType;
import com.banking.saga.payment.SagaTimeoutException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Service
@RequiredArgsConstructor
@Slf4j
public class AccountSagaOrchestrator {

    private final AccountServiceClient accountServiceClient;
    private final SagaStateRepository sagaStateRepository;
    private final ObjectMapper objectMapper;

    @Value("${app.saga.timeout-seconds:30}")
    private int timeoutSeconds;

    // Correlation maps keyed by accountId
    private final Map<String, CompletableFuture<AccountResult>> pendingCreates = new ConcurrentHashMap<>();
    private final Map<String, CompletableFuture<AccountResult>> pendingCloses  = new ConcurrentHashMap<>();

    // Buffer for events that arrive before the future is registered (race: Solace can
    // deliver AccountCreatedEvent before orchestrateCreate() has put the future in pendingCreates)
    private final Map<String, AccountResult> earlyCreatedArrivals = new ConcurrentHashMap<>();

    public AccountSagaResponse orchestrateCreate(CreateAccountRequest request) {
        String sagaId = UUID.randomUUID().toString();
        log.info("▶ [AccountCreateSaga] Starting saga={} customer={}", sagaId, request.getCustomerName());

        SagaState saga = SagaState.builder()
                .id(sagaId)
                .sagaType(SagaType.ACCOUNT_CREATE)
                .correlationId("PENDING")
                .status(SagaStatus.INITIATED)
                .requestPayload(toJson(request))
                .createdAt(LocalDateTime.now())
                .build();
        sagaStateRepository.save(saga);

        String accountId = accountServiceClient.createAccount(request);
        log.info("▶ [AccountCreateSaga] saga={} accountId={} — waiting for Solace confirmation", sagaId, accountId);

        saga.setCorrelationId(accountId);
        saga.setStatus(SagaStatus.PROCESSING);
        saga.setUpdatedAt(LocalDateTime.now());
        sagaStateRepository.save(saga);

        CompletableFuture<AccountResult> future = new CompletableFuture<>();
        pendingCreates.put(accountId, future);
        // Drain any event that arrived before we registered the future
        AccountResult early = earlyCreatedArrivals.remove(accountId);
        if (early != null) {
            future.complete(early);
        }

        return waitAndRespond(saga, accountId, future, SagaType.ACCOUNT_CREATE);
    }

    public AccountSagaResponse orchestrateClose(String accountId, CloseAccountRequest request) {
        String sagaId = UUID.randomUUID().toString();
        log.info("▶ [AccountCloseSaga] Starting saga={} accountId={}", sagaId, accountId);

        SagaState saga = SagaState.builder()
                .id(sagaId)
                .sagaType(SagaType.ACCOUNT_CLOSE)
                .correlationId(accountId)
                .status(SagaStatus.INITIATED)
                .requestPayload(toJson(request))
                .createdAt(LocalDateTime.now())
                .build();
        sagaStateRepository.save(saga);

        // Register future BEFORE HTTP call — account-service publishes AccountClosedEvent
        // synchronously within the same request, so the Solace reply can arrive before
        // control returns here, causing the future to be missed if registered too late.
        CompletableFuture<AccountResult> future = new CompletableFuture<>();
        pendingCloses.put(accountId, future);

        accountServiceClient.closeAccount(accountId, request);
        log.info("▶ [AccountCloseSaga] saga={} accountId={} — waiting for Solace confirmation", sagaId, accountId);

        saga.setStatus(SagaStatus.PROCESSING);
        saga.setUpdatedAt(LocalDateTime.now());
        sagaStateRepository.save(saga);

        return waitAndRespond(saga, accountId, future, SagaType.ACCOUNT_CLOSE);
    }

    // Called by SolaceBindingConfig on banking/v1/account/created
    public void onAccountCreated(AccountCreatedEvent event) {
        AccountResult result = AccountResult.fromCreated(event);
        CompletableFuture<AccountResult> f = pendingCreates.remove(event.getAccountId());
        if (f != null) {
            log.info("◀ [AccountCreateSaga] received CREATED for accountId={}", event.getAccountId());
            f.complete(result);
        } else {
            // Future not yet registered — buffer until orchestrateCreate() picks it up
            earlyCreatedArrivals.put(event.getAccountId(), result);
        }
    }

    // Called by SolaceBindingConfig on banking/v1/account/closed
    public void onAccountClosed(AccountClosedEvent event) {
        CompletableFuture<AccountResult> f = pendingCloses.remove(event.getAccountId());
        if (f != null) {
            log.info("◀ [AccountCloseSaga] received CLOSED for accountId={}", event.getAccountId());
            f.complete(AccountResult.fromClosed(event));
        }
    }

    private AccountSagaResponse waitAndRespond(SagaState saga, String accountId,
                                                CompletableFuture<AccountResult> future,
                                                SagaType sagaType) {
        try {
            AccountResult result = future.get(timeoutSeconds, TimeUnit.SECONDS);
            saga.setStatus(SagaStatus.COMPLETED);
            saga.setResultPayload(toJson(result));
            saga.setUpdatedAt(LocalDateTime.now());
            sagaStateRepository.save(saga);

            log.info("✅ [{}] saga={} accountId={} COMPLETED", sagaType, saga.getId(), accountId);
            return AccountSagaResponse.builder()
                    .sagaId(saga.getId())
                    .accountId(result.getAccountId())
                    .accountNumber(result.getAccountNumber())
                    .status("COMPLETED")
                    .customerName(result.getCustomerName())
                    .accountType(result.getAccountType())
                    .balance(result.getBalance())
                    .completedAt(LocalDateTime.now())
                    .build();

        } catch (TimeoutException e) {
            (sagaType == SagaType.ACCOUNT_CREATE ? pendingCreates : pendingCloses).remove(accountId);
            saga.setStatus(SagaStatus.TIMEOUT);
            saga.setFailureReason("No reply received within " + timeoutSeconds + "s");
            saga.setUpdatedAt(LocalDateTime.now());
            sagaStateRepository.save(saga);
            log.error("⏱ [{}] saga={} TIMEOUT", sagaType, saga.getId());
            throw new SagaTimeoutException(accountId, timeoutSeconds);
        } catch (Exception e) {
            (sagaType == SagaType.ACCOUNT_CREATE ? pendingCreates : pendingCloses).remove(accountId);
            saga.setStatus(SagaStatus.FAILED);
            saga.setFailureReason(e.getMessage());
            saga.setUpdatedAt(LocalDateTime.now());
            sagaStateRepository.save(saga);
            throw new RuntimeException("Account saga failed for accountId=" + accountId, e);
        }
    }

    private String toJson(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (Exception e) {
            return "{}";
        }
    }
}
