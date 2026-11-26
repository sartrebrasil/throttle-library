package com.example.throttle.plans.jdbc;

import com.example.throttle.model.LimitId;
import com.example.throttle.model.LimitSpec;
import com.example.throttle.model.LimitType;
import com.example.throttle.model.Mode;
import com.example.throttle.model.Scope;
import com.example.throttle.model.TenantId;
import com.example.throttle.plan.PlanCatalog;
import com.example.throttle.plan.PlanCatalogSource;
import com.example.throttle.plan.PlanDefinition;
import com.example.throttle.plan.TenantAssignment;
import com.example.throttle.plan.TenantAssignmentSource;
import com.example.throttle.plan.TenantLookup;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executor;

/**
 * Catálogo e contratação lidos do banco ({@code db/throttle/schema.sql}).
 * JDBC é bloqueante: toda leitura roda no {@link Executor} informado.
 *
 * <p>A chave de um plano no {@link PlanCatalog} é {@code código@versão}, para duas versões do mesmo
 * código coexistirem. {@code throttle.default-plan} continua sendo só o código: resolve para a única
 * versão {@code ACTIVE}. Com {@code tenant-source=jdbc} o YAML de planos e tenants não é consultado.
 */
public final class JdbcThrottleCatalog implements PlanCatalogSource, TenantAssignmentSource {

    private final JdbcTemplate jdbc;
    private final Executor executor;
    private final String defaultPlanCode;
    private final long ttlNanos;
    private final Object lock = new Object();
    private volatile Snapshot snapshot;

    public JdbcThrottleCatalog(JdbcTemplate jdbc, Executor executor, String defaultPlanCode, Duration ttl) {
        this.jdbc = jdbc;
        this.executor = executor;
        this.defaultPlanCode = defaultPlanCode;
        this.ttlNanos = ttl.toNanos();
    }

    /** Descarta o catálogo em cache. A próxima leitura busca de novo. */
    public void invalidate() {
        snapshot = null;
    }

    @Override
    public PlanCatalog current() {
        return snapshot().catalog;
    }

    @Override
    public String defaultKey() {
        return snapshot().defaultKey;
    }

    @Override
    public CompletionStage<TenantLookup> find(TenantId tenant) {
        return CompletableFuture.supplyAsync(() -> load(tenant.value()), executor);
    }

    private TenantLookup load(String tenantId) {
        Snapshot snap = snapshot();
        List<String> statuses = jdbc.queryForList("SELECT status FROM tenant WHERE id = ?", String.class, tenantId);
        if (statuses.isEmpty()) {
            return TenantLookup.unknown();
        }
        if ("SUSPENDED".equals(statuses.get(0))) {
            return TenantLookup.suspended();
        }
        List<OpenPlan> open = jdbc.query("""
                SELECT tp.id, p.id AS plan_id, p.code, p.version
                  FROM tenant_plan tp
                  JOIN plan p ON p.id = tp.plan_id
                 WHERE tp.tenant_id = ? AND tp.valid_to IS NULL
                """, (rs, n) -> new OpenPlan(rs.getString("id"), rs.getString("plan_id"),
                rs.getString("code"), rs.getInt("version")), tenantId);
        if (open.isEmpty()) {
            return TenantLookup.unknown();
        }
        OpenPlan plan = open.get(0);
        String planKey = key(plan.code, plan.version);
        Map<String, List<LimitSpec>> overrides = new LinkedHashMap<>();
        jdbc.query("""
                SELECT plan_limit_id, limit_value, mode, burst, ceiling_multiplier, ceiling
                  FROM tenant_limit_override
                 WHERE tenant_plan_id = ?
                """, rs -> {
            LimitRef ref = snap.limits.get(rs.getString("plan_limit_id"));
            if (ref == null) {
                throw new IllegalStateException("Override aponta para plan_limit inexistente");
            }
            if (!onChain(ref.planId, plan.planId, snap.plans)) {
                throw new IllegalStateException("Override de '" + ref.policy + "' não pertence à cadeia do plano " + planKey);
            }
            LimitSpec effective = snap.catalog.policiesOf(planKey)
                    .getOrDefault(ref.policy, Map.of())
                    .get(ref.id);
            if (effective == null) {
                throw new IllegalStateException("Limite " + ref.id + " não está efetivo no plano " + planKey);
            }
            LimitSpec merged = merge(effective, rs.getString("limit_value"), rs.getString("mode"),
                    nullableLong(rs, "burst"), nullableDouble(rs, "ceiling_multiplier"), nullableLong(rs, "ceiling"));
            overrides.computeIfAbsent(ref.policy, k -> new ArrayList<>()).add(merged);
        }, plan.tenantPlanId);
        return TenantLookup.active(new TenantAssignment(planKey, overrides));
    }

    private Snapshot snapshot() {
        Snapshot current = snapshot;
        if (current != null && !current.expired(ttlNanos)) {
            return current;
        }
        synchronized (lock) {
            current = snapshot;
            if (current != null && !current.expired(ttlNanos)) {
                return current;
            }
            current = loadSnapshot();
            snapshot = current;
            return current;
        }
    }

    private Snapshot loadSnapshot() {
        List<PlanRow> plans = jdbc.query("""
                SELECT id, code, version, status, extends_plan_id, soft_by_default FROM plan
                """, (rs, n) -> new PlanRow(rs.getString("id"), rs.getString("code"), rs.getInt("version"),
                rs.getString("status"), rs.getString("extends_plan_id"), rs.getBoolean("soft_by_default")));
        Map<String, PlanRow> byId = new LinkedHashMap<>();
        plans.forEach(p -> byId.put(p.id, p));

        Map<String, LimitRef> limits = new LinkedHashMap<>();
        Map<String, Map<String, List<LimitSpec>>> own = new LinkedHashMap<>();
        jdbc.query("""
                SELECT id, plan_id, policy, limit_type, scope, limit_value, mode, burst, ceiling_multiplier, ceiling
                  FROM plan_limit
                """, rs -> {
            String planId = rs.getString("plan_id");
            PlanRow plan = byId.get(planId);
            if (plan == null) {
                throw new IllegalStateException("plan_limit sem plano: " + rs.getString("id"));
            }
            LimitSpec spec = LimitSpec.of(
                    LimitType.valueOf(rs.getString("limit_type")),
                    Scope.valueOf(rs.getString("scope")),
                    rs.getString("limit_value"),
                    Mode.valueOf(rs.getString("mode")),
                    nullableLong(rs, "burst"), nullableDouble(rs, "ceiling_multiplier"), nullableLong(rs, "ceiling"));
            limits.put(rs.getString("id"), new LimitRef(planId, rs.getString("policy"), spec.id()));
            own.computeIfAbsent(planId, k -> new LinkedHashMap<>())
                    .computeIfAbsent(rs.getString("policy"), k -> new ArrayList<>())
                    .add(spec);
        });

        List<PlanDefinition> definitions = new ArrayList<>();
        for (PlanRow plan : plans) {
            String parent = null;
            if (plan.extendsId != null) {
                PlanRow base = byId.get(plan.extendsId);
                if (base == null) {
                    throw new IllegalStateException("Plano '" + plan.code + "' estende um id inexistente");
                }
                parent = key(base.code, base.version);
            }
            definitions.add(new PlanDefinition(key(plan.code, plan.version), parent, plan.soft,
                    own.getOrDefault(plan.id, Map.of())));
        }
        return new Snapshot(new PlanCatalog(definitions), activeKey(plans), byId, limits, System.nanoTime());
    }

    private String activeKey(List<PlanRow> plans) {
        List<PlanRow> active = plans.stream()
                .filter(p -> defaultPlanCode.equals(p.code) && "ACTIVE".equals(p.status))
                .toList();
        if (active.size() != 1) {
            throw new IllegalStateException("Esperada uma versão ACTIVE de '" + defaultPlanCode + "', encontradas " + active.size());
        }
        return key(active.get(0).code, active.get(0).version);
    }

    static String key(String code, int version) {
        return code + "@" + version;
    }

    private static boolean onChain(String limitPlanId, String tenantPlanId, Map<String, PlanRow> plans) {
        String id = tenantPlanId;
        while (id != null) {
            if (id.equals(limitPlanId)) {
                return true;
            }
            PlanRow row = plans.get(id);
            id = row == null ? null : row.extendsId;
        }
        return false;
    }

    private static LimitSpec merge(LimitSpec base, String value, String mode, Long burst, Double multiplier, Long ceiling) {
        String effectiveValue = value == null || value.isBlank() ? text(base) : value;
        Mode effectiveMode = mode == null || mode.isBlank() ? base.mode() : Mode.valueOf(mode);
        return LimitSpec.of(base.type(), base.scope(), effectiveValue, effectiveMode,
                burst != null ? burst : base.burst(),
                multiplier != null ? multiplier : base.ceilingMultiplier(),
                ceiling != null ? ceiling : base.ceilingAbsolute());
    }

    private static String text(LimitSpec spec) {
        return spec.unit() == null ? Long.toString(spec.amount()) : spec.amount() + "/" + spec.unit().symbol();
    }

    private static Long nullableLong(java.sql.ResultSet rs, String column) throws java.sql.SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }

    private static Double nullableDouble(java.sql.ResultSet rs, String column) throws java.sql.SQLException {
        double value = rs.getDouble(column);
        return rs.wasNull() ? null : value;
    }

    private record PlanRow(String id, String code, int version, String status, String extendsId, boolean soft) {
    }

    private record LimitRef(String planId, String policy, LimitId id) {
    }

    private record OpenPlan(String tenantPlanId, String planId, String code, int version) {
    }

    private record Snapshot(PlanCatalog catalog, String defaultKey, Map<String, PlanRow> plans,
                            Map<String, LimitRef> limits, long loadedAtNanos) {
        boolean expired(long ttlNanos) {
            return ttlNanos == 0 || System.nanoTime() - loadedAtNanos >= ttlNanos;
        }
    }
}
