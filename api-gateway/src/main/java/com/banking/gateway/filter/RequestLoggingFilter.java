package com.banking.gateway.filter;

import lombok.extern.slf4j.Slf4j;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

@Component
@Slf4j
public class RequestLoggingFilter implements GlobalFilter, Ordered {

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        ServerHttpRequest request = exchange.getRequest();
        long start = System.currentTimeMillis();
        String requestId = java.util.UUID.randomUUID().toString().substring(0, 8);

        // Inject request ID so it propagates to downstream services
        ServerHttpRequest mutated = request.mutate()
                .header("X-Request-Id", requestId)
                .build();

        log.info("[Gateway] → {} {} requestId={} user={}",
                request.getMethod(),
                request.getURI().getPath(),
                requestId,
                request.getHeaders().getFirst("X-User-Id"));

        return chain.filter(exchange.mutate().request(mutated).build())
                .doFinally(signal -> {
                    long latency = System.currentTimeMillis() - start;
                    log.info("[Gateway] ← {} {} status={} latencyMs={} requestId={}",
                            request.getMethod(),
                            request.getURI().getPath(),
                            exchange.getResponse().getStatusCode(),
                            latency,
                            requestId);
                });
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE;
    }
}
