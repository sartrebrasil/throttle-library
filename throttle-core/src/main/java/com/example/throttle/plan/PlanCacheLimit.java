package com.example.throttle.plan;

import java.util.Map;
import java.util.function.Predicate;

/** Limite de tamanho dos caches de plano: ids de tenant forjados não podem fazer o heap crescer sem fim. */
final class PlanCacheLimit {

    static final int DEFAULT_MAX_ENTRIES = 100_000;

    private PlanCacheLimit() {
    }

    static int require(int maxEntries) {
        if (maxEntries < 1) {
            throw new IllegalArgumentException("maxEntries deve ser >= 1");
        }
        return maxEntries;
    }

    /**
     * Tira primeiro as entradas vencidas e, se ainda passar do limite, entradas quaisquer.
     * shortcut: remoção arbitrária em vez de LRU; troque por Caffeine se o padrão de acesso exigir.
     */
    static <K, V> void evict(Map<K, V> cache, int maxEntries, Predicate<V> expired) {
        cache.values().removeIf(expired);
        for (var it = cache.keySet().iterator(); cache.size() > maxEntries && it.hasNext(); ) {
            it.next();
            it.remove();
        }
    }
}
