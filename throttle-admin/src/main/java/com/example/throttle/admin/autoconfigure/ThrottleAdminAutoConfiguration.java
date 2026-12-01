package com.example.throttle.admin.autoconfigure;

import com.example.throttle.spi.ThrottleMetrics;
import com.example.throttle.admin.audit.AuditLog;
import com.example.throttle.admin.audit.JdbcAuditLog;
import java.util.function.Supplier;
import com.example.throttle.admin.contract.ContractController;
import com.example.throttle.admin.contract.ContractRepository;
import com.example.throttle.admin.contract.ContractService;
import com.example.throttle.admin.delivery.PolicyDeliveryController;
import com.example.throttle.admin.delivery.PolicyDeliveryService;
import com.example.throttle.admin.override.OverrideController;
import com.example.throttle.admin.override.OverrideRepository;
import com.example.throttle.admin.override.OverrideService;
import com.example.throttle.admin.plan.PlanController;
import com.example.throttle.admin.plan.PlanRepository;
import com.example.throttle.admin.plan.PlanService;
import com.example.throttle.admin.security.ThrottleAdminSecurityGuard;
import com.example.throttle.admin.shared.CacheInvalidator;
import com.example.throttle.admin.shared.ThrottleAdminExceptionHandler;
import com.example.throttle.admin.tenant.TenantController;
import com.example.throttle.admin.tenant.TenantRepository;
import com.example.throttle.admin.tenant.TenantService;
import com.example.throttle.admin.tenant.TenantWriteController;
import com.example.throttle.plan.CachedPlanProvider;
import com.example.throttle.plan.CachingPlanProvider;
import com.example.throttle.plan.PlanProvider;
import com.example.throttle.plan.TenantAssignmentSource;
import com.example.throttle.plans.jdbc.JdbcThrottleCatalog;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.convert.DurationStyle;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Sobe a API de cadastro e o endpoint interno de planos resolvidos quando {@code throttle-admin}
 * está no classpath de uma aplicação servlet com {@link JdbcTemplate}.
 * Recusa subir sem um {@code SecurityFilterChain}, a menos que {@code throttle.admin.allow-unsecured=true}.
 */
@AutoConfiguration(afterName = {
        "org.springframework.boot.jdbc.autoconfigure.JdbcTemplateAutoConfiguration",
        "org.springframework.boot.jdbc.autoconfigure.DataSourceTransactionManagerAutoConfiguration",
        "org.springframework.boot.transaction.autoconfigure.TransactionAutoConfiguration",
        "com.example.throttle.autoconfigure.ThrottleAutoConfiguration"
})
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnClass(JdbcTemplate.class)
@ConditionalOnBean(JdbcTemplate.class)
@ConditionalOnProperty(prefix = "throttle.admin", name = "enabled", havingValue = "true", matchIfMissing = true)
@EnableConfigurationProperties(ThrottleAdminProperties.class)
@Import({
        ThrottleAdminExceptionHandler.class,
        TenantController.class,
        PlanController.class,
        ContractController.class,
        OverrideController.class,
        PolicyDeliveryController.class,
        ThrottleAdminAutoConfiguration.TenantWritesConfiguration.class
})
public class ThrottleAdminAutoConfiguration {

    private final List<PlanProvider> extraProvidersToInvalidate = new CopyOnWriteArrayList<>();

    @Bean
    public ThrottleAdminSecurityGuard throttleAdminSecurityGuard(
            ListableBeanFactory beans,
            ThrottleAdminProperties props) {
        return new ThrottleAdminSecurityGuard(beans, props.isAllowUnsecured(), props.getBasePath());
    }

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean(name = "throttleAdminJdbcExecutor")
    public ExecutorService throttleAdminJdbcExecutor() {
        return Executors.newVirtualThreadPerTaskExecutor();
    }

    @Bean
    @ConditionalOnMissingBean(JdbcThrottleCatalog.class)
    public JdbcThrottleCatalog throttleAdminJdbcCatalog(
            JdbcTemplate jdbc,
            @Qualifier("throttleAdminJdbcExecutor") ExecutorService executor,
            @Value("${throttle.default-plan:free}") String defaultPlan,
            @Value("${throttle.plan-cache-ttl:60s}") String ttl) {
        return new JdbcThrottleCatalog(jdbc, executor, defaultPlan, DurationStyle.detectAndParse(ttl));
    }

    @Bean
    @ConditionalOnMissingBean(PlanProvider.class)
    public PlanProvider throttleAdminPlanProvider(
            JdbcThrottleCatalog catalog,
            @Value("${throttle.default-plan:free}") String defaultPlan,
            @Value("${throttle.plan-cache-ttl:60s}") String ttl,
            @Value("${throttle.plan-cache-max-entries:100000}") int maxEntries,
            ObjectProvider<ThrottleMetrics> metrics) {
        return new CachingPlanProvider(catalog, catalog, defaultPlan, DurationStyle.detectAndParse(ttl),
                maxEntries, metrics.getIfAvailable(() -> ThrottleMetrics.NOOP));
    }

    @Bean
    @ConditionalOnMissingBean(TransactionOperations.class)
    public TransactionTemplate throttleAdminTransactionOperations(
            ObjectProvider<PlatformTransactionManager> txManager,
            JdbcTemplate jdbc) {
        PlatformTransactionManager manager = txManager.getIfAvailable(
                () -> new DataSourceTransactionManager(jdbc.getDataSource()));
        return new TransactionTemplate(manager);
    }

    @Bean
    @ConditionalOnMissingBean
    public CacheInvalidator throttleAdminCacheInvalidator(
            ObjectProvider<JdbcThrottleCatalog> catalogs,
            ObjectProvider<PlanProvider> plans) {
        return new CacheInvalidator(() -> {
            catalogs.orderedStream().forEach(JdbcThrottleCatalog::invalidate);
            plans.orderedStream().forEach(PlanProvider::invalidateAll);
            extraProvidersToInvalidate.forEach(PlanProvider::invalidateAll);
        });
    }

    /** Quem fez a mudança, para a auditoria. Sem Spring Security (ou sem autenticação) vale "unknown". */
    @Bean
    @ConditionalOnMissingBean(name = "throttleAdminActor")
    public Supplier<String> throttleAdminActor() {
        return ThrottleAdminActors.resolver();
    }

    @Bean
    @ConditionalOnMissingBean(AuditLog.class)
    public AuditLog throttleAdminAuditLog(JdbcTemplate jdbc,
                                          @Qualifier("throttleAdminActor") Supplier<String> actor) {
        return new JdbcAuditLog(jdbc, actor);
    }

    @Bean
    @ConditionalOnMissingBean
    public TenantRepository throttleTenantRepository(JdbcTemplate jdbc) {
        return new TenantRepository(jdbc);
    }

    @Bean
    @ConditionalOnMissingBean
    public TenantService throttleTenantService(TenantRepository repo, TransactionOperations tx,
                                               CacheInvalidator cacheInvalidator, AuditLog audit) {
        return new TenantService(repo, tx, cacheInvalidator, audit);
    }

    @Bean
    @ConditionalOnMissingBean
    public PlanRepository throttlePlanRepository(JdbcTemplate jdbc) {
        return new PlanRepository(jdbc);
    }

    @Bean
    @ConditionalOnMissingBean
    public PlanService throttlePlanService(PlanRepository repo, TransactionOperations tx,
                                           CacheInvalidator cacheInvalidator, AuditLog audit) {
        return new PlanService(repo, tx, cacheInvalidator, audit);
    }

    @Bean
    @ConditionalOnMissingBean
    public ContractRepository throttleContractRepository(JdbcTemplate jdbc) {
        return new ContractRepository(jdbc);
    }

    @Bean
    @ConditionalOnMissingBean
    public ContractService throttleContractService(ContractRepository repo, TenantService tenantService,
                                                   PlanService planService, TransactionOperations tx,
                                                   CacheInvalidator cacheInvalidator, AuditLog audit) {
        return new ContractService(repo, tenantService, planService, tx, cacheInvalidator, audit);
    }

    @Bean
    @ConditionalOnMissingBean
    public OverrideRepository throttleOverrideRepository(JdbcTemplate jdbc) {
        return new OverrideRepository(jdbc);
    }

    @Bean
    @ConditionalOnMissingBean
    public OverrideService throttleOverrideService(OverrideRepository repo, TenantService tenantService,
                                                   ContractService contractService, PlanService planService,
                                                   TransactionOperations tx, CacheInvalidator cacheInvalidator,
                                                   AuditLog audit) {
        return new OverrideService(repo, tenantService, contractService, planService, tx, cacheInvalidator, audit);
    }

    @Bean
    @ConditionalOnMissingBean
    public PolicyDeliveryService throttlePolicyDeliveryService(
            JdbcThrottleCatalog catalog,
            ObjectProvider<PlanProvider> primaryProvider,
            ObjectProvider<TenantAssignmentSource> assignmentSource,
            @Value("${throttle.default-plan:free}") String defaultPlan,
            @Value("${throttle.plan-cache-ttl:60s}") String ttl) {
        PlanProvider chosen = primaryProvider.getIfAvailable();
        if (chosen == null
                || chosen instanceof CachedPlanProvider
                || !(assignmentSource.getIfAvailable() instanceof JdbcThrottleCatalog)) {
            CachingPlanProvider jdbcProvider = new CachingPlanProvider(
                    catalog, catalog, defaultPlan, DurationStyle.detectAndParse(ttl));
            extraProvidersToInvalidate.add(jdbcProvider);
            chosen = jdbcProvider;
        }
        return new PolicyDeliveryService(chosen, defaultPlan);
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(prefix = "throttle.admin.tenants", name = "write", havingValue = "true", matchIfMissing = true)
    @Import(TenantWriteController.class)
    static class TenantWritesConfiguration {
    }
}
