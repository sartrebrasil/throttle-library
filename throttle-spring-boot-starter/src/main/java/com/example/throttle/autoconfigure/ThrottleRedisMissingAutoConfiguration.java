package com.example.throttle.autoconfigure;

import com.example.throttle.spi.LimitStore;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;

/**
 * {@code throttle.store=redis} sem o Lettuce no classpath: sem isto nenhum {@link LimitStore} existiria e a subida
 * falharia com "bean não encontrado". Falha dizendo o que falta, em vez de rodar sem limitar.
 */
@AutoConfiguration(before = ThrottleAutoConfiguration.class)
@ConditionalOnMissingClass("io.lettuce.core.RedisClient")
@ConditionalOnProperty(prefix = "throttle", name = "store", havingValue = "redis")
public class ThrottleRedisMissingAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(LimitStore.class)
    public LimitStore throttleRedisLibraryMissing() {
        throw new IllegalStateException("throttle.store=redis exige io.lettuce:lettuce-core no classpath");
    }
}
