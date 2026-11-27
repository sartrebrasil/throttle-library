package com.example.throttle.store.bucket4j;

import com.example.throttle.model.LimitResult;
import com.example.throttle.model.Mode;
import com.example.throttle.model.Outcome;
import com.example.throttle.model.RateParams;
import com.example.throttle.store.memory.InMemoryLimitStore;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Bucket4jLimitStoreTest {

    /** Baldes em memória com reposição gradual, imitando o contrato do backend (config fixa na criação). */
    static final class FakeBackend implements Bucket4jRateBackend {
        private record Bucket(double[] tokens, long capacity, long refill, long periodNanos, long[] lastNanos) {
        }

        final Map<String, Bucket> buckets = new HashMap<>();
        final List<String> calls = new ArrayList<>();
        long nowNanos = 0;

        void advance(Duration d) {
            nowNanos += d.toNanos();
        }

        @Override
        public CompletionStage<Probe> tryConsume(String key, long capacity, long refillTokens, Duration period) {
            calls.add(key);
            Bucket b = buckets.computeIfAbsent(key, k ->
                    new Bucket(new double[]{capacity}, capacity, refillTokens, period.toNanos(), new long[]{nowNanos}));
            long elapsed = nowNanos - b.lastNanos()[0];
            b.tokens()[0] = Math.min(b.capacity(), b.tokens()[0] + (double) elapsed * b.refill() / b.periodNanos());
            b.lastNanos()[0] = nowNanos;
            if (b.tokens()[0] >= 1) {
                b.tokens()[0] -= 1;
                return CompletableFuture.completedFuture(new Probe(true, (long) Math.floor(b.tokens()[0]), 0));
            }
            long wait = (long) Math.ceil((1 - b.tokens()[0]) * b.periodNanos() / b.refill());
            return CompletableFuture.completedFuture(new Probe(false, 0, wait));
        }
    }

    private final FakeBackend backend = new FakeBackend();
    private final Bucket4jLimitStore store = new Bucket4jLimitStore(new InMemoryLimitStore(), backend);

    private static RateParams params(long capacity, long amount, long ceilCapacity, long ceilAmount) {
        return new RateParams(capacity, amount, 1000, ceilCapacity, ceilAmount);
    }

    private LimitResult rate(RateParams p, Mode mode) {
        return store.tryConsumeRate("k", p, mode).toCompletableFuture().join();
    }

    @Test
    void blockBloqueiaQuandoOBaldeEsvazia() {
        RateParams p = params(2, 2, 4, 4);
        assertEquals(Outcome.ALLOWED, rate(p, Mode.BLOCK).outcome());
        assertEquals(Outcome.ALLOWED, rate(p, Mode.BLOCK).outcome());
        LimitResult bloqueada = rate(p, Mode.BLOCK);
        assertEquals(Outcome.BLOCKED, bloqueada.outcome());
        assertTrue(bloqueada.retryAfterMillis() >= 1);
        assertEquals(3, backend.calls.size()); // só o balde principal em BLOCK
    }

    @Test
    void softUsaOBaldeDeExcedenteAteOTeto() {
        // contratado 2/s, teto 4/s => excedente: capacidade 2, reposição 2/s
        RateParams p = params(2, 2, 4, 4);
        assertEquals(Outcome.ALLOWED, rate(p, Mode.ALLOW_AND_METER).outcome());
        assertEquals(Outcome.ALLOWED, rate(p, Mode.ALLOW_AND_METER).outcome());
        assertEquals(Outcome.SOFT_EXCEEDED, rate(p, Mode.ALLOW_AND_METER).outcome());
        assertEquals(Outcome.SOFT_EXCEEDED, rate(p, Mode.ALLOW_AND_METER).outcome());
        assertEquals(Outcome.CEILING_BLOCKED, rate(p, Mode.ALLOW_AND_METER).outcome());
    }

    @Test
    void reabasteceComOTempo() {
        RateParams p = params(1, 1, 1, 1);
        assertEquals(Outcome.ALLOWED, rate(p, Mode.BLOCK).outcome());
        assertEquals(Outcome.BLOCKED, rate(p, Mode.BLOCK).outcome());
        backend.advance(Duration.ofSeconds(1));
        assertEquals(Outcome.ALLOWED, rate(p, Mode.BLOCK).outcome());
    }

    @Test
    void mudancaDePlanoCriaBaldeNovoComAConfiguracaoNova() {
        RateParams free = params(1, 1, 1, 1);
        assertEquals(Outcome.ALLOWED, rate(free, Mode.BLOCK).outcome());
        assertEquals(Outcome.BLOCKED, rate(free, Mode.BLOCK).outcome());

        // upgrade: capacidade 5. O balde antigo (config fixa em 1) não seria atualizado, mas a chave mudou.
        RateParams pro = params(5, 5, 5, 5);
        for (int i = 0; i < 5; i++) {
            assertEquals(Outcome.ALLOWED, rate(pro, Mode.BLOCK).outcome());
        }
        assertEquals(Outcome.BLOCKED, rate(pro, Mode.BLOCK).outcome());
        assertEquals(2, backend.buckets.size());
    }

    @Test
    void tetoIgualAoContratadoNaoTemFolgaNoModoSoft() {
        RateParams p = params(1, 1, 1, 1);
        assertEquals(Outcome.ALLOWED, rate(p, Mode.ALLOW_AND_METER).outcome());
        assertEquals(Outcome.CEILING_BLOCKED, rate(p, Mode.ALLOW_AND_METER).outcome());
    }

    @Test
    void cotaEConcorrenciaVaoParaODelegado() {
        LimitResult q1 = store.consumeQuota("q", 2, 3, Mode.BLOCK, 1, 60_000).toCompletableFuture().join();
        LimitResult q2 = store.consumeQuota("q", 2, 3, Mode.BLOCK, 1, 60_000).toCompletableFuture().join();
        LimitResult q3 = store.consumeQuota("q", 2, 3, Mode.BLOCK, 1, 60_000).toCompletableFuture().join();
        assertEquals(Outcome.ALLOWED, q1.outcome());
        assertEquals(2L, q2.used());
        assertEquals(Outcome.BLOCKED, q3.outcome());
        assertEquals(0, backend.calls.size()); // nada disso passou pelo Bucket4j
    }
}
