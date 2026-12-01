package com.example.throttle.admin.override;

import com.example.throttle.admin.shared.AdminInputs;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.util.List;
import java.util.Optional;

public final class OverrideRepository {

    private static final RowMapper<TenantOverride> MAPPER = (rs, n) -> new TenantOverride(
            rs.getString("id"),
            rs.getString("plan_limit_id"),
            rs.getString("limit_value"),
            rs.getString("mode"),
            AdminInputs.nullableLong(rs, "burst"),
            AdminInputs.nullableDouble(rs, "ceiling_multiplier"),
            AdminInputs.nullableLong(rs, "ceiling"),
            rs.getString("reason"));

    private final JdbcTemplate jdbc;

    public OverrideRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    List<TenantOverride> findByContract(String tenantPlanId) {
        return jdbc.query("""
                SELECT id, plan_limit_id, limit_value, mode, burst, ceiling_multiplier, ceiling, reason
                  FROM throttle_tenant_limit_override
                 WHERE tenant_plan_id = ?
                 ORDER BY id
                """, MAPPER, tenantPlanId);
    }

    Optional<TenantOverride> findById(String id) {
        List<TenantOverride> rows = jdbc.query("""
                SELECT id, plan_limit_id, limit_value, mode, burst, ceiling_multiplier, ceiling, reason
                  FROM throttle_tenant_limit_override
                 WHERE id = ?
                """, MAPPER, id);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    void insert(String id, String tenantPlanId, String planLimitId, String value, String mode,
                Long burst, Double ceilingMultiplier, Long ceiling, String reason) {
        jdbc.update("""
                INSERT INTO throttle_tenant_limit_override
                    (id, tenant_plan_id, plan_limit_id, limit_value, mode, burst, ceiling_multiplier, ceiling, reason)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, id, tenantPlanId, planLimitId, value, mode, burst, ceilingMultiplier, ceiling, reason);
    }

    int deleteByIdAndContract(String id, String tenantPlanId) {
        return jdbc.update("""
                DELETE FROM throttle_tenant_limit_override
                 WHERE id = ? AND tenant_plan_id = ?
                """, id, tenantPlanId);
    }
}
