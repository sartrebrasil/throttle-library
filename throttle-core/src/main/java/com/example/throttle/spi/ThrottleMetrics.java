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

    /** Duração da chamada ao store ({@code rate}, {@code quota} ou {@code concurrency}), com ou sem erro. */
    default void storeLatency(String operation, long nanos) {
    }

    /** Vagas de concorrência em uso <b>nesta instância</b>: {@code +1} ao adquirir, {@code -1} ao liberar. */
    default void concurrencyActive(String policy, Scope scope, int delta) {
    }

    /** Proporção usada do teto de segurança (0 a 1+). */
    default void ceilingRatio(String policy, LimitType type, Scope scope, double ratio) {
    }
}
