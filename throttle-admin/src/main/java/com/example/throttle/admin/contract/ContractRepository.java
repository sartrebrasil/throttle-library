package com.example.throttle.admin.contract;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

public final class ContractRepository {

    private static final RowMapper<Contract> MAPPER = (rs, n) -> {
        OffsetDateTime from = rs.getObject("valid_from", OffsetDateTime.class);
        OffsetDateTime to = rs.getObject("valid_to", OffsetDateTime.class);
        return new Contract(
                rs.getString("id"),
                rs.getString("plan_id"),
                from.toInstant().toString(),
                to == null ? null : to.toInstant().toString());
    };

    private final JdbcTemplate jdbc;

    public ContractRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    List<Contract> findByTenant(String tenantId) {
        return jdbc.query("""
                SELECT id, plan_id, valid_from, valid_to
                  FROM throttle_tenant_plan
                 WHERE tenant_id = ?
                 ORDER BY valid_from, id
                """, MAPPER, tenantId);
    }

    Optional<Contract> findById(String id) {
        List<Contract> rows = jdbc.query("""
                SELECT id, plan_id, valid_from, valid_to
                  FROM throttle_tenant_plan WHERE id = ?
                """, MAPPER, id);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    Optional<OpenRow> findOpen(String tenantId) {
        List<OpenRow> rows = jdbc.query("""
                SELECT id, plan_id, valid_from
                  FROM throttle_tenant_plan
                 WHERE tenant_id = ? AND valid_to IS NULL
                """, (rs, n) -> new OpenRow(
                rs.getString("id"),
                rs.getString("plan_id"),
                rs.getObject("valid_from", OffsetDateTime.class).toInstant()), tenantId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    void closeOpen(String tenantId, Instant validTo) {
        jdbc.update("""
                UPDATE throttle_tenant_plan
                   SET valid_to = ?
                 WHERE tenant_id = ? AND valid_to IS NULL
                """, OffsetDateTime.ofInstant(validTo, ZoneOffset.UTC), tenantId);
    }

    void insert(String id, String tenantId, String planId, Instant validFrom) {
        jdbc.update("""
                INSERT INTO throttle_tenant_plan (id, tenant_id, plan_id, valid_from)
                VALUES (?, ?, ?, ?)
                """, id, tenantId, planId, OffsetDateTime.ofInstant(validFrom, ZoneOffset.UTC));
    }

    record OpenRow(String id, String planId, Instant validFrom) {
    }
}
