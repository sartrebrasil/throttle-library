package com.example.throttle.store.bucket4j;

import com.example.throttle.model.AcquireResult;
import com.example.throttle.model.LimitResult;
import com.example.throttle.model.Mode;
import com.example.throttle.model.Outcome;
import com.example.throttle.model.Permit;
import com.example.throttle.model.RateParams;
import com.example.throttle.spi.LimitStore;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

/**
 * {@link LimitStore} que usa o Bucket4j só para o RATE e delega cota, concorrência, liberação e
 * compensação a outro store (normalmente o {@code RedisLimitStore}).
 *
 * <p><b>Configuração na chave.</b> Um balde distribuído do Bucket4j mantém a configuração do momento da
 * criação. Como os limites vêm de planos que mudam (upgrade, override), a chave do balde inclui a
 * configuração ({@code capacidade-reposição-período}): mudou o plano, nasce um balde novo (cheio) e o antigo
 * expira sozinho. Assim não é preciso versionar nem substituir configuração.
 *
 * <p><b>Teto de segurança.</b> Em ALLOW_AND_METER há um segundo balde só para o excedente, com capacidade e
 * reposição iguais à diferença entre o teto e o contratado. O caminho normal custa uma ida ao Redis;
 * só requisições acima do contratado fazem a segunda. O comportamento agregado equivale ao do script Lua
 * (taxa e rajada máximas = teto), mas os dois baldes não são atualizados de forma atômica entre si.
 */
public final class Bucket4jLimitStore implements LimitStore {

    private final LimitStore delegate;
    private final Bucket4jRateBackend backend;

    public Bucket4jLimitStore(LimitStore delegate, Bucket4jRateBackend backend) {
        this.delegate = delegate;
        this.backend = backend;
    }

    @Override
    public CompletionStage<LimitResult> tryConsumeRate(String key, RateParams p, Mode mode) {
        Duration period = Duration.ofMillis(p.periodMillis());
        String primaryKey = key + ":b4j:" + p.capacity() + "-" + p.amount() + "-" + p.periodMillis();

        return backend.tryConsume(primaryKey, p.capacity(), p.amount(), period).thenCompose(primary -> {
            if (primary.consumed()) {
                return done(new LimitResult(Outcome.ALLOWED, p.capacity(), primary.remainingTokens(), 0, 0, 0));
            }
            long primaryRetry = millis(primary.nanosToWaitForRefill());
            if (mode != Mode.ALLOW_AND_METER) {
                return done(new LimitResult(Outcome.BLOCKED, p.capacity(), 0, 0, 0, primaryRetry));
            }

            long excessCapacity = p.ceilingCapacity() - p.capacity();
            long excessRefill = p.ceilingAmount() - p.amount();
            if (excessCapacity <= 0 || excessRefill <= 0) { // teto == contratado: não há folga
                return done(new LimitResult(Outcome.CEILING_BLOCKED, p.capacity(), 0, 0, 0, primaryRetry));
            }
            String excessKey = key + ":b4j-x:" + excessCapacity + "-" + excessRefill + "-" + p.periodMillis();
            return backend.tryConsume(excessKey, excessCapacity, excessRefill, period).thenApply(excess ->
                    excess.consumed()
                            ? new LimitResult(Outcome.SOFT_EXCEEDED, p.capacity(), 0, 0, 0, 0)
                            : new LimitResult(Outcome.CEILING_BLOCKED, p.capacity(), 0, 0, 0,
                                    millis(excess.nanosToWaitForRefill())));
        });
    }

    @Override
    public CompletionStage<LimitResult> consumeQuota(String key, long limit, long ceiling, Mode mode,
                                                     long units, long ttlMillis) {
        return delegate.consumeQuota(key, limit, ceiling, mode, units, ttlMillis);
    }

    @Override
    public CompletionStage<AcquireResult> acquire(String key, long max, long ceiling, Mode mode, Duration lease) {
        return delegate.acquire(key, max, ceiling, mode, lease);
    }

    @Override
    public CompletionStage<Void> release(Permit permit) {
        return delegate.release(permit);
    }

    @Override
    public CompletionStage<Void> compensateQuota(String key, long units) {
        return delegate.compensateQuota(key, units);
    }

    private static long millis(long nanos) {
        return Math.max(1, (long) Math.ceil(nanos / 1_000_000.0));
    }

    private static <T> CompletionStage<T> done(T value) {
        return CompletableFuture.completedFuture(value);
    }
}
