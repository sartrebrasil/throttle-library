package com.example.throttle.plan;

/** Catálogo de planos visto pelo motor. A implementação JDBC pode recarregar no TTL. */
public interface PlanCatalogSource {

    PlanCatalog current();

    /**
     * Chave no catálogo do plano default ({@code throttle.default-plan}).
     * No YAML a chave é o código ({@code free}). No JDBC é {@code código@versão} da versão ACTIVE.
     */
    String defaultKey();

    /** Resolve um código de plano (ex.: {@code basic}) ou chave já qualificada ({@code basic@1}) para a chave do catálogo. */
    default String resolveKey(String codeOrKey) {
        return current().contains(codeOrKey) ? codeOrKey : codeOrKey;
    }
}
