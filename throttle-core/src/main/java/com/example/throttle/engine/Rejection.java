package com.example.throttle.engine;

import com.example.throttle.model.LimitType;
import com.example.throttle.model.Scope;

/** Motivo da rejeição. {@code limitType} e {@code scope} podem ser nulos (tenant não resolvido, falha do store). */
public record Rejection(String policy, LimitType limitType, Scope scope, Reason reason, long retryAfterSeconds) {

    public enum Reason { LIMIT, HARD_CEILING, UNRESOLVED_TENANT, TENANT_SUSPENDED, STORE_UNAVAILABLE }
}
