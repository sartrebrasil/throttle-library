package com.example.throttle.web.reactive;

import com.example.throttle.annotation.ThrottleAnnotations;
import com.example.throttle.annotation.EndpointPolicyKeys;
import com.example.throttle.annotation.ThrottlePolicy;
import com.example.throttle.annotation.Throttled;
import com.example.throttle.engine.Decision;
import com.example.throttle.engine.ThrottleEngine;
import com.example.throttle.http.ThrottleHttp;
import com.example.throttle.model.ThrottleRequest;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.reactive.result.method.annotation.RequestMappingHandlerMapping;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.reactive.result.method.RequestMappingInfo;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.lang.reflect.Method;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Aplica {@link Throttled} em controllers anotados do WebFlux.
 *
 * <p>Descobre o handler com o {@link RequestMappingHandlerMapping} (o {@code WebFilter} roda antes do
 * {@code DispatcherHandler}). Deve ficar DEPOIS do filtro de segurança do Spring Security
 * (que usa a ordem -100) para as claims do token já estarem no contexto reativo.
 * A liberação das vagas ocorre no {@code doFinally}, cobrindo sucesso, erro e cancelamento.
 *
 * <p>Endpoints funcionais ({@code RouterFunction}) não têm {@code HandlerMethod}: use {@code ThrottleService}.
 */
public final class ThrottleWebFilter implements WebFilter, Ordered {

    private final ThrottleEngine engine;
    private final RequestMappingHandlerMapping handlerMapping;
    private final ReactiveClaimsExtractor claims;
    private final int order;
    private final ConcurrentHashMap<HandlerKey, Optional<ThrottlePolicy>> policies = new ConcurrentHashMap<>();

    public ThrottleWebFilter(ThrottleEngine engine, RequestMappingHandlerMapping handlerMapping,
                             ReactiveClaimsExtractor claims, int order) {
        this.engine = engine;
        this.handlerMapping = handlerMapping;
        this.claims = claims;
        this.order = order;
    }

    @Override
    public int getOrder() {
        return order;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        // Não use switchIfEmpty aqui: um Mono<Void> completa vazio e reexecutaria a cadeia.
        return policyOf(exchange).flatMap(policy ->
                policy.isEmpty() ? chain.filter(exchange) : throttled(exchange, chain, policy.get()));
    }

    private Mono<Optional<ThrottlePolicy>> policyOf(ServerWebExchange exchange) {
        return handlerMapping.getHandler(exchange)
                .onErrorResume(e -> Mono.empty()) // 404/405: o dispatcher decide
                .map(handler -> handler instanceof HandlerMethod hm
                        ? lookup(hm)
                        : Optional.<ThrottlePolicy>empty())
                .defaultIfEmpty(Optional.empty());
    }

    private Optional<ThrottlePolicy> lookup(HandlerMethod handlerMethod) {
        HandlerKey handlerKey = new HandlerKey(handlerMethod.getBeanType(), handlerMethod.getMethod());
        return policies.computeIfAbsent(handlerKey, ignored -> {
            Throttled annotation = AnnotatedElementUtils.findMergedAnnotation(handlerMethod.getMethod(), Throttled.class);
            if (annotation == null) {
                annotation = AnnotatedElementUtils.findMergedAnnotation(handlerMethod.getBeanType(), Throttled.class);
            }
            if (annotation == null) {
                return Optional.empty();
            }
            ThrottlePolicy parsed = ThrottleAnnotations.parse(annotation);
            return parsed.policy().isBlank()
                    ? Optional.of(parsed.named(endpointPolicy(handlerMethod)))
                    : Optional.of(parsed);
        });
    }

    private String endpointPolicy(HandlerMethod handlerMethod) {
        var mappings = handlerMapping.getHandlerMethods().entrySet().stream()
                .filter(e -> sameHandler(e.getValue(), handlerMethod))
                .toList();
        if (mappings.size() != 1) {
            throw new IllegalStateException("@Throttled sem policy exige um único path para "
                    + handlerMethod.getMethod());
        }
        RequestMappingInfo mapping = mappings.getFirst().getKey();
        var patterns = mapping.getPatternsCondition().getPatterns().stream()
                .map(Object::toString)
                .toList();
        if (mapping.getMethodsCondition().getMethods().size() != 1) {
            throw new IllegalStateException("@Throttled sem policy exige um único verbo e path para "
                    + handlerMethod.getMethod());
        }
        RequestMethod method = mapping.getMethodsCondition().getMethods().iterator().next();
        var keys = patterns.stream()
                .map(pattern -> EndpointPolicyKeys.of(method.name(), pattern))
                .distinct()
                .toList();
        if (keys.size() != 1) {
            throw new IllegalStateException("@Throttled sem policy exige um único verbo e path para "
                    + handlerMethod.getMethod());
        }
        return keys.getFirst();
    }

    private static boolean sameHandler(HandlerMethod left, HandlerMethod right) {
        return left.getMethod().equals(right.getMethod())
                && left.getBeanType().equals(right.getBeanType());
    }

    private record HandlerKey(Class<?> beanType, Method method) {
    }

    private Mono<Void> throttled(ServerWebExchange exchange, WebFilterChain chain, ThrottlePolicy policy) {
        return claims.extract(exchange)
                .flatMap(c -> Mono.fromCompletionStage(() ->
                        engine.evaluate(policy.policy(), policy.limits(), toRequest(exchange, c))))
                .flatMap(decision -> decision.isRejected()
                        ? reject(exchange, decision)
                        : proceed(exchange, chain, decision, policy));
    }

    private Mono<Void> proceed(ServerWebExchange exchange, WebFilterChain chain, Decision decision, ThrottlePolicy policy) {
        ThrottleHttp.headers(decision).forEach((k, v) -> exchange.getResponse().getHeaders().set(k, v));
        AtomicBoolean failed = new AtomicBoolean();
        return chain.filter(exchange)
                .doOnError(e -> failed.set(true))
                .doFinally(signal -> {
                    HttpStatusCode status = exchange.getResponse().getStatusCode();
                    decision.complete(failed.get() || (status != null && policy.refunds(status.value())));
                });
    }

    private Mono<Void> reject(ServerWebExchange exchange, Decision decision) {
        ServerHttpResponse response = exchange.getResponse();
        response.setStatusCode(HttpStatusCode.valueOf(ThrottleHttp.status(decision.rejection())));
        ThrottleHttp.headers(decision).forEach((k, v) -> response.getHeaders().set(k, v));
        response.getHeaders().setContentType(MediaType.APPLICATION_PROBLEM_JSON);
        byte[] body = ThrottleHttp.problemJson(decision.rejection()).getBytes(StandardCharsets.UTF_8);
        response.getHeaders().setContentLength(body.length);
        return response.writeWith(Mono.just(response.bufferFactory().wrap(body)));
    }

    private static ThrottleRequest toRequest(ServerWebExchange exchange, Map<String, Object> claims) {
        ServerHttpRequest request = exchange.getRequest();
        InetSocketAddress remote = request.getRemoteAddress();
        String address = remote == null ? null
                : remote.getAddress() != null ? remote.getAddress().getHostAddress() : remote.getHostString();
        return new ThrottleRequest(request.getMethod().name(), request.getPath().value(), address,
                new LinkedHashMap<>(request.getHeaders().asMultiValueMap()), claims);
    }
}
