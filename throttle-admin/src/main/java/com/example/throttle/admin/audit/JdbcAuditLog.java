package com.example.throttle.admin.audit;

import org.springframework.jdbc.core.JdbcTemplate;

import java.util.UUID;
import java.util.function.Supplier;

/** Grava em {@code throttle_audit} pela conexão da transação em curso. */
public final class JdbcAuditLog implements AuditLog {

    private final JdbcTemplate jdbc;
    private final Supplier<String> actor;

    public JdbcAuditLog(JdbcTemplate jdbc, Supplier<String> actor) {
        this.jdbc = jdbc;
        this.actor = actor;
    }

    @Override
    public void record(String action, String entityType, String entityId, String tenantId, String details) {
        String who = actor.get();
        jdbc.update("""
                INSERT INTO throttle_audit (id, actor, action, entity_type, entity_id, tenant_id, details)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """, UUID.randomUUID().toString(), who == null || who.isBlank() ? "unknown" : who,
                action, entityType, entityId, tenantId, details);
    }
}
