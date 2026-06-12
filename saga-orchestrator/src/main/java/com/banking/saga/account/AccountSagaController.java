package com.banking.saga.account;

import com.banking.saga.account.dto.AccountSagaResponse;
import com.banking.saga.account.dto.CloseAccountRequest;
import com.banking.saga.account.dto.CreateAccountRequest;
import com.banking.saga.payment.SagaTimeoutException;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequiredArgsConstructor
public class AccountSagaController {

    private final AccountSagaOrchestrator orchestrator;

    @PostMapping("/api/accounts")
    public ResponseEntity<?> createAccount(@Valid @RequestBody CreateAccountRequest request) {
        try {
            AccountSagaResponse response = orchestrator.orchestrateCreate(request);
            return ResponseEntity.status(HttpStatus.CREATED).body(response);
        } catch (SagaTimeoutException e) {
            return ResponseEntity.status(HttpStatus.GATEWAY_TIMEOUT)
                    .body(Map.of("error", "account-create-timeout", "message", e.getMessage()));
        }
    }

    @PostMapping("/api/accounts/{id}/close")
    public ResponseEntity<?> closeAccount(@PathVariable String id,
                                          @Valid @RequestBody CloseAccountRequest request) {
        try {
            AccountSagaResponse response = orchestrator.orchestrateClose(id, request);
            return ResponseEntity.ok(response);
        } catch (SagaTimeoutException e) {
            return ResponseEntity.status(HttpStatus.GATEWAY_TIMEOUT)
                    .body(Map.of("error", "account-close-timeout", "message", e.getMessage()));
        }
    }
}
