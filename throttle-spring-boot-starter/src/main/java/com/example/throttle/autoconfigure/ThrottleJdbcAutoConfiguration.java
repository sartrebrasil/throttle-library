package com.example.throttle.autoconfigure;

import com.example.throttle.plan.TenantAssignmentSource;
import com.example.throttle.plans.jdbc.JdbcThrottleCatalog;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Catálogo e contratação lidos direto do banco quando {@code throttle-admin} e um {@link JdbcTemplate}
 * estão presentes (modo {@code jdbc}, ou {@code auto} sem {@code throttle.http-plan.base-url}).
 */
@AutoConfiguration(before = ThrottleAutoConfiguration.class,
        afterName = "org.springframework.boot.jdbc.autoconfigure.JdbcTemplateAutoConfiguration")
@ConditionalOnClass({JdbcTemplate.class, JdbcThrottleCatalog.class})
@ConditionalOnBean(JdbcTemplate.class)
@Conditional(PlanSourceConditions.OnJdbcPlan.class)
@EnableConfigurationProperties(ThrottleProperties.class)
public class ThrottleJdbcAutoConfiguration {

    @Bean(destroyMethod = "shutdown")
    @ConditionalOnMissingBean(name = "throttleJdbcExecutor")
    public ExecutorService throttleJdbcExecutor(ThrottleProperties props) {
        AtomicInteger counter = new AtomicInteger();
        return Executors.newFixedThreadPool(props.getJdbc().getPoolSize(), runnable -> {
            Thread t = new Thread(runnable, "throttle-jdbc-" + counter.incrementAndGet());
            t.setDaemon(true);
            return t;
        });
    }

    @Bean
    @ConditionalOnMissingBean(TenantAssignmentSource.class)
    public JdbcThrottleCatalog throttleJdbcCatalog(
            JdbcTemplate jdbcTemplate,
            @Qualifier("throttleJdbcExecutor") ExecutorService executor,
            ThrottleProperties props) {
        return new JdbcThrottleCatalog(jdbcTemplate, executor, props.getDefaultPlan(), props.getPlanCacheTtl());
    }
}
