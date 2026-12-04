package com.example.throttle.http;

import com.example.throttle.model.TenantId;
import com.example.throttle.plan.PlanNotFoundException;
import com.example.throttle.plan.PlanProvider;
import com.example.throttle.plan.RemotePlan;
import com.example.throttle.plan.RemotePlans;
import com.example.throttle.plan.ResolvedPlan;
import org.springframework.http.MediaType;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/** Lê o plano efetivo em {@code GET /internal/throttle/...} no serviço de cadastro. */
public final class HttpPlanProvider implements PlanProvider {

    public static final Duration DEFAULT_REQUEST_TIMEOUT = Duration.ofSeconds(3);

    private final RestClient client;
    private final Executor executor;
    private final Duration requestTimeout;

    public HttpPlanProvider(RestClient client, Executor executor) {
        this(client, executor, DEFAULT_REQUEST_TIMEOUT);
    }

    public HttpPlanProvider(RestClient client, Executor executor, Duration requestTimeout) {
        this.client = client;
        this.executor = executor;
        this.requestTimeout = requestTimeout;
    }

    @Override
    public CompletionStage<ResolvedPlan> resolve(TenantId tenant) {
        return fetch(() -> RemotePlans.to(client.get()
                .uri("/internal/throttle/tenants/{tenantId}", tenant.value())
                .retrieve()
                .body(RemotePlan.class)));
    }

    @Override
    public CompletionStage<ResolvedPlan> defaultPlan(String planName) {
        return fetch(() -> RemotePlans.to(client.get()
                .uri(builder -> builder.path("/internal/throttle/plans/default").queryParam("name", planName).build())
                .retrieve()
                .body(RemotePlan.class)));
    }

    private CompletionStage<ResolvedPlan> fetch(Supplier<ResolvedPlan> call) {
        CompletableFuture<ResolvedPlan> future = CompletableFuture.supplyAsync(() -> {
            try {
                return call.get();
            } catch (HttpClientErrorException.NotFound e) {
                // só o 404 do serviço de cadastro (application/problem+json) é "sem plano"; um 404 de rota errada, de ingress ou de gateway é falha de leitura
                var type = e.getResponseHeaders() == null ? null : e.getResponseHeaders().getContentType();
                if (type != null && MediaType.APPLICATION_PROBLEM_JSON.isCompatibleWith(type)) {
                    throw new PlanNotFoundException("plano não encontrado", e);
                }
                throw e;
            }
        }, executor);
        if (requestTimeout != null && !requestTimeout.isZero() && !requestTimeout.isNegative()) {
            future.orTimeout(requestTimeout.toMillis(), TimeUnit.MILLISECONDS);
        }
        return future;
    }
}
