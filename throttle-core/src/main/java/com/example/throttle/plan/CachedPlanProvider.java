package com.example.throttle.plan;

import com.example.throttle.model.TenantId;
import com.example.throttle.spi.ThrottleMetrics;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * Guarda a última resposta de outro {@link PlanProvider}. Dentro do TTL não consulta de novo.
 * Consultas vencidas da mesma chave compartilham uma única ida ao delegate.
 * Uma conclusão mais antiga não substitui uma entrada gravada depois.
 * Se a consulta falhar e a resposta anterior ainda estiver dentro de {@code staleFor}, ela continua valendo.
 * Falha sem resposta anterior não entra no cache.
 */
public final class CachedPlanProvider implements PlanProvider {

    private final PlanProvider delegate;
    private final long ttlNanos;
    private final long staleNanos;
    private final int maxEntries;
    private final ThrottleMetrics metrics;
    private final LongSupplier nanoTime;
    private final AtomicLong tickets = new AtomicLong();
    private final ConcurrentHashMap<String, Entry> cache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, CompletableFuture<ResolvedPlan>> inflight = new ConcurrentHashMap<>();

    public CachedPlanProvider(PlanProvider delegate, Duration ttl, Duration staleFor) {
        this(delegate, ttl, staleFor, PlanCacheLimit.DEFAULT_MAX_ENTRIES, System::nanoTime);
    }

    /** @param maxEntries máximo de chaves guardadas (tenants e planos default); acima disso saem as vencidas e depois quaisquer. */
    public CachedPlanProvider(PlanProvider delegate, Duration ttl, Duration staleFor, int maxEntries) {
        this(delegate, ttl, staleFor, maxEntries, System::nanoTime);
    }

    CachedPlanProvider(PlanProvider delegate, Duration ttl, Duration staleFor, LongSupplier nanoTime) {
        this(delegate, ttl, staleFor, PlanCacheLimit.DEFAULT_MAX_ENTRIES, nanoTime);
    }

    /** @param metrics recebe {@code planCache(http, hit|miss|stale)} e o tamanho do cache */
    public CachedPlanProvider(PlanProvider delegate, Duration ttl, Duration staleFor, int maxEntries,
                              ThrottleMetrics metrics) {
        this(delegate, ttl, staleFor, maxEntries, metrics, System::nanoTime);
    }

    CachedPlanProvider(PlanProvider delegate, Duration ttl, Duration staleFor, int maxEntries, LongSupplier nanoTime) {
        this(delegate, ttl, staleFor, maxEntries, ThrottleMetrics.NOOP, nanoTime);
    }

    CachedPlanProvider(PlanProvider delegate, Duration ttl, Duration staleFor, int maxEntries,
                       ThrottleMetrics metrics, LongSupplier nanoTime) {
        this.metrics = metrics;
        metrics.planCacheSize("http", cache::size);
        this.maxEntries = PlanCacheLimit.require(maxEntries);
        this.delegate = delegate;
        this.ttlNanos = ttl.toNanos();
        this.staleNanos = staleFor.toNanos();
        this.nanoTime = nanoTime;
    }

    @Override
    public CompletionStage<ResolvedPlan> resolve(TenantId tenant) {
        return load("tenant:" + tenant.value(), () -> delegate.resolve(tenant));
    }

    @Override
    public CompletionStage<ResolvedPlan> defaultPlan(String planName) {
        return load("default:" + planName, () -> delegate.defaultPlan(planName));
    }

    @Override
    public void invalidate(TenantId tenant) {
        cache.remove("tenant:" + tenant.value());
        delegate.invalidate(tenant);
    }

    @Override
    public void invalidateAll() {
        tickets.incrementAndGet();
        cache.clear();
        delegate.invalidateAll();
    }

    private CompletionStage<ResolvedPlan> load(String key, Supplier<CompletionStage<ResolvedPlan>> fetch) {
        Entry current = cache.get(key);
        if (current != null && fresh(nanoTime.getAsLong(), current)) {
            metrics.planCache("http", "hit");
            return CompletableFuture.completedFuture(current.plan);
        }
        CompletableFuture<ResolvedPlan> flight = new CompletableFuture<>();
        CompletableFuture<ResolvedPlan> existing = inflight.putIfAbsent(key, flight);
        if (existing != null) {
            metrics.planCache("http", "hit"); // pega carona numa consulta em andamento: não é nova ida ao backend
            return existing;
        }
        current = cache.get(key);
        if (current != null && fresh(nanoTime.getAsLong(), current)) {
            inflight.remove(key, flight);
            flight.complete(current.plan);
            metrics.planCache("http", "hit");
            return flight;
        }
        metrics.planCache("http", "miss");
        long ticket = tickets.incrementAndGet();
        try {
            CompletionStage<ResolvedPlan> stage = fetch.get();
            if (stage == null) {
                finish(key, flight, ticket, null, new IllegalStateException("consulta de plano devolveu nulo"));
            } else {
                stage.whenComplete((plan, error) -> finish(key, flight, ticket, plan, error));
            }
        } catch (Throwable error) {
            finish(key, flight, ticket, null, error);
        }
        return flight;
    }

    private void finish(String key, CompletableFuture<ResolvedPlan> flight, long ticket,
                        ResolvedPlan plan, Throwable error) {
        try {
            if (error == null) {
                flight.complete(remember(key, ticket, plan));
                return;
            }
            if (PlanNotFoundException.in(error)) { // o plano deixou de existir: não vale o último guardado
                cache.remove(key);
                flight.completeExceptionally(unwrap(error));
                return;
            }
            Entry last = cache.get(key);
            long now = nanoTime.getAsLong();
            if (last != null && now - last.loadedAtNanos < staleNanos) {
                metrics.planCache("http", "stale");
                flight.complete(last.plan);
            } else {
                flight.completeExceptionally(unwrap(error));
            }
        } catch (Throwable failure) {
            flight.completeExceptionally(unwrap(failure));
        } finally {
            inflight.remove(key, flight);
        }
    }

    /** Grava o plano se nenhuma conclusão mais nova já ocupou a chave. Devolve o plano que ficou. */
    ResolvedPlan remember(String key, long ticket, ResolvedPlan plan) {
        Entry stored = cache.compute(key, (k, old) -> old != null && old.ticket >= ticket
                ? old
                : new Entry(plan, nanoTime.getAsLong(), ticket));
        if (cache.size() > maxEntries) {
            long now = nanoTime.getAsLong();
            // uma entrada além do stale já não serve nem como resposta antiga
            PlanCacheLimit.evict(cache, maxEntries, e -> now - e.loadedAtNanos >= Math.max(ttlNanos, staleNanos));
        }
        return stored.plan;
    }

    private boolean fresh(long now, Entry entry) {
        return now - entry.loadedAtNanos < ttlNanos;
    }

    private static Throwable unwrap(Throwable error) {
        return error instanceof CompletionException completion && completion.getCause() != null
                ? completion.getCause() : error;
    }

    private record Entry(ResolvedPlan plan, long loadedAtNanos, long ticket) {
    }
}
