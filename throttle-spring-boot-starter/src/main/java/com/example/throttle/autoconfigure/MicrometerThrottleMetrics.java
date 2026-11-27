package com.example.throttle.autoconfigure;

import com.example.throttle.model.LimitType;
import com.example.throttle.model.Outcome;
import com.example.throttle.model.Scope;
import com.example.throttle.spi.ThrottleMetrics;
import io.micrometer.core.instrument.MeterRegistry;

/**
 * Métricas Micrometer:
 * {@code throttle.decisions{policy,limitType,scope,outcome}}, {@code throttle.quota.excess{policy,scope}},
 * {@code throttle.store.errors{operation}} e {@code throttle.ceiling.usage_ratio{policy,limitType,scope}}.
 */
final class MicrometerThrottleMetrics implements ThrottleMetrics {

    private final MeterRegistry registry;

    MicrometerThrottleMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    @Override
    public void decision(String policy, LimitType type, Scope scope, Outcome outcome) {
        registry.counter("throttle.decisions", "policy", policy, "limitType", type.name(),
                "scope", scope.name(), "outcome", outcome.name()).increment();
    }

    @Override
    public void quotaExcess(String policy, Scope scope, long units) {
        registry.counter("throttle.quota.excess", "policy", policy, "scope", scope.name()).increment(units);
    }

    @Override
    public void storeError(String operation) {
        registry.counter("throttle.store.errors", "operation", operation).increment();
    }

    @Override
    public void ceilingRatio(String policy, LimitType type, Scope scope, double ratio) {
        registry.summary("throttle.ceiling.usage_ratio", "policy", policy, "limitType", type.name(),
                "scope", scope.name()).record(ratio);
    }
}
