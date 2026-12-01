package com.example.throttle.plan;

import com.example.throttle.model.TenantId;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlanCacheLimitTest {

    private final AtomicInteger loads = new AtomicInteger();

    private void resolveAll(PlanProvider provider, String... tenants) {
        for (String t : tenants) {
            provider.resolve(new TenantId(t)).toCompletableFuture().join();
        }
    }

    private PlanProvider counting() {
        return new PlanProvider() {
            @Override
            public CompletionStage<ResolvedPlan> resolve(TenantId tenant) {
                loads.incrementAndGet();
                return CompletableFuture.completedFuture(new ResolvedPlan(tenant, "free@1", Map.of()));
            }

            @Override
            public CompletionStage<ResolvedPlan> defaultPlan(String planName) {
                return CompletableFuture.completedFuture(new ResolvedPlan(null, planName, Map.of()));
            }
        };
    }

    @Test
    void cachedPlanProviderSemLimiteGuardaTodos() {
        var cache = new CachedPlanProvider(counting(), Duration.ofMinutes(1), Duration.ofMinutes(2));
        resolveAll(cache, "a", "b", "c");
        resolveAll(cache, "a", "b", "c");
        assertEquals(3, loads.get());
    }

    @Test
    void cachedPlanProviderComLimiteNaoPassaDele() {
        var cache = new CachedPlanProvider(counting(), Duration.ofMinutes(1), Duration.ofMinutes(2), 2);
        resolveAll(cache, "a", "b", "c");
        resolveAll(cache, "a", "b", "c");
        assertTrue(loads.get() > 3, "uma entrada saiu e foi recarregada, loads=" + loads.get());
    }

    @Test
    void cachingPlanProviderComLimiteNaoPassaDele() {
        TenantAssignmentSource source = tenant -> {
            loads.incrementAndGet();
            return CompletableFuture.completedFuture(TenantLookup.unknown());
        };
        var catalog = new FixedPlanCatalogSource(new PlanCatalog(List.of()), "free");
        var cache = new CachingPlanProvider(catalog, source, "free", Duration.ofMinutes(1), 2);
        resolveAll(cache, "a", "b", "c");
        resolveAll(cache, "a", "b", "c");
        assertTrue(loads.get() > 3, "loads=" + loads.get());

        loads.set(0);
        var unbounded = new CachingPlanProvider(catalog, source, "free", Duration.ofMinutes(1));
        resolveAll(unbounded, "a", "b", "c");
        resolveAll(unbounded, "a", "b", "c");
        assertEquals(3, loads.get());
    }

    @Test
    void limiteInvalidoEhRecusado() {
        assertThrows(IllegalArgumentException.class,
                () -> new CachedPlanProvider(counting(), Duration.ofMinutes(1), Duration.ofMinutes(2), 0));
    }
}
