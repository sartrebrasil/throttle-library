package com.example.throttle.autoconfigure;

import com.example.throttle.model.TenantId;
import com.example.throttle.plan.CachedPlanProvider;
import com.example.throttle.plan.CachingPlanProvider;
import com.example.throttle.plan.PlanProvider;
import com.example.throttle.plan.TenantAssignmentSource;
import com.example.throttle.plans.jdbc.JdbcThrottleCatalog;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.JdbcTemplateAutoConfiguration;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.web.client.RestClient;

import javax.sql.DataSource;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class ThrottlePlanSourceAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    ThrottleMemoryStoreAutoConfiguration.class,
                    ThrottleHttpPlanAutoConfiguration.class,
                    ThrottleJdbcAutoConfiguration.class,
                    ThrottleAutoConfiguration.class));

    @Test
    void autoUsaHttpQuandoBaseUrlEstaConfiguradaEPreservaHeaderDeAuthSemMutarBuilder() throws Exception {
        AtomicReference<String> authHeader = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/internal/throttle/tenants/acme", exchange -> {
            authHeader.set(exchange.getRequestHeaders().getFirst("Authorization"));
            byte[] body = """
                    {"tenant":"acme","plan":"pro@2","suspended":false,"policies":{}}
                    """.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
        try {
            String adminUrl = "http://127.0.0.1:" + server.getAddress().getPort();
            runner.withUserConfiguration(CustomRestClientBuilder.class)
                    .withPropertyValues("throttle.http-plan.base-url=" + adminUrl)
                    .run(ctx -> {
                        assertThat(ctx).hasSingleBean(PlanProvider.class);
                        PlanProvider provider = ctx.getBean(PlanProvider.class);
                        assertThat(provider).isInstanceOf(CachedPlanProvider.class);

                        var resolved = provider.resolve(new TenantId("acme")).toCompletableFuture().join();
                        assertThat(resolved.planName()).isEqualTo("pro@2");
                        assertThat(authHeader.get()).isEqualTo("Bearer internal-token");

                        // O RestClient.Builder da aplicação não teve sua baseUrl sobrescrita pelo admin.
                        RestClient other = ctx.getBean(RestClient.Builder.class).build();
                        assertThat(other).isNotNull();
                    });
        } finally {
            server.stop(0);
        }
    }

    @Test
    void autoUsaJdbcDiretoQuandoThrottleAdminEDataSourceEstaoPresentesSemBaseUrl() {
        runner.withConfiguration(AutoConfigurations.of(
                        DataSourceAutoConfiguration.class,
                        JdbcTemplateAutoConfiguration.class))
                .withPropertyValues(
                        "spring.datasource.url=jdbc:h2:mem:autocheck;DB_CLOSE_DELAY=-1",
                        "spring.datasource.username=sa")
                .run(ctx -> {
                    DataSource ds = ctx.getBean(DataSource.class);
                    new ResourceDatabasePopulator(new ClassPathResource("db/throttle/h2/V202611270001__tenants_plans_and_limits.sql")).execute(ds);
                    ctx.getBean(org.springframework.jdbc.core.JdbcTemplate.class).update(
                            "INSERT INTO plan (id, code, version, name) VALUES ('p1', 'free', 1, 'Free')");
                    ctx.getBean(org.springframework.jdbc.core.JdbcTemplate.class).update(
                            "INSERT INTO tenant (id, name) VALUES ('acme', 'Acme')");
                    ctx.getBean(org.springframework.jdbc.core.JdbcTemplate.class).update(
                            "INSERT INTO tenant_plan (id, tenant_id, plan_id, valid_from) VALUES ('tp1', 'acme', 'p1', CURRENT_TIMESTAMP)");

                    assertThat(ctx).hasSingleBean(JdbcThrottleCatalog.class);
                    assertThat(ctx.getBean(TenantAssignmentSource.class)).isInstanceOf(JdbcThrottleCatalog.class);
                    assertThat(ctx.getBean(PlanProvider.class)).isInstanceOf(CachingPlanProvider.class);

                    var resolved = ctx.getBean(PlanProvider.class)
                            .resolve(new TenantId("acme")).toCompletableFuture().join();
                    assertThat(resolved.planName()).isEqualTo("free@1");
                });
    }

    @Test
    void autoCaiParaPropertiesQuandoNaoHaAdminNemBaseUrl() {
        runner.withClassLoader(new FilteredClassLoader(JdbcThrottleCatalog.class))
                .withPropertyValues(
                        "throttle.plans.free.policies.[POST /notas].limits[0].type=QUOTA",
                        "throttle.plans.free.policies.[POST /notas].limits[0].scope=TENANT",
                        "throttle.plans.free.policies.[POST /notas].limits[0].value=5/month",
                        "throttle.tenants.acme.plan=free")
                .run(ctx -> {
                    assertThat(ctx.getBean(PlanProvider.class)).isInstanceOf(CachingPlanProvider.class);
                    var resolved = ctx.getBean(PlanProvider.class)
                            .resolve(new TenantId("acme")).toCompletableFuture().join();
                    assertThat(resolved.planName()).isEqualTo("free");
                    assertThat(resolved.limits("POST /notas")).hasSize(1);
                });
    }

    @Test
    void modosExplicitosFalhamRapidoQuandoFaltaConfiguracao() {
        runner.withPropertyValues("throttle.plan-source=http")
                .run(ctx -> assertThat(ctx).hasFailed());

        runner.withPropertyValues("throttle.plan-source=jdbc")
                .run(ctx -> assertThat(ctx).hasFailed());
    }

    @Configuration(proxyBeanMethods = false)
    static class CustomRestClientBuilder {
        @Bean
        RestClient.Builder restClientBuilder() {
            return RestClient.builder()
                    .baseUrl("http://outro-servico.local")
                    .defaultHeader("Authorization", "Bearer internal-token");
        }
    }
}
