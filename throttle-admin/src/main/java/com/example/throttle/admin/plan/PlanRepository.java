package com.example.throttle.admin.plan;

import com.example.throttle.admin.shared.AdminInputs;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.util.List;
import java.util.Optional;

public final class PlanRepository {

    private static final RowMapper<Plan> PLAN_MAPPER = (rs, n) -> new Plan(
            rs.getString("id"),
            rs.getString("code"),
            rs.getInt("version"),
            rs.getString("name"),
            rs.getString("status"),
            rs.getString("extends_plan_id"),
            rs.getBoolean("soft_by_default"));

    private static final RowMapper<PlanLimit> LIMIT_MAPPER = (rs, n) -> new PlanLimit(
            rs.getString("id"),
            rs.getString("plan_id"),
            rs.getString("policy"),
            rs.getString("limit_type"),
            rs.getString("scope"),
            rs.getString("limit_value"),
            rs.getString("mode"),
            AdminInputs.nullableLong(rs, "burst"),
            AdminInputs.nullableDouble(rs, "ceiling_multiplier"),
            AdminInputs.nullableLong(rs, "ceiling"));

    private final JdbcTemplate jdbc;

    public PlanRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    List<Plan> findAll() {
        return jdbc.query("""
                SELECT id, code, version, name, status, extends_plan_id, soft_by_default
                  FROM throttle_plan
                 ORDER BY code, version
                """, PLAN_MAPPER);
    }

    List<Plan> lockAll() {
        return jdbc.query("""
                SELECT id, code, version, name, status, extends_plan_id, soft_by_default
                  FROM throttle_plan
                 ORDER BY id
                   FOR UPDATE
                """, PLAN_MAPPER);
    }

    Optional<Plan> findById(String id) {
        List<Plan> rows = jdbc.query("""
                SELECT id, code, version, name, status, extends_plan_id, soft_by_default
                  FROM throttle_plan WHERE id = ?
                """, PLAN_MAPPER, id);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    Optional<Plan> lockById(String id) {
        List<Plan> rows = jdbc.query("""
                SELECT id, code, version, name, status, extends_plan_id, soft_by_default
                  FROM throttle_plan WHERE id = ? FOR UPDATE
                """, PLAN_MAPPER, id);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    void deprecateActiveByCode(String code) {
        jdbc.update("UPDATE throttle_plan SET status = 'DEPRECATED' WHERE code = ? AND status = 'ACTIVE'", code);
    }

    void insertPlan(String id, String code, int version, String name, String extendsPlanId, boolean softByDefault) {
        jdbc.update("""
                INSERT INTO throttle_plan (id, code, version, name, extends_plan_id, soft_by_default)
                VALUES (?, ?, ?, ?, ?, ?)
                """, id, code, version, name, extendsPlanId, softByDefault);
    }

    void updateExtends(String id, String extendsPlanId) {
        jdbc.update("UPDATE throttle_plan SET extends_plan_id = ? WHERE id = ?", extendsPlanId, id);
    }

    void updateStatus(String id, String status) {
        jdbc.update("UPDATE throttle_plan SET status = ? WHERE id = ?", status, id);
    }

    List<PlanLimit> findLimitsByPlan(String planId) {
        return jdbc.query("""
                SELECT id, plan_id, policy, limit_type, scope, limit_value, mode, burst, ceiling_multiplier, ceiling
                  FROM throttle_plan_limit
                 WHERE plan_id = ?
                 ORDER BY policy, limit_type, scope
                """, LIMIT_MAPPER, planId);
    }

    List<PlanLimit> findAllLimits() {
        return jdbc.query("""
                SELECT id, plan_id, policy, limit_type, scope, limit_value, mode, burst, ceiling_multiplier, ceiling
                  FROM throttle_plan_limit
                 ORDER BY id
                """, LIMIT_MAPPER);
    }

    Optional<PlanLimit> findLimitById(String limitId) {
        List<PlanLimit> rows = jdbc.query("""
                SELECT id, plan_id, policy, limit_type, scope, limit_value, mode, burst, ceiling_multiplier, ceiling
                  FROM throttle_plan_limit WHERE id = ?
                """, LIMIT_MAPPER, limitId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    void insertLimit(String id, String planId, String policy, String type, String scope, String value,
                     String mode, Long burst, Double ceilingMultiplier, Long ceiling) {
        jdbc.update("""
                INSERT INTO throttle_plan_limit
                    (id, plan_id, policy, limit_type, scope, limit_value, mode, burst, ceiling_multiplier, ceiling)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, id, planId, policy, type, scope, value, mode, burst, ceilingMultiplier, ceiling);
    }

    int deleteLimit(String planId, String limitId) {
        return jdbc.update("DELETE FROM throttle_plan_limit WHERE id = ? AND plan_id = ?", limitId, planId);
    }

    List<OpenOverrideRef> findOpenOverrides() {
        return jdbc.query("""
                SELECT tp.plan_id, o.plan_limit_id
                  FROM throttle_tenant_limit_override o
                  JOIN throttle_tenant_plan tp ON tp.id = o.tenant_plan_id
                 WHERE tp.valid_to IS NULL
                """, (rs, n) -> new OpenOverrideRef(rs.getString("plan_id"), rs.getString("plan_limit_id")));
    }

    /** Algum tenant já contratou (agora ou antes) um destes planos? */
    boolean hasContracts(java.util.Collection<String> planIds) {
        if (planIds.isEmpty()) {
            return false;
        }
        String marks = String.join(",", java.util.Collections.nCopies(planIds.size(), "?"));
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM throttle_tenant_plan WHERE plan_id IN (" + marks + ")",
                Integer.class, planIds.toArray());
        return count != null && count > 0;
    }

    boolean hasAnyOverrideReferencing(String limitId) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM throttle_tenant_limit_override WHERE plan_limit_id = ?",
                Integer.class, limitId);
        return count != null && count > 0;
    }

    record OpenOverrideRef(String contractedPlanId, String planLimitId) {
    }
}
