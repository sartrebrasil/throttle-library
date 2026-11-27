package com.example.throttle.autoconfigure;

import com.example.throttle.spi.LimitStore;
import com.example.throttle.store.memory.InMemoryLimitStore;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;

/** Store em memória: padrão quando {@code throttle.store} não é informado. Não é compartilhado entre réplicas. */
@AutoConfiguration(before = ThrottleAutoConfiguration.class)
@ConditionalOnClass(InMemoryLimitStore.class)
@ConditionalOnProperty(prefix = "throttle", name = "store", havingValue = "memory", matchIfMissing = true)
public class ThrottleMemoryStoreAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(LimitStore.class)
    public LimitStore throttleMemoryLimitStore() {
        return new InMemoryLimitStore();
    }
}
