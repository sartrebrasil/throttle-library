package com.example.throttle.web.servlet;

import com.example.throttle.annotation.ThrottleAnnotations;
import com.example.throttle.annotation.ThrottlePolicy;
import com.example.throttle.annotation.Throttled;
import com.example.throttle.annotation.EndpointPolicyKeys;
import com.example.throttle.engine.Decision;
import com.example.throttle.engine.ThrottleEngine;
import com.example.throttle.http.ThrottleHttp;
import com.example.throttle.model.ThrottleRequest;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.springframework.web.servlet.AsyncHandlerInterceptor;

import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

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
    static final String POLICY_ATTRIBUTE = ThrottleInterceptor.class.getName() + ".POLICY";
    static final String REFUND_ATTRIBUTE = ThrottleInterceptor.class.getName() + ".REFUND";

    /**
     * O handler diz que esta requisição, apesar do status, não gastou a cota (o reenvio idempotente, que responde 200 como o documento novo
     * da emissão síncrona): a unidade volta ao fim da resposta. A taxa não volta.
     */
    public static void markNotCounted(HttpServletRequest request) {
        request.setAttribute(REFUND_ATTRIBUTE, Boolean.TRUE);
    }

    private final ThrottleEngine engine;
    private final ServletClaimsExtractor claims;
    private final Supplier<RequestMappingHandlerMapping> handlerMapping;
    private final ThrottleRejectionHandler rejections;
    private final boolean refundsEnabled;
    private static final System.Logger LOG = System.getLogger(ThrottleInterceptor.class.getName());
    private final ConcurrentHashMap<HandlerKey, Optional<ThrottlePolicy>> policies = new ConcurrentHashMap<>();

    public ThrottleInterceptor(ThrottleEngine engine, ServletClaimsExtractor claims) {
        this(engine, claims, (Supplier<RequestMappingHandlerMapping>) () -> null);
    }

    public ThrottleInterceptor(ThrottleEngine engine, ServletClaimsExtractor claims,
                               RequestMappingHandlerMapping handlerMapping) {
        this(engine, claims, () -> handlerMapping);
    }

    public ThrottleInterceptor(ThrottleEngine engine, ServletClaimsExtractor claims,
                               Supplier<RequestMappingHandlerMapping> handlerMapping) {
        this(engine, claims, handlerMapping, ThrottleRejectionHandler.PROBLEM_JSON);
    }

    public ThrottleInterceptor(ThrottleEngine engine, ServletClaimsExtractor claims,
                               Supplier<RequestMappingHandlerMapping> handlerMapping, ThrottleRejectionHandler rejections) {
        this(engine, claims, handlerMapping, rejections, true);
    }

    /** @param refundsEnabled {@code throttle.usage.compensate-on-error}: sem ele {@code countOn} e {@code markNotCounted} não devolvem nada */
    public ThrottleInterceptor(ThrottleEngine engine, ServletClaimsExtractor claims,
                               Supplier<RequestMappingHandlerMapping> handlerMapping, ThrottleRejectionHandler rejections,
                               boolean refundsEnabled) {
        this.refundsEnabled = refundsEnabled;
        this.engine = engine;
        this.claims = claims;
        this.handlerMapping = handlerMapping;
        this.rejections = rejections;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        if (!(handler instanceof HandlerMethod handlerMethod) || request.getAttribute(DECISION_ATTRIBUTE) != null) {
            return true;
        }
        HandlerKey handlerKey = new HandlerKey(handlerMethod.getBeanType(), handlerMethod.getMethod());
        Optional<ThrottlePolicy> policy = policies.computeIfAbsent(handlerKey, ignored -> lookup(handlerMethod));
        if (policy.isEmpty()) {
            return true;
        }
        ThrottleRequest throttleRequest = new ThrottleRequest(request.getMethod(), request.getRequestURI(),
                request.getRemoteAddr(), headersOf(request), claims.extract(request));
        Decision decision = engine.evaluate(policy.get().policy(), policy.get().limits(), throttleRequest)
                .toCompletableFuture().join();

        ThrottleHttp.headers(decision).forEach(response::setHeader);
        if (decision.isRejected()) {
            rejections.reject(request, response, decision.rejection());
            return false;
        }
        request.setAttribute(DECISION_ATTRIBUTE, decision);
        request.setAttribute(POLICY_ATTRIBUTE, policy.get());
        return true;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler, Exception ex) {
        Object decision = request.getAttribute(DECISION_ATTRIBUTE);
        if (decision instanceof Decision d) {
            // 5xx ou exceção devolvem a unidade da cota; com countOn, também todo status fora dele
            boolean refund = ex != null || request.getAttribute(REFUND_ATTRIBUTE) != null
                    || (request.getAttribute(POLICY_ATTRIBUTE) instanceof ThrottlePolicy p
                    ? p.refunds(response.getStatus()) : response.getStatus() >= 500);
            d.complete(refund);
        }
    }

    private Optional<ThrottlePolicy> lookup(HandlerMethod handlerMethod) {
        Throttled annotation = AnnotatedElementUtils.findMergedAnnotation(handlerMethod.getMethod(), Throttled.class);
        if (annotation == null) {
            annotation = AnnotatedElementUtils.findMergedAnnotation(handlerMethod.getBeanType(), Throttled.class);
        }
        if (annotation == null) {
            return Optional.empty();
        }
        ThrottlePolicy parsed = ThrottleAnnotations.parse(annotation);
        if (!parsed.countOn().isEmpty() && !refundsEnabled) {
            LOG.log(System.Logger.Level.WARNING, "@Throttled com countOn em {0}, mas throttle.usage.compensate-on-error está desligado: a cota nunca será devolvida",
                    handlerMethod.getMethod());
        }
        if (!parsed.policy().isBlank()) {
            return Optional.of(parsed);
        }
        RequestMappingHandlerMapping mapping = handlerMapping.get();
        if (mapping == null) {
            throw new IllegalStateException("policy vazio exige RequestMappingHandlerMapping");
        }
        return Optional.of(parsed.named(endpointPolicy(mapping, handlerMethod)));
    }

    private String endpointPolicy(RequestMappingHandlerMapping mapping, HandlerMethod handlerMethod) {
        var mappings = mapping.getHandlerMethods().entrySet().stream()
                .filter(e -> sameHandler(e.getValue(), handlerMethod))
                .toList();
        if (mappings.size() != 1) {
            throw new IllegalStateException("@Throttled sem policy exige um único path para "
                    + handlerMethod.getMethod());
        }
        RequestMappingInfo mappingInfo = mappings.getFirst().getKey();
        if (mappingInfo.getMethodsCondition().getMethods().size() != 1) {
            throw new IllegalStateException("@Throttled sem policy exige um único verbo e path para "
                    + handlerMethod.getMethod());
        }
        RequestMethod method = mappingInfo.getMethodsCondition().getMethods().iterator().next();
        var keys = mappingInfo.getPatternValues().stream()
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

    private static Map<String, List<String>> headersOf(HttpServletRequest request) {
        Map<String, List<String>> headers = new LinkedHashMap<>();
        for (String name : Collections.list(request.getHeaderNames())) {
            headers.put(name, Collections.list(request.getHeaders(name)));
        }
        return headers;
    }
}
