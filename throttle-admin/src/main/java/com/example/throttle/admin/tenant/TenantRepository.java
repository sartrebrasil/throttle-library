package com.example.throttle.admin.tenant;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.util.List;
import java.util.Optional;

public final class TenantRepository {

    private static final RowMapper<Tenant> MAPPER = (rs, n) -> new Tenant(
            rs.getString("id"),
            rs.getString("name"),
            rs.getString("status"));

    private final JdbcTemplate jdbc;

    public TenantRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    List<Tenant> findPage(int limit, String afterId) {
        if (afterId == null) {
            return jdbc.query(
                    "SELECT id, name, status FROM throttle_tenant ORDER BY id FETCH FIRST ? ROWS ONLY",
                    MAPPER, limit);
        }
        return jdbc.query(
                "SELECT id, name, status FROM throttle_tenant WHERE id > ? ORDER BY id FETCH FIRST ? ROWS ONLY",
                MAPPER, afterId, limit);
    }

    Optional<Tenant> findById(String id) {
        List<Tenant> rows = jdbc.query("SELECT id, name, status FROM throttle_tenant WHERE id = ?", MAPPER, id);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    Optional<Tenant> lockById(String id) {
        List<Tenant> rows = jdbc.query("SELECT id, name, status FROM throttle_tenant WHERE id = ? FOR UPDATE", MAPPER, id);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    void insert(String id, String name) {
        jdbc.update("INSERT INTO throttle_tenant (id, name) VALUES (?, ?)", id, name);
    }

    void updateStatus(String id, String status) {
        jdbc.update("UPDATE throttle_tenant SET status = ? WHERE id = ?", status, id);
    }
}
