package com.example.throttle.web.reactive;

import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.AbstractOAuth2TokenAuthenticationToken;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.Map;

/**
 * Lê as claims do token já validado pelo Spring Security a partir do contexto reativo.
 * Só é carregada quando {@code spring-security-oauth2-resource-server} está no classpath.
 */
public final class JwtReactiveClaimsExtractor implements ReactiveClaimsExtractor {

    @Override
    public Mono<Map<String, Object>> extract(ServerWebExchange exchange) {
        return ReactiveSecurityContextHolder.getContext()
                .map(context -> context.getAuthentication())
                .filter(auth -> auth instanceof AbstractOAuth2TokenAuthenticationToken<?>)
                .map(auth -> ((AbstractOAuth2TokenAuthenticationToken<?>) auth).getTokenAttributes())
                .defaultIfEmpty(Map.<String, Object>of());
    }
}
