package com.example.throttle.plan;

/**
 * Resultado da busca de um tenant no cadastro.
 * {@link Status#UNKNOWN} cai no plano default. {@link Status#SUSPENDED} recusa sem consumir contador.
 */
public record TenantLookup(Status status, TenantAssignment assignment) {

    public enum Status { UNKNOWN, ACTIVE, SUSPENDED }

    public TenantLookup {
        if (status == Status.ACTIVE && assignment == null) {
            throw new IllegalArgumentException("Tenant ativo exige atribuição");
        }
        if (status != Status.ACTIVE && assignment != null) {
            throw new IllegalArgumentException("Atribuição só existe para tenant ativo");
        }
    }

    public static TenantLookup unknown() {
        return new TenantLookup(Status.UNKNOWN, null);
    }

    public static TenantLookup suspended() {
        return new TenantLookup(Status.SUSPENDED, null);
    }

    public static TenantLookup active(TenantAssignment assignment) {
        return new TenantLookup(Status.ACTIVE, assignment);
    }
}
