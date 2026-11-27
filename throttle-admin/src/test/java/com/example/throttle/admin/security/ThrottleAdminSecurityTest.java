package com.example.throttle.admin.security;

import com.example.throttle.admin.autoconfigure.ThrottleAdminAutoConfiguration;
import com.example.throttle.admin.tenant.TenantController;
import com.example.throttle.admin.tenant.TenantService;
import com.example.throttle.admin.tenant.TenantWriteController;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import javax.sql.DataSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ThrottleAdminSecurityTest {

    private final WebApplicationContextRunner runner = new WebApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(ThrottleAdminAutoConfiguration.class))
            .withBean(JdbcTemplate.class, () -> new JdbcTemplate(mock(DataSource.class)));

    @Test
    void recusaSubirSemSecurityFilterChain() {
        runner.run(ctx -> assertThat(ctx).hasFailed()
                .getFailure()
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("SecurityFilterChain")
                .hasMessageContaining("throttle.admin.allow-unsecured=true"));
    }

    @Test
    void sobeComSecurityFilterChainRegistrada() {
        runner.withBean(SecurityFilterChain.class, () -> mock(SecurityFilterChain.class))
                .run(ctx -> assertThat(ctx).hasNotFailed().hasSingleBean(TenantService.class));
    }

    @Test
    void sobeComOptInExplicitoAllowUnsecured() {
        runner.withPropertyValues("throttle.admin.allow-unsecured=true")
                .run(ctx -> assertThat(ctx).hasNotFailed().hasSingleBean(TenantService.class));
    }

    @Test
    void podeSerDesligadoMesmoSemSecurityFilterChain() {
        runner.withPropertyValues("throttle.admin.enabled=false")
                .run(ctx -> assertThat(ctx).hasNotFailed().doesNotHaveBean(TenantService.class));
    }

    @Test
    void podeOmitirEscritaDeTenantsMantendoLeitura() {
        runner.withPropertyValues("throttle.admin.allow-unsecured=true")
                .run(ctx -> assertThat(ctx).hasSingleBean(TenantController.class)
                        .hasSingleBean(TenantWriteController.class));

        runner.withPropertyValues("throttle.admin.allow-unsecured=true", "throttle.admin.tenants.write=false")
                .run(ctx -> assertThat(ctx).hasNotFailed()
                        .hasSingleBean(TenantController.class)
                        .doesNotHaveBean(TenantWriteController.class));
    }

    @Test
    void funcionaSemSpringSecurityNoClasspathQuandoOptInExplicito() {
        FilteredClassLoader semSecurity = new FilteredClassLoader("org.springframework.security");
        runner.withClassLoader(semSecurity)
                .run(ctx -> assertThat(ctx).hasFailed()
                        .getFailure()
                        .isInstanceOf(IllegalStateException.class)
                        .hasMessageContaining("SecurityFilterChain"));

        runner.withClassLoader(semSecurity)
                .withPropertyValues("throttle.admin.allow-unsecured=true")
                .run(ctx -> assertThat(ctx).hasNotFailed().hasSingleBean(TenantService.class));
    }

    @Test
    void rejeitaBasePathInvalido() {
        for (String invalido : new String[]{"", "/", "/v1/throttle/", "v1/throttle", "/v1//throttle"}) {
            assertThatThrownBy(() -> ThrottleAdminRoutes.apply(null, invalido))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        runner.withPropertyValues("throttle.admin.allow-unsecured=true", "throttle.admin.base-path=/")
                .run(ctx -> assertThat(ctx).hasFailed());
    }

    @Nested
    @SpringBootTest(classes = SecuredApp.class)
    @AutoConfigureMockMvc
    @TestPropertySource(properties = {
            "spring.datasource.url=jdbc:h2:mem:admin-sec-${random.uuid};DB_CLOSE_DELAY=-1",
            "spring.datasource.username=sa",
            "spring.sql.init.mode=always",
            "spring.sql.init.schema-locations=classpath:db/throttle/h2/V202611270001__tenants_plans_and_limits.sql"
    })
    class RoutesAuthorizationTest {

        @Autowired
        MockMvc mvc;

        @Test
        void aplicaRolesPorRotaComDenyAllNoFim() throws Exception {
            // Sem credenciais -> 401
            mvc.perform(get("/v1/throttle/tenants")).andExpect(status().isUnauthorized());
            mvc.perform(get("/internal/throttle/plans/default")).andExpect(status().isUnauthorized());

            // throttle:policy-read só enxerga /internal/throttle/** (não abre /v1/throttle/**)
            mvc.perform(get("/internal/throttle/plans/default")
                            .with(user("engine-svc").authorities(() -> ThrottleAdminRoles.POLICY_READ)))
                    .andExpect(status().isOk());
            mvc.perform(get("/internal/throttle/tenants/acme")
                            .with(user("engine-svc").authorities(() -> ThrottleAdminRoles.POLICY_READ)))
                    .andExpect(status().isOk());
            mvc.perform(get("/v1/throttle/tenants")
                            .with(user("engine-svc").authorities(() -> ThrottleAdminRoles.POLICY_READ)))
                    .andExpect(status().isForbidden());

            // throttle:read lê /v1/throttle/**, mas não escreve nem acessa /internal/throttle/** (nem via HEAD)
            mvc.perform(get("/v1/throttle/tenants")
                            .with(user("auditor").authorities(() -> ThrottleAdminRoles.READ)))
                    .andExpect(status().isOk());
            mvc.perform(head("/v1/throttle/tenants")
                            .with(user("auditor").authorities(() -> ThrottleAdminRoles.READ)))
                    .andExpect(status().isOk());
            mvc.perform(post("/v1/throttle/tenants")
                            .with(user("auditor").authorities(() -> ThrottleAdminRoles.READ))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"id\":\"t-sec\",\"name\":\"Sec\"}"))
                    .andExpect(status().isForbidden());
            mvc.perform(get("/internal/throttle/plans/default")
                            .with(user("auditor").authorities(() -> ThrottleAdminRoles.READ)))
                    .andExpect(status().isForbidden());
            mvc.perform(head("/internal/throttle/plans/default")
                            .with(user("auditor").authorities(() -> ThrottleAdminRoles.READ)))
                    .andExpect(status().isForbidden());

            // throttle:write permite mutações sob /v1/throttle/**
            mvc.perform(post("/v1/throttle/tenants")
                            .with(user("admin").authorities(() -> ThrottleAdminRoles.WRITE))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"id\":\"t-sec\",\"name\":\"Sec\"}"))
                    .andExpect(status().isCreated());
        }
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class SecuredApp {

        @Bean
        SecurityFilterChain security(HttpSecurity http) throws Exception {
            return http
                    .csrf(AbstractHttpConfigurer::disable)
                    .exceptionHandling(ex -> ex.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
                    .authorizeHttpRequests(routes -> {
                        ThrottleAdminRoutes.apply(routes);
                        routes.anyRequest().denyAll();
                    })
                    .build();
        }
    }
}
