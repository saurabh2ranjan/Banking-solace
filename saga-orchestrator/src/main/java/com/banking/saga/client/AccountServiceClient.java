package com.banking.saga.client;

import com.banking.saga.account.dto.CloseAccountRequest;
import com.banking.saga.account.dto.CreateAccountRequest;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
@Slf4j
public class AccountServiceClient {

    private final RestClient restClient;

    public AccountServiceClient(@Value("${app.services.account-service-url}") String baseUrl) {
        this.restClient = RestClient.builder()
                .baseUrl(baseUrl)
                .build();
    }

    /**
     * Creates an account in account-service and triggers AccountCreatedEvent.
     * Returns the generated accountId used as correlation key for the saga.
     */
    public String createAccount(CreateAccountRequest request) {
        log.debug("[AccountServiceClient] POST /api/accounts customer={}", request.getCustomerName());

        JsonNode response = restClient.post()
                .uri("/api/accounts")
                .contentType(MediaType.APPLICATION_JSON)
                .body(request)
                .retrieve()
                .body(JsonNode.class);

        String accountId = response.path("id").asText();
        log.debug("[AccountServiceClient] accountId={}", accountId);
        return accountId;
    }

    /**
     * Closes an account in account-service and triggers AccountClosedEvent.
     */
    public void closeAccount(String accountId, CloseAccountRequest request) {
        log.debug("[AccountServiceClient] POST /api/accounts/{}/close", accountId);

        restClient.post()
                .uri("/api/accounts/{id}/close", accountId)
                .contentType(MediaType.APPLICATION_JSON)
                .body(request)
                .retrieve()
                .toBodilessEntity();
    }
}
