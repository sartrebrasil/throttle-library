package com.example.throttle.plan;

import com.example.throttle.model.LimitId;
import com.example.throttle.model.LimitSpec;
import com.example.throttle.model.Mode;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Catálogo de planos com herança já resolvida na construção (falha cedo em ciclo ou pai inexistente).
 *
 * <p>Regra de mesclagem: o limite do filho substitui o do pai com a mesma chave (política, tipo, escopo)
 * e herda os demais. Se o filho é {@code softByDefault}, os limites herdados viram ALLOW_AND_METER antes
 * de aplicar os limites do próprio filho.
 */
public final class PlanCatalog {

    private final Map<String, PlanDefinition> definitions = new LinkedHashMap<>();
    private final Map<String, Map<String, Map<LimitId, LimitSpec>>> resolved = new LinkedHashMap<>();

    public PlanCatalog(Collection<PlanDefinition> plans) {
        for (PlanDefinition p : plans) {
            if (definitions.put(p.name(), p) != null) {
                throw new IllegalArgumentException("Plano duplicado: " + p.name());
            }
        }
        for (String name : definitions.keySet()) {
            resolved.put(name, resolve(name));
        }
    }

    public boolean isEmpty() {
        return definitions.isEmpty();
    }

    public boolean contains(String plan) {
        return definitions.containsKey(plan);
    }

    public Set<String> names() {
        return Collections.unmodifiableSet(definitions.keySet());
    }

    /** Limites efetivos do plano, por política. */
    public Map<String, Map<LimitId, LimitSpec>> policiesOf(String plan) {
        Map<String, Map<LimitId, LimitSpec>> p = resolved.get(plan);
        if (p == null) {
            throw new IllegalArgumentException("Plano desconhecido: " + plan);
        }
        return p;
    }

    private Map<String, Map<LimitId, LimitSpec>> resolve(String plan) {
        List<PlanDefinition> chain = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        String current = plan;
        while (current != null) {
            if (!seen.add(current)) {
                throw new IllegalArgumentException("Ciclo de herança entre planos: " + String.join(" -> ", seen) + " -> " + current);
            }
            PlanDefinition def = definitions.get(current);
            if (def == null) {
                throw new IllegalArgumentException("Plano '" + current + "' não existe (herdado por '" + plan + "')");
            }
            chain.add(def);
            current = def.extendsPlan();
        }
        Collections.reverse(chain); // raiz primeiro

        Map<String, Map<LimitId, LimitSpec>> acc = new LinkedHashMap<>();
        for (PlanDefinition def : chain) {
            if (def.softByDefault()) {
                acc.replaceAll((policy, limits) -> soften(limits));
            }
            def.policies().forEach((policy, limits) -> {
                Map<LimitId, LimitSpec> m = acc.computeIfAbsent(policy, k -> new LinkedHashMap<>());
                limits.forEach(l -> m.put(l.id(), l));
            });
        }
        return acc;
    }

    private static Map<LimitId, LimitSpec> soften(Map<LimitId, LimitSpec> limits) {
        Map<LimitId, LimitSpec> soft = new LinkedHashMap<>();
        limits.forEach((id, l) -> soft.put(id, l.withMode(Mode.ALLOW_AND_METER)));
        return soft;
    }
}
