package com.example.throttle.spi;

import com.example.throttle.model.LimitType;
import com.example.throttle.model.Outcome;
import com.example.throttle.model.Scope;

/** Ponto de observabilidade sem dependência de Micrometer; a autoconfiguração fornece a implementação. */
public interface ThrottleMetrics {

    ThrottleMetrics NOOP = new ThrottleMetrics() {
    };

    default void decision(String policy, LimitType type, Scope scope, Outcome outcome) {
    }

    default void quotaExcess(String policy, Scope scope, long units) {
    }

    default void storeError(String operation) {
    }

    /** Proporção usada do teto de segurança (0 a 1+). */
    default void ceilingRatio(String policy, LimitType type, Scope scope, double ratio) {
    }
}
