package com.example.throttle.plan;

import com.example.throttle.model.LimitSpec;

import java.util.List;
import java.util.Map;

/** Plano contratado por um tenant e os overrides por política (limites do contrato). */
public record TenantAssignment(String plan, Map<String, List<LimitSpec>> overrides) {

    public TenantAssignment {
        overrides = overrides == null ? Map.of() : overrides;
    }
}
