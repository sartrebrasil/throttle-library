package com.example.throttle.plan;

import com.example.throttle.model.TenantId;

import java.util.concurrent.CompletionStage;

/** SPI: plano efetivo de um tenant. Leitura via cache, nunca bloqueante. */
public interface PlanProvider {

    CompletionStage<ResolvedPlan> resolve(TenantId tenant);

    /** Plano por nome, sem tenant (usado quando o tenant não foi resolvido e a política é default-plan). */
    CompletionStage<ResolvedPlan> defaultPlan(String planName);
}
