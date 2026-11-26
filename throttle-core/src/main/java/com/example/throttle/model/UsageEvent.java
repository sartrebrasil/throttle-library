package com.example.throttle.model;

import java.time.Instant;
import java.util.UUID;

/** Evento de uso para billing. Contrato descrito na seção 10.2 do documento de design. */
public record UsageEvent(String eventId, UsageEventType eventType, String tenantId, String clientId, String userId,
                         String policy, LimitType limitType, Scope scope, String period,
                         long contracted, long observed, long excessUnits,
                         Instant occurredAt, String correlationId, String compensates) {

    public static UsageEvent quotaExceeded(ThrottleSubject s, String policy, Scope scope, String period,
                                           long contracted, long observed, long excess,
                                           Instant at, String correlationId) {
        return new UsageEvent(UUID.randomUUID().toString(), UsageEventType.QUOTA_EXCEEDED,
                s.tenant() == null ? null : s.tenant().value(), s.clientId(), s.user(),
                policy, LimitType.QUOTA, scope, period, contracted, observed, excess, at, correlationId, null);
    }

    /** Evento que desfaz um excedente já registrado (requisição falhou depois de contabilizada). */
    public UsageEvent compensation(Instant at) {
        return new UsageEvent(UUID.randomUUID().toString(), UsageEventType.COMPENSATION, tenantId, clientId, userId,
                policy, limitType, scope, period, contracted, observed, excessUnits, at, correlationId, eventId);
    }

    public static UsageEvent documentProcessed(String tenantId, String resource, long units, String period,
                                               Instant at, String correlationId) {
        return new UsageEvent(UUID.randomUUID().toString(), UsageEventType.DOCUMENT_PROCESSED, tenantId, null, null,
                resource, null, null, period, 0, units, 0, at, correlationId, null);
    }
}
