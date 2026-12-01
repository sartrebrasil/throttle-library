package com.example.throttle.plans.jdbc;

import com.example.throttle.model.LimitType;
import com.example.throttle.model.Mode;
import com.example.throttle.model.Scope;
import com.example.throttle.model.TenantId;
import com.example.throttle.plan.TenantLookup;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JdbcThrottleCatalogTest {

    private JdbcTemplate jdbc;
    private JdbcThrottleCatalog catalog;

    @BeforeEach
    void schema() {
        DriverManagerDataSource ds = new DriverManagerDataSource();
        ds.setDriverClassName("org.h2.Driver");
        ds.setUrl("jdbc:h2:mem:catalog-" + System.nanoTime() + ";DB_CLOSE_DELAY=-1");
        ds.setUsername("sa");
        org.flywaydb.core.Flyway.configure().dataSource(ds).locations("classpath:db/throttle/h2").load().migrate();
        jdbc = new JdbcTemplate(ds);
        seed();
        catalog = new JdbcThrottleCatalog(jdbc, Runnable::run, "free", Duration.ofMinutes(5));
    }

    @Test
    void herancaEOverrideNaCadeia() {
        TenantLookup beta = catalog.find(new TenantId("beta")).toCompletableFuture().join();
        assertEquals(TenantLookup.Status.ACTIVE, beta.status());
        assertEquals("basic@1", beta.assignment().plan());
        var quota = beta.assignment().overrides();
        assertTrue(quota.isEmpty());
        var limits = catalog.current().policiesOf("basic@1").get("emitir-nota");
        assertEquals(20, limits.get(new com.example.throttle.model.LimitId(LimitType.QUOTA, Scope.TENANT)).amount());
        assertEquals(2, limits.get(new com.example.throttle.model.LimitId(LimitType.CONCURRENCY, Scope.TENANT)).amount());

        TenantLookup umbrella = catalog.find(new TenantId("umbrella")).toCompletableFuture().join();
        var over = umbrella.assignment().overrides().get("emitir-nota").get(0);
        assertEquals(LimitType.QUOTA, over.type());
        assertEquals(2, over.amount());
        assertEquals(Mode.ALLOW_AND_METER, over.mode());
        assertEquals(4L, over.ceilingAbsolute());
        assertEquals(Mode.ALLOW_AND_METER, catalog.current().policiesOf("custom@1")
                .get("emitir-nota").get(new com.example.throttle.model.LimitId(LimitType.RATE, Scope.TENANT)).mode());
    }

    @Test
    void contratacaoNovaNaoLevaOOverride() {
        jdbc.update("UPDATE throttle_tenant_plan SET valid_to = CURRENT_TIMESTAMP WHERE id = 'tp-umbrella'");
        jdbc.update("""
                INSERT INTO throttle_tenant_plan (id, tenant_id, plan_id, valid_from)
                VALUES ('tp-umbrella-2', 'umbrella', 'p-basic', CURRENT_TIMESTAMP)
                """);
        catalog.invalidate();
        TenantLookup lookup = catalog.find(new TenantId("umbrella")).toCompletableFuture().join();
        assertEquals("basic@1", lookup.assignment().plan());
        assertTrue(lookup.assignment().overrides().isEmpty());
    }

    @Test
    void suspensoNaoDevolvePlanoEDesconhecidoCaiFora() {
        assertEquals(TenantLookup.Status.SUSPENDED, catalog.find(new TenantId("parado")).toCompletableFuture().join().status());
        assertEquals(TenantLookup.Status.UNKNOWN, catalog.find(new TenantId("ninguem")).toCompletableFuture().join().status());
    }

    @Test
    void cicloDeHerancaFalhaAoCarregar() {
        jdbc.update("UPDATE throttle_plan SET extends_plan_id = 'p-basic' WHERE id = 'p-free'");
        catalog.invalidate();
        assertThrows(Exception.class, () -> catalog.find(new TenantId("beta")).toCompletableFuture().join());
    }

    @Test
    void ttlZeroRelêOCatalogo() {
        JdbcThrottleCatalog fresh = new JdbcThrottleCatalog(jdbc, Runnable::run, "free", Duration.ZERO);
        assertEquals(20, fresh.current().policiesOf("basic@1")
                .get("emitir-nota").get(new com.example.throttle.model.LimitId(LimitType.QUOTA, Scope.TENANT)).amount());
        jdbc.update("UPDATE throttle_plan_limit SET limit_value = '7/month' WHERE id = 'l-basic-quota'");
        assertEquals(7, fresh.current().policiesOf("basic@1")
                .get("emitir-nota").get(new com.example.throttle.model.LimitId(LimitType.QUOTA, Scope.TENANT)).amount());
    }

    private void seed() {
        jdbc.update("INSERT INTO throttle_tenant (id, name, status) VALUES ('acme', 'Acme', 'ACTIVE')");
        jdbc.update("INSERT INTO throttle_tenant (id, name, status) VALUES ('beta', 'Beta', 'ACTIVE')");
        jdbc.update("INSERT INTO throttle_tenant (id, name, status) VALUES ('umbrella', 'Umbrella', 'ACTIVE')");
        jdbc.update("INSERT INTO throttle_tenant (id, name, status) VALUES ('parado', 'Parado', 'SUSPENDED')");
        jdbc.update("INSERT INTO throttle_plan (id, code, version, name, extends_plan_id, soft_by_default) VALUES ('p-free', 'free', 1, 'Free', NULL, FALSE)");
        jdbc.update("INSERT INTO throttle_plan (id, code, version, name, extends_plan_id, soft_by_default) VALUES ('p-basic', 'basic', 1, 'Basic', 'p-free', FALSE)");
        jdbc.update("INSERT INTO throttle_plan (id, code, version, name, extends_plan_id, soft_by_default) VALUES ('p-custom', 'custom', 1, 'Custom', 'p-basic', TRUE)");
        jdbc.update("INSERT INTO throttle_plan_limit (id, plan_id, policy, limit_type, scope, limit_value, mode) VALUES ('l-free-quota', 'p-free', 'emitir-nota', 'QUOTA', 'TENANT', '2/month', 'BLOCK')");
        jdbc.update("INSERT INTO throttle_plan_limit (id, plan_id, policy, limit_type, scope, limit_value, mode) VALUES ('l-free-conc', 'p-free', 'emitir-nota', 'CONCURRENCY', 'TENANT', '2', 'BLOCK')");
        jdbc.update("INSERT INTO throttle_plan_limit (id, plan_id, policy, limit_type, scope, limit_value, mode) VALUES ('l-free-rate', 'p-free', 'emitir-nota', 'RATE', 'TENANT', '30/s', 'BLOCK')");
        jdbc.update("INSERT INTO throttle_plan_limit (id, plan_id, policy, limit_type, scope, limit_value, mode) VALUES ('l-basic-quota', 'p-basic', 'emitir-nota', 'QUOTA', 'TENANT', '20/month', 'BLOCK')");
        jdbc.update("INSERT INTO throttle_tenant_plan (id, tenant_id, plan_id, valid_from) VALUES ('tp-beta', 'beta', 'p-basic', CURRENT_TIMESTAMP)");
        jdbc.update("INSERT INTO throttle_tenant_plan (id, tenant_id, plan_id, valid_from) VALUES ('tp-umbrella', 'umbrella', 'p-custom', CURRENT_TIMESTAMP)");
        jdbc.update("""
                INSERT INTO throttle_tenant_limit_override (id, tenant_plan_id, plan_limit_id, limit_value, mode, ceiling)
                VALUES ('o-umbrella', 'tp-umbrella', 'l-basic-quota', '2/month', 'ALLOW_AND_METER', 4)
                """);
    }
}
