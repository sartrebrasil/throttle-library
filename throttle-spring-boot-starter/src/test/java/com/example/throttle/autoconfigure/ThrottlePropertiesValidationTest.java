package com.example.throttle.autoconfigure;

import io.lettuce.core.RedisClient;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ThrottlePropertiesValidationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    ThrottleMemoryStoreAutoConfiguration.class,
                    ThrottleRedisMissingAutoConfiguration.class,
                    ThrottleAutoConfiguration.class));

    @Test
    void duracoesNaoPositivasSaoRecusadas() {
        ThrottleProperties p = new ThrottleProperties();
        assertThatThrownBy(() -> p.setPlanCacheTtl(Duration.ZERO)).hasMessageContaining("throttle.plan-cache-ttl");
        assertThatThrownBy(() -> p.setConcurrencyLease(Duration.ofSeconds(-1)))
                .hasMessageContaining("throttle.concurrency-lease");
        assertThatThrownBy(() -> p.getHttpPlan().setStaleFor(Duration.ofSeconds(-1)))
                .hasMessageContaining("throttle.http-plan.stale-for");
    }

    @Test
    void tetoEAvisoForaDoIntervaloSaoRecusados() {
        ThrottleProperties.HardCeiling h = new ThrottleProperties().getHardCeiling();
        assertThatThrownBy(() -> h.setQuota(0.5)).hasMessageContaining("throttle.hard-ceiling.quota");
        assertThatThrownBy(() -> h.setRate(Double.NaN)).hasMessageContaining("throttle.hard-ceiling.rate");
        assertThatThrownBy(() -> h.setWarnAt(0)).hasMessageContaining("warn-at");
        assertThatThrownBy(() -> h.setWarnAt(1.5)).hasMessageContaining("warn-at");
        assertThatThrownBy(() -> new ThrottleProperties().getJdbc().setPoolSize(0)).hasMessageContaining("pool-size");
    }

    @Test
    void valorInvalidoFalhaOStartupComONomeDaPropriedade() {
        runner.withPropertyValues("throttle.concurrency-lease=0s").run(ctx ->
                assertThat(ctx.getStartupFailure()).hasStackTraceContaining("throttle.concurrency-lease"));
    }

    @Test
    void storeRedisSemLettuceFalhaDizendoOQueFalta() {
        runner.withClassLoader(new FilteredClassLoader(RedisClient.class))
                .withPropertyValues("throttle.store=redis")
                .run(ctx -> assertThat(ctx.getStartupFailure()).hasStackTraceContaining("lettuce-core"));
    }
}
