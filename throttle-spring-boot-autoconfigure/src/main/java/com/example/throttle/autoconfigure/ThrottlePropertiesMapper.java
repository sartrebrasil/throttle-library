package com.example.throttle.autoconfigure;

import com.example.throttle.engine.ThrottleSettings;
import com.example.throttle.model.LimitSpec;
import com.example.throttle.plan.PlanCatalog;
import com.example.throttle.plan.PlanDefinition;
import com.example.throttle.plan.TenantAssignment;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Converte as propriedades em objetos do core. Erros de configuração falham na inicialização. */
final class ThrottlePropertiesMapper {

    private ThrottlePropertiesMapper() {
    }

    static LimitSpec limit(ThrottleProperties.LimitProps p) {
        if (p.getType() == null || p.getScope() == null || p.getValue() == null) {
            throw new IllegalStateException("Limite incompleto em throttle.*: type, scope e value são obrigatórios");
        }
        return LimitSpec.of(p.getType(), p.getScope(), p.getValue(), p.getMode(),
                p.getBurst(), p.getCeilingMultiplier(), p.getCeiling());
    }

    static List<LimitSpec> limits(List<ThrottleProperties.LimitProps> props) {
        List<LimitSpec> out = new ArrayList<>();
        if (props != null) {
            props.forEach(p -> out.add(limit(p)));
        }
        return out;
    }

    static Map<String, List<LimitSpec>> policies(Map<String, ThrottleProperties.PolicyProps> props) {
        Map<String, List<LimitSpec>> out = new LinkedHashMap<>();
        props.forEach((policy, p) -> out.put(policy, limits(p.getLimits())));
        return out;
    }

    static PlanCatalog catalog(ThrottleProperties props) {
        List<PlanDefinition> defs = new ArrayList<>();
        props.getPlans().forEach((name, p) ->
                defs.add(new PlanDefinition(name, p.getExtends(), p.isSoftByDefault(), policies(p.getPolicies()))));
        return new PlanCatalog(defs);
    }

    static Map<String, TenantAssignment> assignments(ThrottleProperties props) {
        Map<String, TenantAssignment> out = new LinkedHashMap<>();
        props.getTenants().forEach((tenant, t) -> {
            Map<String, List<LimitSpec>> overrides = new LinkedHashMap<>();
            t.getOverrides().forEach((policy, limits) -> overrides.put(policy, limits(limits)));
            out.put(tenant, new TenantAssignment(t.getPlan() == null ? props.getDefaultPlan() : t.getPlan(), overrides));
        });
        return out;
    }

    static ThrottleSettings settings(ThrottleProperties p) {
        ThrottleProperties.HardCeiling hc = p.getHardCeiling();
        return new ThrottleSettings(p.getKeyPrefix(), ZoneId.of(p.getQuotaZone()), p.getUnresolvedTenant(),
                p.getDefaultPlan(), p.getConcurrencyLease(), hc.getQuota(), hc.getRate(), hc.getConcurrency(),
                hc.getWarnAt(), p.getFailMode(), p.getUsage().isEnabled(), p.getUsage().isCompensateOnError(),
                p.getIdentity().getClientClaim(), policies(p.getDefaults()));
    }
}
