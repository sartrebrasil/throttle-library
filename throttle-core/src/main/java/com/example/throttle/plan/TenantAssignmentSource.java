package com.example.throttle.plan;

import com.example.throttle.model.TenantId;

import java.util.Optional;
import java.util.concurrent.CompletionStage;

/**
 * Origem do plano e dos overrides de um tenant (propriedades, banco, serviço...).
 * Pode ser lenta: o {@link CachingPlanProvider} garante que o caminho da requisição só toca no cache.
 * Implementações bloqueantes devem executar em um executor próprio, nunca no event loop.
 */
public interface TenantAssignmentSource {

    CompletionStage<Optional<TenantAssignment>> find(TenantId tenant);
}
