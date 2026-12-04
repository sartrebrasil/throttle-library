package com.example.throttle.plan;

import com.example.throttle.model.TenantId;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CachedPlanProviderTest {

    private final TenantId tenant = new TenantId("acme");
    private final AtomicLong clock = new AtomicLong();
    private final AtomicInteger calls = new AtomicInteger();

    @Test
    void dentroDoTtlNaoConsultaDeNovo() {
        CachedPlanProvider cache = cache(provider(plan("free@1")), Duration.ofSeconds(10), Duration.ofSeconds(20));
        assertEquals("free@1", cache.resolve(tenant).toCompletableFuture().join().planName());
        assertEquals("free@1", cache.resolve(tenant).toCompletableFuture().join().planName());
        assertEquals(1, calls.get());
    }

    @Test
    void falhaComRespostaRecenteDevolveAAnterior() {
        PlanProvider flaky = new PlanProvider() {
            @Override
            public CompletionStage<ResolvedPlan> resolve(TenantId id) {
                if (calls.getAndIncrement() == 0) {
                    return CompletableFuture.completedFuture(plan("free@1"));
                }
                return CompletableFuture.failedFuture(new IllegalStateException("admin fora"));
            }

            @Override
            public CompletionStage<ResolvedPlan> defaultPlan(String planName) {
                return resolve(tenant);
            }
        };
        CachedPlanProvider cache = cache(flaky, Duration.ofSeconds(10), Duration.ofSeconds(30));
        cache.resolve(tenant).toCompletableFuture().join();
        clock.addAndGet(Duration.ofSeconds(11).toNanos());
        assertEquals("free@1", cache.resolve(tenant).toCompletableFuture().join().planName());
    }

    @Test
    void planoInexistenteNaoRessuscitaOUltimoGuardado() {
        PlanProvider vanishing = new PlanProvider() {
            @Override
            public CompletionStage<ResolvedPlan> resolve(TenantId id) {
                if (calls.getAndIncrement() == 0) {
                    return CompletableFuture.completedFuture(plan("free@1"));
                }
                return CompletableFuture.failedFuture(new PlanNotFoundException("sem plano", null));
            }

            @Override
            public CompletionStage<ResolvedPlan> defaultPlan(String planName) {
                return resolve(tenant);
            }
        };
        CachedPlanProvider cache = cache(vanishing, Duration.ofSeconds(10), Duration.ofSeconds(30));
        cache.resolve(tenant).toCompletableFuture().join();
        clock.addAndGet(Duration.ofSeconds(11).toNanos()); // vencido, mas dentro do staleFor: uma falha comum devolveria o antigo
        CompletionException error = assertThrows(CompletionException.class,
                () -> cache.resolve(tenant).toCompletableFuture().join());
        assertTrue(PlanNotFoundException.in(error));
        // e a entrada saiu do cache: a próxima consulta vai ao delegate de novo
        assertThrows(CompletionException.class, () -> cache.resolve(tenant).toCompletableFuture().join());
        assertEquals(3, calls.get());
    }

    @Test
    void falhaSemRespostaAnteriorSobe() {
        CachedPlanProvider cache = cache(new PlanProvider() {
            @Override
            public CompletionStage<ResolvedPlan> resolve(TenantId id) {
                calls.incrementAndGet();
                return CompletableFuture.failedFuture(new IllegalStateException("admin fora"));
            }

            @Override
            public CompletionStage<ResolvedPlan> defaultPlan(String planName) {
                return resolve(tenant);
            }
        }, Duration.ofSeconds(10), Duration.ofSeconds(30));
        CompletionException error = assertThrows(CompletionException.class,
                () -> cache.resolve(tenant).toCompletableFuture().join());
        assertEquals("admin fora", error.getCause().getMessage());
    }

    @Test
    void atualizacoesConcorrentesConsultamUmaVez() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        PlanProvider delegate = new PlanProvider() {
            @Override
            public CompletionStage<ResolvedPlan> resolve(TenantId id) {
                calls.incrementAndGet();
                entered.countDown();
                return CompletableFuture.supplyAsync(() -> {
                    try {
                        if (!release.await(5, TimeUnit.SECONDS)) {
                            throw new IllegalStateException("espera excedida");
                        }
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException(e);
                    }
                    return plan("free@1");
                });
            }

            @Override
            public CompletionStage<ResolvedPlan> defaultPlan(String planName) {
                return resolve(tenant);
            }
        };
        CachedPlanProvider cache = cache(delegate, Duration.ofSeconds(10), Duration.ofSeconds(30));
        ExecutorService pool = Executors.newFixedThreadPool(1);
        try {
            Future<ResolvedPlan> first = pool.submit(() -> cache.resolve(tenant).toCompletableFuture().join());
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            CompletionStage<ResolvedPlan> second = cache.resolve(tenant);
            assertEquals(1, calls.get());
            release.countDown();
            assertEquals("free@1", first.get(5, TimeUnit.SECONDS).planName());
            assertEquals("free@1", second.toCompletableFuture().join().planName());
            assertEquals(1, calls.get());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void conclusaoAntigaNaoSobrescreveEntradaNova() {
        CachedPlanProvider cache = cache(provider(plan("ignored")), Duration.ofSeconds(10), Duration.ofSeconds(30));
        cache.remember("tenant:acme", 1, plan("old"));
        cache.remember("tenant:acme", 2, plan("new"));
        cache.remember("tenant:acme", 1, plan("old"));
        assertEquals("new", cache.resolve(tenant).toCompletableFuture().join().planName());
        assertEquals(0, calls.get());
    }

    private CachedPlanProvider cache(PlanProvider delegate, Duration ttl, Duration stale) {
        return new CachedPlanProvider(delegate, ttl, stale, clock::get);
    }

    private PlanProvider provider(ResolvedPlan plan) {
        return new PlanProvider() {
            @Override
            public CompletionStage<ResolvedPlan> resolve(TenantId id) {
                calls.incrementAndGet();
                return CompletableFuture.completedFuture(plan);
            }

            @Override
            public CompletionStage<ResolvedPlan> defaultPlan(String planName) {
                return CompletableFuture.completedFuture(plan);
            }
        };
    }

    private static ResolvedPlan plan(String name) {
        return new ResolvedPlan(new TenantId("acme"), name, Map.of());
    }
}
