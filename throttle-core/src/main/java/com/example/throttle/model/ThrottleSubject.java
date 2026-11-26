package com.example.throttle.model;

/** Identidades já resolvidas de quem fez a requisição. Qualquer campo pode ser nulo. */
public record ThrottleSubject(TenantId tenant, String user, String ip, String clientId) {

    /** Identificador usado como chave para o escopo, ou null se não estiver disponível. */
    public String idFor(Scope scope) {
        return switch (scope) {
            case TENANT -> tenant == null ? null : tenant.value();
            case USER -> user;
            case IP -> ip;
        };
    }
}
