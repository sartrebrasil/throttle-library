package com.example.throttle.plans.jdbc;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** As migrações de cada vendor rodam no Flyway e impõem as mesmas regras de unicidade. */
@Testcontainers(disabledWithoutDocker = true)
class ThrottleMigrationTest {

    @Container
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine");

    @Test
    void h2() {
        DriverManagerDataSource ds = new DriverManagerDataSource("jdbc:h2:mem:migration-" + System.nanoTime() + ";DB_CLOSE_DELAY=-1", "sa", "");
        assertRules(ds, "h2");
    }

    @Test
    void postgresql() {
        assertRules(new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()),
                "postgresql");
    }

    private static void assertRules(DataSource ds, String vendor) {
        Flyway.configure().dataSource(ds).locations("classpath:db/throttle/" + vendor).load().migrate();
        JdbcTemplate jdbc = new JdbcTemplate(ds);
        jdbc.update("INSERT INTO throttle_tenant (id, name) VALUES ('t', 'T')");
        jdbc.update("INSERT INTO throttle_plan (id, code, version, name) VALUES ('p1', 'free', 1, 'Free')");

        // uma única versão ACTIVE por código
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO throttle_plan (id, code, version, name) VALUES ('p2', 'free', 2, 'Free 2')"))
                .isInstanceOf(DataIntegrityViolationException.class);
        jdbc.update("UPDATE throttle_plan SET status = 'DEPRECATED' WHERE id = 'p1'");
        jdbc.update("INSERT INTO throttle_plan (id, code, version, name) VALUES ('p2', 'free', 2, 'Free 2')");

        // uma única contratação aberta por tenant
        jdbc.update("INSERT INTO throttle_tenant_plan (id, tenant_id, plan_id, valid_from) VALUES ('c1', 't', 'p2', CURRENT_TIMESTAMP)");
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO throttle_tenant_plan (id, tenant_id, plan_id, valid_from) VALUES ('c2', 't', 'p2', CURRENT_TIMESTAMP)"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}
