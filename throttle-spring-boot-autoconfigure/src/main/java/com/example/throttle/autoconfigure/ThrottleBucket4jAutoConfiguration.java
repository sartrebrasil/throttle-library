package com.example.throttle.autoconfigure;

import com.example.throttle.spi.LimitStore;
import com.example.throttle.store.bucket4j.Bucket4jLimitStore;
import com.example.throttle.store.bucket4j.LettuceBucket4jRateBackend;
import com.example.throttle.store.redis.RedisLimitStore;
import io.lettuce.core.RedisClient;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.codec.ByteArrayCodec;
import io.lettuce.core.codec.RedisCodec;
import io.lettuce.core.codec.StringCodec;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Rate via Bucket4j sobre o store Redis: {@code throttle.store=redis} e {@code throttle.redis.rate-engine=bucket4j}.
 * Cota e concorrência continuam nos scripts Lua do {@link RedisLimitStore}. Roda antes da autoconfiguração do
 * Redis para o {@code @ConditionalOnMissingBean(LimitStore)} dela enxergar este bean e não registrar o seu.
 */
@AutoConfiguration(before = ThrottleRedisAutoConfiguration.class)
@ConditionalOnClass({Bucket4jLimitStore.class, RedisLimitStore.class, RedisClient.class})
@ConditionalOnProperty(prefix = "throttle", name = "store", havingValue = "redis")
@EnableConfigurationProperties(ThrottleProperties.class)
public class ThrottleBucket4jAutoConfiguration {

    /** Conexão com codec binário, exigido pelo Bucket4j (a do store Lua usa String/String). */
    @Bean(destroyMethod = "close")
    @ConditionalOnProperty(prefix = "throttle.redis", name = "rate-engine", havingValue = "bucket4j")
    @ConditionalOnMissingBean(name = "throttleBucket4jConnection")
    public StatefulRedisConnection<String, byte[]> throttleBucket4jConnection(
            @Qualifier("throttleRedisClient") RedisClient client) {
        return client.connect(RedisCodec.of(StringCodec.UTF8, ByteArrayCodec.INSTANCE));
    }

    @Bean
    @ConditionalOnProperty(prefix = "throttle.redis", name = "rate-engine", havingValue = "bucket4j")
    @ConditionalOnMissingBean(LimitStore.class)
    public LimitStore throttleBucket4jLimitStore(
            @Qualifier("throttleRedisConnection") StatefulRedisConnection<String, String> luaConnection,
            @Qualifier("throttleBucket4jConnection") StatefulRedisConnection<String, byte[]> bucket4jConnection,
            ThrottleProperties props) {
        return new Bucket4jLimitStore(
                new RedisLimitStore(luaConnection.async()),
                new LettuceBucket4jRateBackend(bucket4jConnection, props.getRedis().getBucket4jKeepAfterRefill()));
    }
}
