package com.example.throttle.plan;

import com.example.throttle.model.LimitId;
import com.example.throttle.model.LimitSpec;
import com.example.throttle.model.LimitType;
import com.example.throttle.model.Mode;
import com.example.throttle.model.Scope;
import com.example.throttle.model.TenantId;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Converte o plano efetivo no documento remoto e de volta. */
public final class RemotePlans {

    private RemotePlans() {
    }

    public static RemotePlan from(ResolvedPlan plan) {
        Map<String, List<RemoteLimit>> policies = new LinkedHashMap<>();
        plan.policies().forEach((name, limits) -> {
            List<RemoteLimit> rows = new ArrayList<>();
            limits.values().forEach(limit -> rows.add(limit(limit)));
            policies.put(name, List.copyOf(rows));
        });
        String tenant = plan.tenant() == null ? null : plan.tenant().value();
        return new RemotePlan(tenant, plan.planName(), plan.suspended(), Map.copyOf(policies));
    }

    public static ResolvedPlan to(RemotePlan document) {
        Objects.requireNonNull(document, "RemotePlan vazio");
        if (document.suspended()) {
            return ResolvedPlan.suspended(new TenantId(document.tenant()));
        }
        TenantId tenant = document.tenant() == null || document.tenant().isBlank()
                ? null : new TenantId(document.tenant());
        Map<String, Map<LimitId, LimitSpec>> policies = new LinkedHashMap<>();
        if (document.policies() != null) {
            document.policies().forEach((name, limits) -> {
                Map<LimitId, LimitSpec> specs = new LinkedHashMap<>();
                if (limits != null) {
                    limits.forEach(limit -> {
                        LimitSpec spec = spec(limit);
                        specs.put(spec.id(), spec);
                    });
                }
                policies.put(name, specs);
            });
        }
        return new ResolvedPlan(tenant, document.plan() == null ? "" : document.plan(), policies);
    }

    private static RemoteLimit limit(LimitSpec spec) {
        String value = spec.unit() == null ? Long.toString(spec.amount()) : spec.amount() + "/" + spec.unit().symbol();
        return new RemoteLimit(spec.type().name(), spec.scope().name(), value, spec.mode().name(),
                spec.burst(), spec.ceilingMultiplier(), spec.ceilingAbsolute());
    }

    private static LimitSpec spec(RemoteLimit limit) {
        Mode mode = limit.mode() == null || limit.mode().isBlank() ? Mode.BLOCK : Mode.valueOf(limit.mode());
        return LimitSpec.of(LimitType.valueOf(limit.type()), Scope.valueOf(limit.scope()), limit.value(), mode,
                limit.burst(), limit.ceilingMultiplier(), limit.ceiling());
    }
}
