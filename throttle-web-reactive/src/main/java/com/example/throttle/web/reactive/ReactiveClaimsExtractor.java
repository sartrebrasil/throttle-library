package com.example.throttle.web.reactive;

import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.Map;

/** Extrai as claims do token da requisição atual, sem bloquear. */
@FunctionalInterface
public interface ReactiveClaimsExtractor {

    ReactiveClaimsExtractor NONE = exchange -> Mono.just(Map.of());

    Mono<Map<String, Object>> extract(ServerWebExchange exchange);
}
