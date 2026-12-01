package com.example.throttle.autoconfigure;

import com.example.throttle.model.Scope;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class MicrometerThrottleMetricsTest {

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final MicrometerThrottleMetrics metrics = new MicrometerThrottleMetrics(registry);

    @Test
    void latenciaDoStoreViraTimerPorOperacao() {
        metrics.storeLatency("quota", 2_000_000);
        metrics.storeLatency("quota", 4_000_000);

        var timer = registry.get("throttle.store.latency").tag("operation", "quota").timer();
        assertThat(timer.count()).isEqualTo(2);
    }

    @Test
    void vagasAtivasSaoUmGaugePorPoliticaEEscopo() {
        metrics.concurrencyActive("emitir-nota", Scope.TENANT, 1);
        metrics.concurrencyActive("emitir-nota", Scope.TENANT, 1);
        metrics.concurrencyActive("emitir-nota", Scope.TENANT, -1);

        assertThat(registry.get("throttle.concurrency.active").tag("policy", "emitir-nota")
                .tag("scope", "TENANT").gauge().value()).isEqualTo(1.0);
    }
}
