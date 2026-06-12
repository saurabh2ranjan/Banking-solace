package com.banking.gateway.config;

import com.banking.gateway.filter.JwtAuthenticationFilter;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.filter.ratelimit.RedisRateLimiter;
import org.springframework.cloud.gateway.filter.ratelimit.KeyResolver;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.cloud.gateway.route.builder.RouteLocatorBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

@Configuration
@RequiredArgsConstructor
public class GatewayRoutesConfig {

    private final JwtAuthenticationFilter jwtFilter;
    private final RedisRateLimiter redisRateLimiter;
    private final KeyResolver userKeyResolver;

    @Value("${app.services.saga-orchestrator-url}")
    private String sagaOrchestratorUrl;

    @Value("${app.services.account-service-url}")
    private String accountServiceUrl;

    @Value("${app.services.payment-service-url}")
    private String paymentServiceUrl;

    @Value("${app.services.notification-service-url}")
    private String notificationServiceUrl;

    @Bean
    public RouteLocator routes(RouteLocatorBuilder builder) {
        return builder.routes()

                // ── WRITE routes → saga-orchestrator ──────────────────────────────

                // POST /api/payments → saga-orchestrator drives PaymentSaga
                .route("saga-payment", r -> r
                        .path("/api/payments")
                        .and().method(HttpMethod.POST)
                        .filters(f -> f
                                .filter(jwtFilter.apply(new Object()))
                                .requestRateLimiter(c -> c
                                        .setRateLimiter(redisRateLimiter)
                                        .setKeyResolver(userKeyResolver))
                                .circuitBreaker(c -> c
                                        .setName("saga-orchestrator")
                                        .setFallbackUri("forward:/fallback/saga-orchestrator")))
                        .uri(sagaOrchestratorUrl))

                // POST /api/accounts → saga-orchestrator drives AccountCreateSaga
                .route("saga-account-create", r -> r
                        .path("/api/accounts")
                        .and().method(HttpMethod.POST)
                        .filters(f -> f
                                .filter(jwtFilter.apply(new Object()))
                                .requestRateLimiter(c -> c
                                        .setRateLimiter(redisRateLimiter)
                                        .setKeyResolver(userKeyResolver))
                                .circuitBreaker(c -> c
                                        .setName("saga-orchestrator")
                                        .setFallbackUri("forward:/fallback/saga-orchestrator")))
                        .uri(sagaOrchestratorUrl))

                // POST /api/accounts/{id}/close → saga-orchestrator drives AccountCloseSaga
                .route("saga-account-close", r -> r
                        .path("/api/accounts/*/close")
                        .and().method(HttpMethod.POST)
                        .filters(f -> f
                                .filter(jwtFilter.apply(new Object()))
                                .requestRateLimiter(c -> c
                                        .setRateLimiter(redisRateLimiter)
                                        .setKeyResolver(userKeyResolver))
                                .circuitBreaker(c -> c
                                        .setName("saga-orchestrator")
                                        .setFallbackUri("forward:/fallback/saga-orchestrator")))
                        .uri(sagaOrchestratorUrl))

                // ── READ routes → direct to services ──────────────────────────────

                // GET /api/accounts/** → account-service
                .route("account-read", r -> r
                        .path("/api/accounts/**")
                        .and().method(HttpMethod.GET)
                        .filters(f -> f
                                .filter(jwtFilter.apply(new Object()))
                                .requestRateLimiter(c -> c
                                        .setRateLimiter(redisRateLimiter)
                                        .setKeyResolver(userKeyResolver))
                                .circuitBreaker(c -> c
                                        .setName("account-service")
                                        .setFallbackUri("forward:/fallback/account-service")))
                        .uri(accountServiceUrl))

                // GET /api/payments/** → payment-service
                .route("payment-read", r -> r
                        .path("/api/payments/**")
                        .and().method(HttpMethod.GET)
                        .filters(f -> f
                                .filter(jwtFilter.apply(new Object()))
                                .requestRateLimiter(c -> c
                                        .setRateLimiter(redisRateLimiter)
                                        .setKeyResolver(userKeyResolver))
                                .circuitBreaker(c -> c
                                        .setName("payment-service")
                                        .setFallbackUri("forward:/fallback/payment-service")))
                        .uri(paymentServiceUrl))

                // GET /api/notifications/** → notification-service
                .route("notification-read", r -> r
                        .path("/api/notifications/**")
                        .and().method(HttpMethod.GET)
                        .filters(f -> f
                                .filter(jwtFilter.apply(new Object()))
                                .requestRateLimiter(c -> c
                                        .setRateLimiter(redisRateLimiter)
                                        .setKeyResolver(userKeyResolver))
                                .circuitBreaker(c -> c
                                        .setName("notification-service")
                                        .setFallbackUri("forward:/fallback/notification-service")))
                        .uri(notificationServiceUrl))

                .build();
    }
}
