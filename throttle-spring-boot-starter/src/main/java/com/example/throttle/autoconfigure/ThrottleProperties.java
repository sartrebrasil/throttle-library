package com.example.throttle.autoconfigure;

import com.example.throttle.engine.ThrottleSettings;
import com.example.throttle.model.LimitType;
import com.example.throttle.model.Mode;
import com.example.throttle.model.Scope;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Propriedades {@code throttle.*}. Estilo JavaBean porque {@code extends} (herança de plano) é palavra reservada. */
@ConfigurationProperties(prefix = "throttle")
public class ThrottleProperties {

    public enum Store { MEMORY, REDIS }

    public enum PlanSource { AUTO, PROPERTIES, JDBC, HTTP }

    @Deprecated(forRemoval = true)
    public enum TenantSource { PROPERTIES, JDBC }

    private static Duration positive(Duration value, String name) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException(name + " deve ser maior que zero");
        }
        return value;
    }

    /** O teto de segurança é um multiplicador do contratado: abaixo de 1 bloquearia antes do limite. */
    private static double multiplier(double value, String name) {
        if (!Double.isFinite(value) || value < 1.0) {
            throw new IllegalArgumentException(name + " deve ser finito e >= 1.0");
        }
        return value;
    }

    private boolean enabled = true;
    private Store store = Store.MEMORY;
    private PlanSource planSource = PlanSource.AUTO;
    private ThrottleSettings.FailMode failMode = ThrottleSettings.FailMode.OPEN;
    private ThrottleSettings.UnresolvedTenant unresolvedTenant = ThrottleSettings.UnresolvedTenant.DENY;
    private String quotaZone = "America/Sao_Paulo";
    private String defaultPlan = "free";
    private String keyPrefix = "throttle";
    private Duration planCacheTtl = Duration.ofSeconds(60);
    private Duration concurrencyLease = Duration.ofSeconds(60);
    /** Máximo de tenants no cache de planos; acima disso saem as entradas vencidas e depois quaisquer. */
    private int planCacheMaxEntries = 100_000;
    private final HardCeiling hardCeiling = new HardCeiling();
    private final Identity identity = new Identity();
    private final Ip ip = new Ip();
    private final Usage usage = new Usage();
    private final Redis redis = new Redis();
    private final Jdbc jdbc = new Jdbc();
    private final HttpPlan httpPlan = new HttpPlan();
    private final Web web = new Web();
    /** Defaults globais: política -> limites. Menor precedência. */
    private Map<String, PolicyProps> defaults = new LinkedHashMap<>();
    private Map<String, PlanProps> plans = new LinkedHashMap<>();
    /** Atribuição por tenant, usada quando a origem efetiva de planos é {@code properties}. */
    private Map<String, TenantProps> tenants = new LinkedHashMap<>();

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public Store getStore() { return store; }
    public void setStore(Store store) { this.store = store; }
    public PlanSource getPlanSource() { return planSource; }
    public void setPlanSource(PlanSource planSource) { this.planSource = planSource == null ? PlanSource.AUTO : planSource; }
    @Deprecated(forRemoval = true)
    public TenantSource getTenantSource() {
        return planSource == PlanSource.JDBC ? TenantSource.JDBC : TenantSource.PROPERTIES;
    }
    @Deprecated(forRemoval = true)
    public void setTenantSource(TenantSource tenantSource) {
        if (tenantSource != null) {
            this.planSource = tenantSource == TenantSource.JDBC ? PlanSource.JDBC : PlanSource.PROPERTIES;
        }
    }
    public ThrottleSettings.FailMode getFailMode() { return failMode; }
    public void setFailMode(ThrottleSettings.FailMode failMode) { this.failMode = failMode; }
    public ThrottleSettings.UnresolvedTenant getUnresolvedTenant() { return unresolvedTenant; }
    public void setUnresolvedTenant(ThrottleSettings.UnresolvedTenant unresolvedTenant) { this.unresolvedTenant = unresolvedTenant; }
    public String getQuotaZone() { return quotaZone; }
    public void setQuotaZone(String quotaZone) { this.quotaZone = quotaZone; }
    public String getDefaultPlan() { return defaultPlan; }
    public void setDefaultPlan(String defaultPlan) { this.defaultPlan = defaultPlan; }
    public String getKeyPrefix() { return keyPrefix; }
    public void setKeyPrefix(String keyPrefix) { this.keyPrefix = keyPrefix; }
    public Duration getPlanCacheTtl() { return planCacheTtl; }
    public void setPlanCacheTtl(Duration planCacheTtl) { this.planCacheTtl = positive(planCacheTtl, "throttle.plan-cache-ttl"); }
    public int getPlanCacheMaxEntries() { return planCacheMaxEntries; }
    public void setPlanCacheMaxEntries(int planCacheMaxEntries) {
        if (planCacheMaxEntries < 1) {
            throw new IllegalArgumentException("throttle.plan-cache-max-entries deve ser >= 1");
        }
        this.planCacheMaxEntries = planCacheMaxEntries;
    }
    public Duration getConcurrencyLease() { return concurrencyLease; }
    public void setConcurrencyLease(Duration concurrencyLease) { this.concurrencyLease = positive(concurrencyLease, "throttle.concurrency-lease"); }
    public HardCeiling getHardCeiling() { return hardCeiling; }
    public Identity getIdentity() { return identity; }
    public Ip getIp() { return ip; }
    public Usage getUsage() { return usage; }
    public Redis getRedis() { return redis; }
    public Jdbc getJdbc() { return jdbc; }
    public HttpPlan getHttpPlan() { return httpPlan; }
    public Web getWeb() { return web; }
    public Map<String, PolicyProps> getDefaults() { return defaults; }
    public void setDefaults(Map<String, PolicyProps> defaults) { this.defaults = defaults; }
    public Map<String, PlanProps> getPlans() { return plans; }
    public void setPlans(Map<String, PlanProps> plans) { this.plans = plans; }
    public Map<String, TenantProps> getTenants() { return tenants; }
    public void setTenants(Map<String, TenantProps> tenants) { this.tenants = tenants; }

    /** Multiplicador do teto de segurança por tipo de limite. */
    public static class HardCeiling {
        private double quota = 2.0;
        private double rate = 2.0;
        private double concurrency = 1.5;
        /** Fração do teto em que se emite o aviso preventivo. */
        private double warnAt = 0.8;

        public double getQuota() { return quota; }
        public void setQuota(double quota) { this.quota = multiplier(quota, "throttle.hard-ceiling.quota"); }
        public double getRate() { return rate; }
        public void setRate(double rate) { this.rate = multiplier(rate, "throttle.hard-ceiling.rate"); }
        public double getConcurrency() { return concurrency; }
        public void setConcurrency(double concurrency) { this.concurrency = multiplier(concurrency, "throttle.hard-ceiling.concurrency"); }
        public double getWarnAt() { return warnAt; }
        public void setWarnAt(double warnAt) {
            if (!(warnAt > 0 && warnAt <= 1)) {
                throw new IllegalArgumentException("throttle.hard-ceiling.warn-at deve estar entre 0 (exclusivo) e 1");
            }
            this.warnAt = warnAt;
        }
    }

    public static class Identity {
        private String tenantClaim = "tenant_id";
        private String userClaim = "sub";
        private String clientClaim = "azp";

        public String getTenantClaim() { return tenantClaim; }
        public void setTenantClaim(String tenantClaim) { this.tenantClaim = tenantClaim; }
        public String getUserClaim() { return userClaim; }
        public void setUserClaim(String userClaim) { this.userClaim = userClaim; }
        public String getClientClaim() { return clientClaim; }
        public void setClientClaim(String clientClaim) { this.clientClaim = clientClaim; }
    }

    public static class Ip {
        private String header = "X-Forwarded-For";
        /** IPs ou CIDRs de proxies confiáveis. Vazio = ignora o header e usa o endereço da conexão. */
        private List<String> trustedProxies = new ArrayList<>();

        public String getHeader() { return header; }
        public void setHeader(String header) { this.header = header; }
        public List<String> getTrustedProxies() { return trustedProxies; }
        public void setTrustedProxies(List<String> trustedProxies) { this.trustedProxies = trustedProxies; }
    }

    public static class Usage {
        private boolean enabled = true;
        /** Requisição que falha depois de contabilizada devolve a cota e emite evento de compensação. */
        private boolean compensateOnError = false;

        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean enabled) { this.enabled = enabled; }
        public boolean isCompensateOnError() { return compensateOnError; }
        public void setCompensateOnError(boolean compensateOnError) { this.compensateOnError = compensateOnError; }
    }

    public static class Redis {
        /** Motor do rate no Redis: script Lua próprio (padrão) ou Bucket4j (exige bucket4j_jdk17-lettuce). */
        public enum RateEngine { LUA, BUCKET4J }

        private String uri = "redis://localhost:6379";
        private RateEngine rateEngine = RateEngine.LUA;
        /** Só para rate-engine=bucket4j: quanto tempo o balde fica no Redis depois de reabastecido. */
        private Duration bucket4jKeepAfterRefill = Duration.ofMinutes(1);

        public String getUri() { return uri; }
        public void setUri(String uri) { this.uri = uri; }
        public RateEngine getRateEngine() { return rateEngine; }
        public void setRateEngine(RateEngine rateEngine) { this.rateEngine = rateEngine; }
        public Duration getBucket4jKeepAfterRefill() { return bucket4jKeepAfterRefill; }
        public void setBucket4jKeepAfterRefill(Duration bucket4jKeepAfterRefill) { this.bucket4jKeepAfterRefill = bucket4jKeepAfterRefill; }
    }

    public static class Jdbc {
        /** Threads do executor que roda as consultas de plano (JDBC é bloqueante). */
        private int poolSize = 4;

        public int getPoolSize() { return poolSize; }
        public void setPoolSize(int poolSize) {
            if (poolSize < 1) {
                throw new IllegalArgumentException("throttle.jdbc.pool-size deve ser >= 1");
            }
            this.poolSize = poolSize;
        }
    }

    /** Cliente HTTP que lê o plano resolvido no {@code throttle-admin}. */
    public static class HttpPlan {
        static final Duration DEFAULT_CONNECT_TIMEOUT = Duration.ofSeconds(2);
        static final Duration DEFAULT_READ_TIMEOUT = Duration.ofSeconds(2);
        static final Duration DEFAULT_REQUEST_TIMEOUT = Duration.ofSeconds(3);

        private String baseUrl;
        /** Ausência usa o dobro de {@code throttle.plan-cache-ttl}. Zero desliga a resposta antiga. */
        private Duration staleFor;
        private Duration connectTimeout = DEFAULT_CONNECT_TIMEOUT;
        private Duration readTimeout = DEFAULT_READ_TIMEOUT;
        /** Prazo da chamada inteira, para o cache poder servir a resposta antiga mesmo em conexão pendurada. */
        private Duration requestTimeout = DEFAULT_REQUEST_TIMEOUT;

        public String getBaseUrl() { return baseUrl; }
        public void setBaseUrl(String baseUrl) { this.baseUrl = baseUrl; }
        public Duration getStaleFor() { return staleFor; }
        public void setStaleFor(Duration staleFor) {
            if (staleFor != null && staleFor.isNegative()) {
                throw new IllegalArgumentException("throttle.http-plan.stale-for não pode ser negativo");
            }
            this.staleFor = staleFor;
        }
        public Duration getConnectTimeout() { return finite(connectTimeout, DEFAULT_CONNECT_TIMEOUT); }
        public void setConnectTimeout(Duration connectTimeout) { this.connectTimeout = connectTimeout; }
        public Duration getReadTimeout() { return finite(readTimeout, DEFAULT_READ_TIMEOUT); }
        public void setReadTimeout(Duration readTimeout) { this.readTimeout = readTimeout; }
        public Duration getRequestTimeout() { return finite(requestTimeout, DEFAULT_REQUEST_TIMEOUT); }
        public void setRequestTimeout(Duration requestTimeout) { this.requestTimeout = requestTimeout; }

        private static Duration finite(Duration value, Duration fallback) {
            return value == null || value.isZero() || value.isNegative() ? fallback : value;
        }
    }

    public static class Web {
        /** Ordem do WebFilter reativo. O filtro de segurança do WebFlux usa -100, então use um valor maior. */
        private int order = 0;

        public int getOrder() { return order; }
        public void setOrder(int order) { this.order = order; }
    }

    public static class PolicyProps {
        private List<LimitProps> limits = new ArrayList<>();

        public List<LimitProps> getLimits() { return limits; }
        public void setLimits(List<LimitProps> limits) { this.limits = limits; }
    }

    public static class LimitProps {
        private LimitType type;
        private Scope scope;
        /** {@code 10/s}, {@code 5000/month} ou {@code 20} (concorrência). */
        private String value;
        private Mode mode = Mode.BLOCK;
        private Long burst;
        private Double ceilingMultiplier;
        /** Teto absoluto na mesma unidade do limite; vence o multiplicador. */
        private Long ceiling;

        public LimitType getType() { return type; }
        public void setType(LimitType type) { this.type = type; }
        public Scope getScope() { return scope; }
        public void setScope(Scope scope) { this.scope = scope; }
        public String getValue() { return value; }
        public void setValue(String value) { this.value = value; }
        public Mode getMode() { return mode; }
        public void setMode(Mode mode) { this.mode = mode; }
        public Long getBurst() { return burst; }
        public void setBurst(Long burst) { this.burst = burst; }
        public Double getCeilingMultiplier() { return ceilingMultiplier; }
        public void setCeilingMultiplier(Double ceilingMultiplier) { this.ceilingMultiplier = ceilingMultiplier; }
        public Long getCeiling() { return ceiling; }
        public void setCeiling(Long ceiling) { this.ceiling = ceiling; }
    }

    public static class PlanProps {
        private String extendsPlan;
        private boolean softByDefault;
        private Map<String, PolicyProps> policies = new LinkedHashMap<>();

        /** Propriedade {@code extends}: o nome do campo não pode ser a palavra reservada. */
        public String getExtends() { return extendsPlan; }
        public void setExtends(String extendsPlan) { this.extendsPlan = extendsPlan; }
        public boolean isSoftByDefault() { return softByDefault; }
        public void setSoftByDefault(boolean softByDefault) { this.softByDefault = softByDefault; }
        public Map<String, PolicyProps> getPolicies() { return policies; }
        public void setPolicies(Map<String, PolicyProps> policies) { this.policies = policies; }
    }

    public static class TenantProps {
        private String plan;
        /** Política -> limites que sobrescrevem o plano. */
        private Map<String, List<LimitProps>> overrides = new LinkedHashMap<>();

        public String getPlan() { return plan; }
        public void setPlan(String plan) { this.plan = plan; }
        public Map<String, List<LimitProps>> getOverrides() { return overrides; }
        public void setOverrides(Map<String, List<LimitProps>> overrides) { this.overrides = overrides; }
    }
}
