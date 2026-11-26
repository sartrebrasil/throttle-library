package com.example.throttle.plan;

import com.example.throttle.model.LimitId;
import com.example.throttle.model.LimitSpec;
import com.example.throttle.model.TenantId;

import java.util.Map;

/** Plano de um tenant já com herança e overrides aplicados. */
public record ResolvedPlan(TenantId tenant, String planName, Map<String, Map<LimitId, LimitSpec>> policies,
                           boolean suspended) {

    public ResolvedPlan(TenantId tenant, String planName, Map<String, Map<LimitId, LimitSpec>> policies) {
        this(tenant, planName, policies, false);
    }

    public static ResolvedPlan suspended(TenantId tenant) {
        return new ResolvedPlan(tenant, "", Map.of(), true);
    }

    public Map<LimitId, LimitSpec> limits(String policy) {
        return policies.getOrDefault(policy, Map.of());
    }
}
