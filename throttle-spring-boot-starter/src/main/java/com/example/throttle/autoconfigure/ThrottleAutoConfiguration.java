package com.example.throttle.autoconfigure;

import com.example.throttle.engine.ThrottleEngine;
import com.example.throttle.engine.ThrottleService;
import com.example.throttle.engine.ThrottleSettings;
import com.example.throttle.engine.UsageMeter;
import com.example.throttle.identity.ClaimTenantResolver;
import com.example.throttle.identity.ClaimUserResolver;
import com.example.throttle.identity.DefaultClientIpResolver;
import com.example.throttle.plan.CachingPlanProvider;
import com.example.throttle.plan.FixedPlanCatalogSource;
import com.example.throttle.plan.PlanCatalog;
import com.example.throttle.plan.PlanCatalogSource;
import com.example.throttle.plan.PlanProvider;
import com.example.throttle.plan.TenantAssignmentSource;
import com.example.throttle.spi.ClientIpResolver;
import com.example.throttle.spi.LimitStore;
import com.example.throttle.spi.LoggingUsageRecorder;
import com.example.throttle.spi.TenantResolver;
import com.example.throttle.spi.ThrottleMetrics;
import com.example.throttle.spi.UsageRecorder;
import com.example.throttle.spi.UserResolver;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

import java.time.Clock;

/**
 * Beans centrais. Todos usam {@code @ConditionalOnMissingBean}: o projeto pode substituir qualquer SPI
 * (plano, resolvers, store, recorder, métricas) declarando o próprio bean.
 */
@AutoConfiguration
@ConditionalOnProperty(prefix = "throttle", name = "enabled", havingValue = "true", matchIfMissing = true)
@EnableConfigurationProperties(ThrottleProperties.class)
public class ThrottleAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public ThrottleSettings throttleSettings(ThrottleProperties props) {
        return ThrottlePropertiesMapper.settings(props);
    }

    @Bean
    @ConditionalOnMissingBean(PlanCatalogSource.class)
    public PlanCatalogSource throttlePlanCatalogSource(ThrottleProperties props) {
        PlanCatalog catalog = ThrottlePropertiesMapper.catalog(props);
        return new FixedPlanCatalogSource(catalog, props.getDefaultPlan());
    }

    @Bean
    @ConditionalOnMissingBean(TenantAssignmentSource.class)
    public TenantAssignmentSource throttleTenantAssignmentSource(ThrottleProperties props) {
        return new PropertiesTenantAssignmentSource(ThrottlePropertiesMapper.assignments(props));
    }

    @Bean
    @ConditionalOnMissingBean(PlanProvider.class)
    public PlanProvider throttlePlanProvider(PlanCatalogSource catalogs, TenantAssignmentSource source,
                                             ThrottleProperties props, ThrottleMetrics metrics) {
        if (props.getPlanSource() == ThrottleProperties.PlanSource.HTTP) {
            throw new IllegalStateException(
                    "throttle.plan-source=http exige spring-boot-restclient/spring-web no classpath e throttle.http-plan.base-url");
        }
        if (props.getPlanSource() == ThrottleProperties.PlanSource.JDBC
                && source instanceof PropertiesTenantAssignmentSource) {
            throw new IllegalStateException(
                    "throttle.plan-source=jdbc exige a dependência throttle-admin e um DataSource/JdbcTemplate configurados");
        }
        return new CachingPlanProvider(catalogs, source, props.getDefaultPlan(), props.getPlanCacheTtl(),
                props.getPlanCacheMaxEntries(), metrics);
    }

    @Bean
    @ConditionalOnMissingBean(TenantResolver.class)
    public TenantResolver throttleTenantResolver(ThrottleProperties props) {
        return new ClaimTenantResolver(props.getIdentity().getTenantClaim());
    }

    @Bean
    @ConditionalOnMissingBean(UserResolver.class)
    public UserResolver throttleUserResolver(ThrottleProperties props) {
        return new ClaimUserResolver(props.getIdentity().getUserClaim());
    }

    @Bean
    @ConditionalOnMissingBean(ClientIpResolver.class)
    public ClientIpResolver throttleClientIpResolver(ThrottleProperties props) {
        return new DefaultClientIpResolver(props.getIp().getHeader(), props.getIp().getTrustedProxies());
    }

    @Bean
    @ConditionalOnMissingBean(UsageRecorder.class)
    public UsageRecorder throttleUsageRecorder() {
        return new LoggingUsageRecorder();
    }

    @Bean
    @ConditionalOnMissingBean(ThrottleMetrics.class)
    public ThrottleMetrics throttleMetrics() {
        return ThrottleMetrics.NOOP;
    }

    @Bean
    @ConditionalOnMissingBean
    public ThrottleEngine throttleEngine(PlanProvider plans, LimitStore store, TenantResolver tenantResolver,
                                         UserResolver userResolver, ClientIpResolver ipResolver,
                                         UsageRecorder recorder, ThrottleMetrics metrics, ThrottleSettings settings) {
        return new ThrottleEngine(plans, store, tenantResolver, userResolver, ipResolver, recorder, metrics,
                settings, Clock.systemUTC());
    }

    @Bean
    @ConditionalOnMissingBean
    public ThrottleService throttleService(ThrottleEngine engine) {
        return new ThrottleService(engine);
    }

    @Bean
    @ConditionalOnMissingBean
    public UsageMeter throttleUsageMeter(UsageRecorder recorder, ThrottleSettings settings) {
        return new UsageMeter(recorder, Clock.systemUTC(), settings.quotaZone());
    }
}
