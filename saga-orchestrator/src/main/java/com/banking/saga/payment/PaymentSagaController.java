package com.banking.saga.payment;

import com.banking.saga.payment.dto.CreatePaymentRequest;
import com.banking.saga.payment.dto.PaymentSagaResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/payments")
@RequiredArgsConstructor
@Slf4j
public class PaymentSagaController {

    private final PaymentSagaOrchestrator orchestrator;

    @PostMapping
    public ResponseEntity<?> initiatePayment(@Valid @RequestBody CreatePaymentRequest request) {
        try {
            PaymentSagaResponse response = orchestrator.orchestrate(request);
            HttpStatus status = "COMPLETED".equals(response.getStatus())
                    ? HttpStatus.OK
                    : HttpStatus.UNPROCESSABLE_ENTITY;
            return ResponseEntity.status(status).body(response);
        } catch (SagaTimeoutException e) {
            return ResponseEntity.status(HttpStatus.GATEWAY_TIMEOUT)
                    .body(Map.of("error", "payment-timeout", "message", e.getMessage()));
        }
    }
}
