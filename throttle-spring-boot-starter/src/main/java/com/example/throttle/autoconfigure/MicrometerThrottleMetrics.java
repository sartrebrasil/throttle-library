package com.example.throttle.autoconfigure;

import com.example.throttle.model.LimitType;
import com.example.throttle.model.Outcome;
import com.example.throttle.model.Scope;
import com.example.throttle.spi.ThrottleMetrics;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.IntSupplier;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Métricas Micrometer:
 * {@code throttle.decisions{policy,limitType,scope,outcome}}, {@code throttle.quota.excess{policy,scope}},
 * {@code throttle.store.errors{operation}}, {@code throttle.ceiling.usage_ratio{policy,limitType,scope}},
 * {@code throttle.store.latency{operation}} (timer) e {@code throttle.concurrency.active{policy,scope}} (gauge, por instância).
 * {@code throttle.plan.cache{cache,result=hit|miss|stale}} e {@code throttle.plan.cache.size{cache}}.
 * Nunca há tag de tenant: o id é ilimitado e derrubaria o backend de métricas.
 */
final class MicrometerThrottleMetrics implements ThrottleMetrics {

    private final MeterRegistry registry;
    private final ConcurrentHashMap<String, AtomicInteger> active = new ConcurrentHashMap<>();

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
    public void storeLatency(String operation, long nanos) {
        registry.timer("throttle.store.latency", "operation", operation).record(nanos, TimeUnit.NANOSECONDS);
    }

    @Override
    public void concurrencyActive(String policy, Scope scope, int delta) {
        AtomicInteger gauge = active.computeIfAbsent(policy + "|" + scope, k -> registry.gauge(
                "throttle.concurrency.active", Tags.of("policy", policy, "scope", scope.name()), new AtomicInteger()));
        gauge.addAndGet(delta);
    }

    @Override
    public void planCache(String cache, String result) {
        registry.counter("throttle.plan.cache", "cache", cache, "result", result).increment();
    }

    @Override
    public void planCacheSize(String cache, IntSupplier size) {
        registry.gauge("throttle.plan.cache.size", Tags.of("cache", cache), size, IntSupplier::getAsInt);
    }

    @Override
    public void ceilingRatio(String policy, LimitType type, Scope scope, double ratio) {
        registry.summary("throttle.ceiling.usage_ratio", "policy", policy, "limitType", type.name(),
                "scope", scope.name()).record(ratio);
    }
}
