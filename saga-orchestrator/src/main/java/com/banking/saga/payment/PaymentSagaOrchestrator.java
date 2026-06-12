package com.banking.saga.payment;

import com.banking.events.PaymentEvents.PaymentCompletedEvent;
import com.banking.events.PaymentEvents.PaymentFailedEvent;
import com.banking.saga.client.PaymentServiceClient;
import com.banking.saga.common.SagaState;
import com.banking.saga.common.SagaStateRepository;
import com.banking.saga.common.SagaStatus;
import com.banking.saga.common.SagaType;
import com.banking.saga.payment.dto.CreatePaymentRequest;
import com.banking.saga.payment.dto.PaymentSagaResponse;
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
public class PaymentSagaOrchestrator {

    private final PaymentServiceClient paymentServiceClient;
    private final SagaStateRepository sagaStateRepository;
    private final ObjectMapper objectMapper;

    @Value("${app.saga.timeout-seconds:30}")
    private int timeoutSeconds;

    // Correlation map: paymentId → pending CompletableFuture
    private final Map<String, CompletableFuture<PaymentResult>> pending = new ConcurrentHashMap<>();

    public PaymentSagaResponse orchestrate(CreatePaymentRequest request) {
        String sagaId = UUID.randomUUID().toString();
        log.info("▶ [PaymentSaga] Starting saga={} from={} to={} amount={}",
                sagaId, request.getFromAccountId(), request.getToAccountId(), request.getAmount());

        // 1. Persist saga as INITIATED
        SagaState saga = SagaState.builder()
                .id(sagaId)
                .sagaType(SagaType.PAYMENT)
                .correlationId("PENDING") // updated after HTTP call returns paymentId
                .status(SagaStatus.INITIATED)
                .requestPayload(toJson(request))
                .createdAt(LocalDateTime.now())
                .build();
        sagaStateRepository.save(saga);

        // 2. Call payment-service to create the payment record and fire PaymentInitiatedEvent
        String paymentId = paymentServiceClient.initiatePayment(request);
        log.info("▶ [PaymentSaga] saga={} paymentId={} — waiting for Solace reply (timeout={}s)",
                sagaId, paymentId, timeoutSeconds);

        // 3. Update saga state to PROCESSING with real correlationId
        saga.setCorrelationId(paymentId);
        saga.setStatus(SagaStatus.PROCESSING);
        saga.setUpdatedAt(LocalDateTime.now());
        sagaStateRepository.save(saga);

        // 4. Register future keyed by paymentId — SolaceBindingConfig will complete it
        CompletableFuture<PaymentResult> future = new CompletableFuture<>();
        pending.put(paymentId, future);

        try {
            // 5. Block until Solace delivers PaymentCompleted or PaymentFailed
            PaymentResult result = future.get(timeoutSeconds, TimeUnit.SECONDS);

            // 6. Persist final state
            saga.setStatus(result.isSuccess() ? SagaStatus.COMPLETED : SagaStatus.FAILED);
            saga.setResultPayload(toJson(result));
            saga.setFailureReason(result.isSuccess() ? null : result.getReason());
            saga.setUpdatedAt(LocalDateTime.now());
            sagaStateRepository.save(saga);

            log.info("✅ [PaymentSaga] saga={} paymentId={} status={}", sagaId, paymentId, saga.getStatus());
            return toResponse(sagaId, paymentId, result);

        } catch (TimeoutException e) {
            pending.remove(paymentId);
            saga.setStatus(SagaStatus.TIMEOUT);
            saga.setFailureReason("No reply received within " + timeoutSeconds + "s");
            saga.setUpdatedAt(LocalDateTime.now());
            sagaStateRepository.save(saga);
            log.error("⏱ [PaymentSaga] saga={} paymentId={} TIMEOUT after {}s", sagaId, paymentId, timeoutSeconds);
            throw new SagaTimeoutException(paymentId, timeoutSeconds);
        } catch (Exception e) {
            pending.remove(paymentId);
            saga.setStatus(SagaStatus.FAILED);
            saga.setFailureReason(e.getMessage());
            saga.setUpdatedAt(LocalDateTime.now());
            sagaStateRepository.save(saga);
            log.error("✗ [PaymentSaga] saga={} error: {}", sagaId, e.getMessage());
            throw new RuntimeException("Saga failed for payment " + paymentId, e);
        }
    }

    // Called by SolaceBindingConfig on banking/v1/payment/completed
    public void onPaymentCompleted(PaymentCompletedEvent event) {
        CompletableFuture<PaymentResult> f = pending.remove(event.getPaymentId());
        if (f != null) {
            log.info("◀ [PaymentSaga] received COMPLETED for paymentId={}", event.getPaymentId());
            f.complete(PaymentResult.success(event));
        }
    }

    // Called by SolaceBindingConfig on banking/v1/payment/failed
    public void onPaymentFailed(PaymentFailedEvent event) {
        CompletableFuture<PaymentResult> f = pending.remove(event.getPaymentId());
        if (f != null) {
            log.info("◀ [PaymentSaga] received FAILED for paymentId={} reason={}", event.getPaymentId(), event.getReason());
            f.complete(PaymentResult.failure(event));
        }
    }

    private PaymentSagaResponse toResponse(String sagaId, String paymentId, PaymentResult result) {
        return PaymentSagaResponse.builder()
                .sagaId(sagaId)
                .paymentId(paymentId)
                .status(result.isSuccess() ? "COMPLETED" : "FAILED")
                .failureReason(result.getReason())
                .amount(result.getAmount())
                .fromNewBalance(result.getFromNewBalance())
                .toNewBalance(result.getToNewBalance())
                .completedAt(LocalDateTime.now())
                .build();
    }

    private String toJson(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (Exception e) {
            return "{}";
        }
    }
}
