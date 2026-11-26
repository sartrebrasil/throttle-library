package com.example.throttle.plan;

import com.example.throttle.model.LimitSpec;

import java.util.List;
import java.util.Map;

/**
 * Definição de um plano no catálogo.
 *
 * @param extendsPlan   plano pai (herança) ou null
 * @param softByDefault limites herdados do pai passam a ALLOW_AND_METER (ex.: plano custom)
 * @param policies      política -> limites próprios deste plano
 */
public record PlanDefinition(String name, String extendsPlan, boolean softByDefault,
                             Map<String, List<LimitSpec>> policies) {

    public PlanDefinition {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("Plano sem nome");
        }
        policies = policies == null ? Map.of() : policies;
    }
}
