package com.example.throttle.store.bucket4j;

import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.BucketConfiguration;
import io.github.bucket4j.distributed.AsyncBucketProxy;
import io.github.bucket4j.distributed.ExpirationAfterWriteStrategy;
import io.github.bucket4j.distributed.proxy.AsyncProxyManager;
import io.github.bucket4j.distributed.proxy.ClientSideConfig;
import io.github.bucket4j.redis.lettuce.cas.LettuceBasedProxyManager;
import io.lettuce.core.api.StatefulRedisConnection;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

/**
 * Implementação sobre {@code bucket4j_jdk17-lettuce}, usando a API assíncrona do {@code ProxyManager}.
 *
 * <p>Esta é a única classe do projeto que usa a API do Bucket4j. Compila contra a 8.20.0 com o Lettuce
 * trazido pelo Spring Boot 4.2. Os pontos que mudam entre versões 8.x são o pacote de
 * {@code LettuceBasedProxyManager}, a forma de criar o builder e a expiração. A 8.11 unificou os builders
 * e depreciou {@code withExpirationStrategy}; o código usa {@code withClientSideConfig}. Se a versão do
 * Bucket4j mudar, confira o builder na documentação dessa versão.
 *
 * <p>A conexão deve usar o codec {@code RedisCodec.of(StringCodec.UTF8, ByteArrayCodec.INSTANCE)}.
 */
public final class LettuceBucket4jRateBackend implements Bucket4jRateBackend {

    private final AsyncProxyManager<String> proxyManager;

    /**
     * @param keepAfterRefill por quanto tempo o balde fica no Redis depois de totalmente reabastecido
     */
    public LettuceBucket4jRateBackend(StatefulRedisConnection<String, byte[]> connection, Duration keepAfterRefill) {
        LettuceBasedProxyManager<String> manager = LettuceBasedProxyManager.builderFor(connection)
                .withClientSideConfig(ClientSideConfig.getDefault()
                        .withExpirationAfterWriteStrategy(
                                ExpirationAfterWriteStrategy.basedOnTimeForRefillingBucketUpToMax(keepAfterRefill)))
                .build();
        this.proxyManager = manager.asAsync();
    }

    @Override
    public CompletionStage<Probe> tryConsume(String key, long capacity, long refillTokens, Duration period) {
        BucketConfiguration configuration = BucketConfiguration.builder()
                .addLimit(Bandwidth.builder().capacity(capacity).refillGreedy(refillTokens, period).build())
                .build();
        // O fornecedor só é chamado se o balde ainda não existe; a chave já carrega a configuração.
        AsyncBucketProxy bucket = proxyManager.builder()
                .build(key, () -> CompletableFuture.completedFuture(configuration));
        return bucket.tryConsumeAndReturnRemaining(1).thenApply(probe ->
                new Probe(probe.isConsumed(), probe.getRemainingTokens(), probe.getNanosToWaitForRefill()));
    }
}
