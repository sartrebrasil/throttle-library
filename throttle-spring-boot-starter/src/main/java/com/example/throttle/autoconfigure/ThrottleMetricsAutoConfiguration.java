package com.example.throttle.autoconfigure;

import com.example.throttle.spi.ThrottleMetrics;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

/** Publica as métricas no Micrometer quando há um {@link MeterRegistry}. */
@AutoConfiguration(before = ThrottleAutoConfiguration.class, afterName = {
        "org.springframework.boot.micrometer.metrics.autoconfigure.MetricsAutoConfiguration",
        "org.springframework.boot.micrometer.metrics.autoconfigure.CompositeMeterRegistryAutoConfiguration"})
@ConditionalOnClass(MeterRegistry.class)
@ConditionalOnBean(MeterRegistry.class)
public class ThrottleMetricsAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(ThrottleMetrics.class)
    public ThrottleMetrics throttleMicrometerMetrics(MeterRegistry registry) {
        return new MicrometerThrottleMetrics(registry);
    }
}
