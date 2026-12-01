package com.example.throttle.plan;

import com.example.throttle.model.LimitId;
import com.example.throttle.model.LimitSpec;
import com.example.throttle.model.TenantId;
import com.example.throttle.spi.ThrottleMetrics;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Combina {@link PlanCatalog} + {@link TenantAssignmentSource} com cache por tenant (TTL).
 * Tenant sem atribuição usa o plano default. Carregamentos concorrentes do mesmo tenant são deduplicados
 * e falhas não ficam em cache.
 */
public final class CachingPlanProvider implements PlanProvider {

    private record Entry(CompletableFuture<ResolvedPlan> future, long loadedAtNanos) {
    }

    private final PlanCatalogSource catalogs;
    private final TenantAssignmentSource source;
    private final String defaultPlan;
    private final long ttlNanos;
    private final int maxEntries;
    private final ThrottleMetrics metrics;
    private final ConcurrentHashMap<TenantId, Entry> cache = new ConcurrentHashMap<>();

    public CachingPlanProvider(PlanCatalog catalog, TenantAssignmentSource source, String defaultPlan, Duration ttl) {
        this(new FixedPlanCatalogSource(catalog, defaultPlan), source, defaultPlan, ttl);
    }

    public CachingPlanProvider(PlanCatalogSource catalogs, TenantAssignmentSource source, String defaultPlan, Duration ttl) {
        this(catalogs, source, defaultPlan, ttl, PlanCacheLimit.DEFAULT_MAX_ENTRIES);
    }

    /**
     * @param maxEntries máximo de tenants guardados. Tenant desconhecido também entra (com o plano default), então sem
     *                   limite uma sequência de ids forjados faria o heap crescer.
     */
    public CachingPlanProvider(PlanCatalogSource catalogs, TenantAssignmentSource source, String defaultPlan,
                               Duration ttl, int maxEntries) {
        this(catalogs, source, defaultPlan, ttl, maxEntries, ThrottleMetrics.NOOP);
    }

    /** @param metrics recebe {@code planCache(catalog, hit|miss)} e o tamanho do cache */
    public CachingPlanProvider(PlanCatalogSource catalogs, TenantAssignmentSource source, String defaultPlan,
                               Duration ttl, int maxEntries, ThrottleMetrics metrics) {
        this.metrics = metrics;
        metrics.planCacheSize("catalog", cache::size);
        this.maxEntries = PlanCacheLimit.require(maxEntries);
        this.catalogs = catalogs;
        this.source = source;
        this.defaultPlan = defaultPlan;
        this.ttlNanos = ttl.toNanos();
    }

    @Override
    public CompletionStage<ResolvedPlan> resolve(TenantId tenant) {
        long now = System.nanoTime();
        Entry cached = cache.get(tenant);
        if (cached != null && now - cached.loadedAtNanos() < ttlNanos) {
            metrics.planCache("catalog", "hit");
            return cached.future();
        }
        metrics.planCache("catalog", "miss");
        Entry fresh = new Entry(load(tenant), now);
        cache.put(tenant, fresh);
        if (cache.size() > maxEntries) {
            PlanCacheLimit.evict(cache, maxEntries, e -> now - e.loadedAtNanos() >= ttlNanos);
        }
        fresh.future().whenComplete((r, ex) -> {
            if (ex != null) {
                cache.remove(tenant, fresh);
            }
        });
        return fresh.future();
    }

    @Override
    public CompletionStage<ResolvedPlan> defaultPlan(String planName) {
        String key = resolveKey(planName);
        return CompletableFuture.completedFuture(new ResolvedPlan(null, key, plansOf(key)));
    }

    /** No JDBC a chave é {@code código@versão}; no YAML o código já é a chave. */
    private String resolveKey(String planName) {
        if (planName.equals(defaultPlan)) {
            PlanCatalog catalog = catalogs.current();
            if (!catalog.contains(planName)) {
                return catalogs.defaultKey();
            }
        }
        return catalogs.resolveKey(planName);
    }

    /** Descarta o cache de um tenant (ex.: após troca de plano). */
    @Override
    public void invalidate(TenantId tenant) {
        cache.remove(tenant);
    }

    /** Descarta o cache de todos os tenants (ex.: o catálogo JDBC foi recarregado). */
    @Override
    public void invalidateAll() {
        cache.clear();
    }

    private CompletableFuture<ResolvedPlan> load(TenantId tenant) {
        CompletionStage<TenantLookup> stage;
        try {
            stage = source.find(tenant);
        } catch (RuntimeException e) {
            return CompletableFuture.failedFuture(e);
        }
        return stage.thenApply(lookup -> switch (lookup.status()) {
            case SUSPENDED -> ResolvedPlan.suspended(tenant);
            case UNKNOWN -> build(tenant, new TenantAssignment(catalogs.defaultKey(), Map.of()));
            case ACTIVE -> build(tenant, lookup.assignment());
        }).toCompletableFuture();
    }

    private ResolvedPlan build(TenantId tenant, TenantAssignment a) {
        Map<String, Map<LimitId, LimitSpec>> merged = new LinkedHashMap<>();
        plansOf(a.plan()).forEach((policy, limits) -> merged.put(policy, new LinkedHashMap<>(limits)));
        for (Map.Entry<String, List<LimitSpec>> e : a.overrides().entrySet()) {
            Map<LimitId, LimitSpec> m = merged.computeIfAbsent(e.getKey(), k -> new LinkedHashMap<>());
            e.getValue().forEach(l -> m.put(l.id(), l));
        }
        return new ResolvedPlan(tenant, a.plan(), merged);
    }

    /** Catálogo vazio significa "sem planos": só valem as anotações e os defaults globais. */
    private Map<String, Map<LimitId, LimitSpec>> plansOf(String planName) {
        PlanCatalog catalog = catalogs.current();
        if (catalog.isEmpty() && (planName.equals(defaultPlan) || planName.equals(catalogs.defaultKey()))) {
            return Map.of();
        }
        return catalog.policiesOf(planName);
    }
}
