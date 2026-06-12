package com.banking.saga.client;

import com.banking.saga.payment.dto.CreatePaymentRequest;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
@Slf4j
public class PaymentServiceClient {

    private final RestClient restClient;

    public PaymentServiceClient(@Value("${app.services.payment-service-url}") String baseUrl) {
        this.restClient = RestClient.builder()
                .baseUrl(baseUrl)
                .build();
    }

    /**
     * Creates a payment record in payment-service and triggers PaymentInitiatedEvent.
     * Returns the generated paymentId used as correlation key for the saga.
     */
    public String initiatePayment(CreatePaymentRequest request) {
        log.debug("[PaymentServiceClient] POST /api/payments from={} to={} amount={}",
                request.getFromAccountId(), request.getToAccountId(), request.getAmount());

        JsonNode response = restClient.post()
                .uri("/api/payments")
                .contentType(MediaType.APPLICATION_JSON)
                .body(request)
                .retrieve()
                .body(JsonNode.class);

        String paymentId = response.path("id").asText();
        log.debug("[PaymentServiceClient] paymentId={}", paymentId);
        return paymentId;
    }
}
