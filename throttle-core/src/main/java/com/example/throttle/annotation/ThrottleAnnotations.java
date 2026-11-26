package com.example.throttle.annotation;

import com.example.throttle.model.LimitSpec;
import com.example.throttle.model.LimitType;
import com.example.throttle.model.Mode;
import com.example.throttle.model.Scope;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import com.example.throttle.model.LimitId;

/** Converte {@link Throttled} em {@link ThrottlePolicy}. Limites explícitos vencem os atalhos. */
public final class ThrottleAnnotations {

    private ThrottleAnnotations() {
    }

    public static ThrottlePolicy parse(Throttled t) {
        if (t.policy().isBlank()) {
            throw new IllegalArgumentException("@Throttled exige policy não vazia");
        }
        Map<LimitId, LimitSpec> byId = new LinkedHashMap<>();
        for (Scope scope : t.scopes()) {
            if (!t.rate().isBlank()) {
                put(byId, LimitSpec.of(LimitType.RATE, scope, t.rate(), Mode.BLOCK));
            }
            if (!t.quota().isBlank()) {
                put(byId, LimitSpec.of(LimitType.QUOTA, scope, t.quota(), Mode.BLOCK));
            }
            if (t.concurrency() > 0) {
                put(byId, LimitSpec.of(LimitType.CONCURRENCY, scope, String.valueOf(t.concurrency()), Mode.BLOCK));
            }
        }
        for (Limit l : t.limits()) {
            put(byId, LimitSpec.of(l.type(), l.scope(), l.value(), l.mode(), l.burst() >= 1 ? l.burst() : null, null, null));
        }
        return new ThrottlePolicy(t.policy(), new ArrayList<>(byId.values()));
    }

    private static void put(Map<LimitId, LimitSpec> map, LimitSpec spec) {
        map.put(spec.id(), spec);
    }

    /** Útil para adaptadores: junta limites de classe e de método (o método vence por (tipo, escopo)). */
    public static List<LimitSpec> merge(List<LimitSpec> base, List<LimitSpec> override) {
        Map<LimitId, LimitSpec> m = new LinkedHashMap<>();
        base.forEach(l -> m.put(l.id(), l));
        override.forEach(l -> m.put(l.id(), l));
        return new ArrayList<>(m.values());
    }
}
