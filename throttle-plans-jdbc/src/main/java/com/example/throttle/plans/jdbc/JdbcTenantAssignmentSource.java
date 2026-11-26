package com.example.throttle.plans.jdbc;

import com.example.throttle.model.LimitSpec;
import com.example.throttle.model.LimitType;
import com.example.throttle.model.Mode;
import com.example.throttle.model.Scope;
import com.example.throttle.model.TenantId;
import com.example.throttle.plan.TenantAssignment;
import com.example.throttle.plan.TenantAssignmentSource;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executor;

/**
 * Lê o plano e os overrides de um tenant no banco. JDBC é bloqueante, então toda consulta roda no
 * {@link Executor} informado; assim o caminho da requisição (inclusive no WebFlux) nunca bloqueia.
 * O {@code CachingPlanProvider} evita uma consulta por requisição.
 *
 * <p>Esquema em {@code db/throttle/schema.sql}.
 */
public final class JdbcTenantAssignmentSource implements TenantAssignmentSource {

    private static final String PLAN_SQL = "SELECT plan FROM throttle_tenant_plan WHERE tenant_id = ?";
    private static final String OVERRIDES_SQL = """
            SELECT policy, limit_type, scope, limit_value, mode, burst, ceiling_multiplier, ceiling
              FROM throttle_tenant_override WHERE tenant_id = ?""";

    private final JdbcTemplate jdbc;
    private final Executor executor;

    public JdbcTenantAssignmentSource(JdbcTemplate jdbc, Executor executor) {
        this.jdbc = jdbc;
        this.executor = executor;
    }

    @Override
    public CompletionStage<Optional<TenantAssignment>> find(TenantId tenant) {
        return CompletableFuture.supplyAsync(() -> load(tenant.value()), executor);
    }

    private Optional<TenantAssignment> load(String tenantId) {
        List<String> plans = jdbc.queryForList(PLAN_SQL, String.class, tenantId);
        if (plans.isEmpty()) {
            return Optional.empty();
        }
        Map<String, List<LimitSpec>> overrides = new LinkedHashMap<>();
        jdbc.query(OVERRIDES_SQL, rs -> {
            long burst = rs.getLong("burst");
            Long burstValue = rs.wasNull() ? null : burst;
            double multiplier = rs.getDouble("ceiling_multiplier");
            Double multiplierValue = rs.wasNull() ? null : multiplier;
            long ceiling = rs.getLong("ceiling");
            Long ceilingValue = rs.wasNull() ? null : ceiling;
            LimitSpec spec = LimitSpec.of(
                    LimitType.valueOf(rs.getString("limit_type")),
                    Scope.valueOf(rs.getString("scope")),
                    rs.getString("limit_value"),
                    Mode.valueOf(rs.getString("mode")),
                    burstValue, multiplierValue, ceilingValue);
            overrides.computeIfAbsent(rs.getString("policy"), k -> new ArrayList<>()).add(spec);
        }, tenantId);
        return Optional.of(new TenantAssignment(plans.get(0), overrides));
    }
}
