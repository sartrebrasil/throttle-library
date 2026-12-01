package com.example.throttle.admin.audit;

/** Registro de quem mudou o quê. Deve ser chamado dentro da transação da mudança. */
public interface AuditLog {

    AuditLog NOOP = (action, entityType, entityId, tenantId, details) -> {
    };

    /**
     * @param tenantId tenant afetado, ou {@code null} quando a mudança é de catálogo
     * @param details  resumo curto e legível da mudança (sem segredos)
     */
    void record(String action, String entityType, String entityId, String tenantId, String details);
}
