package com.banking.gateway.fallback;

import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ServerWebExchange;

import java.util.Map;

@RestController
@Slf4j
public class FallbackController {

    @RequestMapping("/fallback/account-service")
    public ResponseEntity<?> accountFallback(ServerWebExchange exchange) {
        return fallback("account-service", exchange);
    }

    @RequestMapping("/fallback/payment-service")
    public ResponseEntity<?> paymentFallback(ServerWebExchange exchange) {
        return fallback("payment-service", exchange);
    }

    @RequestMapping("/fallback/notification-service")
    public ResponseEntity<?> notificationFallback(ServerWebExchange exchange) {
        return fallback("notification-service", exchange);
    }

    @RequestMapping("/fallback/saga-orchestrator")
    public ResponseEntity<?> sagaFallback(ServerWebExchange exchange) {
        return fallback("saga-orchestrator", exchange);
    }

    private ResponseEntity<?> fallback(String service, ServerWebExchange exchange) {
        log.warn("[CircuitBreaker] Fallback triggered for service={} path={}",
                service, exchange.getRequest().getURI().getPath());
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of(
                "error", "service-unavailable",
                "service", service,
                "message", "The service is temporarily unavailable. Please try again shortly."
        ));
    }
}
