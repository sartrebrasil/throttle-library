package com.example.throttle.plan;

/** Catálogo de planos visto pelo motor. A implementação JDBC pode recarregar no TTL. */
public interface PlanCatalogSource {

    PlanCatalog current();

    /**
     * Chave no catálogo do plano default ({@code throttle.default-plan}).
     * No YAML a chave é o código ({@code free}). No JDBC é {@code código@versão} da versão ACTIVE.
     */
    String defaultKey();
}
