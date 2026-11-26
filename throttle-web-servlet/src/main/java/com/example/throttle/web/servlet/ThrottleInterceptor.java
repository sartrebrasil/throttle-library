package com.example.throttle.web.servlet;

import com.example.throttle.annotation.ThrottleAnnotations;
import com.example.throttle.annotation.ThrottlePolicy;
import com.example.throttle.annotation.Throttled;
import com.example.throttle.engine.Decision;
import com.example.throttle.engine.ThrottleEngine;
import com.example.throttle.http.ThrottleHttp;
import com.example.throttle.model.ThrottleRequest;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.AsyncHandlerInterceptor;

import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Aplica {@link Throttled} em endpoints Spring MVC.
 *
 * <p>Roda dentro do {@code DispatcherServlet}, portanto depois da cadeia de segurança (as claims do token já
 * existem). Em requisições assíncronas ({@code DeferredResult}, {@code Callable}) o {@code preHandle} é chamado de
 * novo no re-dispatch: o atributo da decisão impede reavaliar, e a liberação só acontece em
 * {@code afterCompletion}, quando a resposta termina de fato.
 */
public final class ThrottleInterceptor implements AsyncHandlerInterceptor {

    static final String DECISION_ATTRIBUTE = ThrottleInterceptor.class.getName() + ".DECISION";

    private final ThrottleEngine engine;
    private final ServletClaimsExtractor claims;
    private final ConcurrentHashMap<Method, Optional<ThrottlePolicy>> policies = new ConcurrentHashMap<>();

    public ThrottleInterceptor(ThrottleEngine engine, ServletClaimsExtractor claims) {
        this.engine = engine;
        this.claims = claims;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        if (!(handler instanceof HandlerMethod handlerMethod) || request.getAttribute(DECISION_ATTRIBUTE) != null) {
            return true;
        }
        Optional<ThrottlePolicy> policy = policies.computeIfAbsent(handlerMethod.getMethod(), m -> lookup(handlerMethod));
        if (policy.isEmpty()) {
            return true;
        }

        ThrottleRequest throttleRequest = new ThrottleRequest(request.getMethod(), request.getRequestURI(),
                request.getRemoteAddr(), headersOf(request), claims.extract(request));
        Decision decision = engine.evaluate(policy.get().policy(), policy.get().limits(), throttleRequest)
                .toCompletableFuture().join();

        ThrottleHttp.headers(decision).forEach(response::setHeader);
        if (decision.isRejected()) {
            response.setStatus(ThrottleHttp.status(decision.rejection()));
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.setContentType(ThrottleHttp.PROBLEM_JSON);
            response.getWriter().write(ThrottleHttp.problemJson(decision.rejection()));
            return false;
        }
        request.setAttribute(DECISION_ATTRIBUTE, decision);
        return true;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler, Exception ex) {
        Object decision = request.getAttribute(DECISION_ATTRIBUTE);
        if (decision instanceof Decision d) {
            d.complete(ex != null || response.getStatus() >= 500);
        }
    }

    private static Optional<ThrottlePolicy> lookup(HandlerMethod handlerMethod) {
        Throttled annotation = AnnotatedElementUtils.findMergedAnnotation(handlerMethod.getMethod(), Throttled.class);
        if (annotation == null) {
            annotation = AnnotatedElementUtils.findMergedAnnotation(handlerMethod.getBeanType(), Throttled.class);
        }
        return Optional.ofNullable(annotation).map(ThrottleAnnotations::parse);
    }

    private static Map<String, List<String>> headersOf(HttpServletRequest request) {
        Map<String, List<String>> headers = new LinkedHashMap<>();
        for (String name : Collections.list(request.getHeaderNames())) {
            headers.put(name, Collections.list(request.getHeaders(name)));
        }
        return headers;
    }
}
