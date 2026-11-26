package com.example.throttle.autoconfigure;

import com.example.throttle.spi.LimitStore;
import com.example.throttle.store.redis.RedisLimitStore;
import io.lettuce.core.RedisClient;
import io.lettuce.core.api.StatefulRedisConnection;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Store Redis, ativado com {@code throttle.store=redis}. Usa um cliente Lettuce próprio
 * ({@code throttle.redis.uri}), isolado do Spring Data Redis da aplicação.
 */
@AutoConfiguration(before = ThrottleAutoConfiguration.class)
@ConditionalOnClass({RedisClient.class, RedisLimitStore.class})
@ConditionalOnProperty(prefix = "throttle", name = "store", havingValue = "redis")
@EnableConfigurationProperties(ThrottleProperties.class)
public class ThrottleRedisAutoConfiguration {

    @Bean(destroyMethod = "shutdown")
    @ConditionalOnMissingBean(name = "throttleRedisClient")
    public RedisClient throttleRedisClient(ThrottleProperties props) {
        return RedisClient.create(props.getRedis().getUri());
    }

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean(name = "throttleRedisConnection")
    public StatefulRedisConnection<String, String> throttleRedisConnection(
            @Qualifier("throttleRedisClient") RedisClient client) {
        return client.connect();
    }

    @Bean
    @ConditionalOnMissingBean(LimitStore.class)
    public LimitStore throttleRedisLimitStore(
            @Qualifier("throttleRedisConnection") StatefulRedisConnection<String, String> connection) {
        return new RedisLimitStore(connection.async());
    }
}
