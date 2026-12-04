package com.example.throttle.engine;

import com.example.throttle.engine.ThrottleSettings.FailMode;
import com.example.throttle.model.AcquireResult;
import com.example.throttle.model.LimitId;
import com.example.throttle.model.LimitResult;
import com.example.throttle.model.LimitSpec;
import com.example.throttle.model.Mode;
import com.example.throttle.model.Outcome;
import com.example.throttle.model.Permit;
import com.example.throttle.model.RateParams;
import com.example.throttle.model.Scope;
import com.example.throttle.model.TenantId;
import com.example.throttle.model.ThrottleRequest;
import com.example.throttle.model.ThrottleSubject;
import com.example.throttle.model.UsageEvent;
import com.example.throttle.plan.PlanNotFoundException;
import com.example.throttle.plan.PlanProvider;
import com.example.throttle.plan.ResolvedPlan;
import com.example.throttle.spi.ClientIpResolver;
import com.example.throttle.spi.LimitStore;
import com.example.throttle.spi.TenantResolver;
import com.example.throttle.spi.ThrottleMetrics;
import com.example.throttle.spi.UsageRecorder;
import com.example.throttle.spi.UserResolver;

import java.time.Clock;
import java.time.Duration;
import java.time.YearMonth;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Motor de avaliação. Resolve identidade e plano, combina as camadas de valores
 * (override do tenant &gt; plano &gt; anotação &gt; default global) e avalia os limites na ordem
 * concorrência, rate, cota. Nunca bloqueia: toda E/S passa por {@link CompletionStage}.
 */
public final class ThrottleEngine {

    private static final System.Logger LOG = System.getLogger(ThrottleEngine.class.getName());
    private static final long QUOTA_TTL_MARGIN_MILLIS = Duration.ofDays(3).toMillis();

    private final PlanProvider plans;
    private final LimitStore store;
    private final TenantResolver tenantResolver;
    private final UserResolver userResolver;
    private final ClientIpResolver ipResolver;
    private final UsageRecorder recorder;
    private final ThrottleMetrics metrics;
    private final ThrottleSettings settings;
    private final Clock clock;
    // uma queda do store degrada toda requisição: loga uma vez por intervalo, não uma por requisição
    private final LogThrottle failureLog = new LogThrottle(Duration.ofSeconds(30), System.nanoTime());

    /** Maior custo aceito por avaliação. */
    public static final long MAX_COST = 1_000_000_000L;

    public ThrottleEngine(PlanProvider plans, LimitStore store, TenantResolver tenantResolver,
                          UserResolver userResolver, ClientIpResolver ipResolver, UsageRecorder recorder,
                          ThrottleMetrics metrics, ThrottleSettings settings, Clock clock) {
        this.plans = plans;
        this.store = store;
        this.tenantResolver = tenantResolver;
        this.userResolver = userResolver;
        this.ipResolver = ipResolver;
        this.recorder = recorder;
        this.metrics = metrics;
        this.settings = settings;
        this.clock = clock;
    }

    /** Avalia uma requisição, resolvendo tenant, usuário e IP com os resolvers configurados. */
    public CompletionStage<Decision> evaluate(String policy, Collection<LimitSpec> annotationLimits,
                                              ThrottleRequest request) {
        requirePolicy(policy);
        CompletionStage<Optional<TenantId>> tenantStage;
        try {
            tenantStage = tenantResolver.resolve(request);
        } catch (RuntimeException e) {
            return CompletableFuture.completedFuture(onFailure(policy, e));
        }
        return tenantStage
                .thenCompose(tenant -> {
                    ThrottleSubject subject = new ThrottleSubject(
                            tenant.orElse(null),
                            userResolver.resolve(request).orElse(null),
                            ipResolver.resolve(request),
                            request.claim(settings.clientClaim()).orElse(null));
                    return evaluate(policy, annotationLimits, subject, correlationOf(request));
                })
                .handle((d, ex) -> ex == null ? d : failureDecision(policy, ex));
    }

    /** Avalia para uma identidade já resolvida (API programática, filas). */
    public CompletionStage<Decision> evaluate(String policy, Collection<LimitSpec> annotationLimits,
                                              ThrottleSubject subject, String correlationId) {
        return evaluate(policy, annotationLimits, subject, correlationId, 1);
    }

    /**
     * Como acima, mas a cota consome {@code cost} unidades (um lote de 500 itens custa 500). Rate e concorrência
     * seguem contando uma requisição. O custo vem do código do serviço, nunca de um header do cliente.
     */
    public CompletionStage<Decision> evaluate(String policy, Collection<LimitSpec> annotationLimits,
                                              ThrottleSubject subject, String correlationId, long cost) {
        requirePolicy(policy);
        if (cost < 1 || cost > MAX_COST) {
            throw new IllegalArgumentException("cost deve estar entre 1 e " + MAX_COST);
        }
        CompletionStage<ResolvedPlan> plan;
        try {
            if (subject.tenant() == null) {
                switch (settings.unresolvedTenant()) {
                    case SKIP:
                        return CompletableFuture.completedFuture(Decision.allowed());
                    case DENY:
                        return CompletableFuture.completedFuture(Decision.rejected(
                                new Rejection(policy, null, null, Rejection.Reason.UNRESOLVED_TENANT, 0)));
                    default:
                        plan = plans.defaultPlan(settings.defaultPlan());
                }
            } else {
                plan = plans.resolve(subject.tenant());
            }
        } catch (RuntimeException e) {
            return CompletableFuture.completedFuture(failureDecision(policy, e));
        }
        return plan
                .thenCompose(p -> p.suspended()
                        ? CompletableFuture.completedFuture(Decision.rejected(
                                new Rejection(policy, null, null, Rejection.Reason.TENANT_SUSPENDED, 0)))
                        : run(policy, merge(policy, annotationLimits, p), subject, correlationId, cost))
                .handle((d, ex) -> ex == null ? d : failureDecision(policy, ex));
    }

    private static void requirePolicy(String policy) {
        if (policy == null || policy.isBlank()) {
            throw new IllegalArgumentException("policy não pode ser vazia");
        }
    }

    // ---------------------------------------------------------------- composição de valores

    private Map<LimitId, LimitSpec> merge(String policy, Collection<LimitSpec> annotation, ResolvedPlan plan) {
        Map<LimitId, LimitSpec> m = new LinkedHashMap<>();
        settings.globalDefaults().getOrDefault(policy, List.of()).forEach(l -> m.put(l.id(), l));
        annotation.forEach(l -> m.put(l.id(), l));
        m.putAll(plan.limits(policy));
        return m;
    }

    // ---------------------------------------------------------------- execução

    private CompletionStage<Decision> run(String policy, Map<LimitId, LimitSpec> limits,
                                          ThrottleSubject subject, String correlationId, long cost) {
        // Limite cujo escopo não tem identidade (ex.: USER em requisição anônima) não se aplica.
        List<LimitSpec> ordered = limits.values().stream()
                .filter(l -> subject.idFor(l.scope()) != null)
                .sorted(Comparator.comparing(LimitSpec::type).thenComparing(LimitSpec::scope))
                .toList();
        Run run = new Run(policy, subject, correlationId, cost);
        return step(run, ordered, 0).thenApply(rejection ->
                rejection == null ? allowedDecision(run) : rejectedDecision(run, rejection));
    }

    private CompletionStage<Rejection> step(Run run, List<LimitSpec> list, int i) {
        if (i >= list.size()) {
            return CompletableFuture.completedFuture(null);
        }
        return apply(run, list.get(i)).thenCompose(rejection ->
                rejection != null ? CompletableFuture.completedFuture(rejection) : step(run, list, i + 1));
    }

    private CompletionStage<Rejection> apply(Run run, LimitSpec spec) {
        String key = settings.keyPrefix() + ":" + spec.type().name().toLowerCase() + ":" + run.policy
                + ":" + spec.scope() + ":" + run.subject.idFor(spec.scope());
        long started = System.nanoTime();
        try {
            return (switch (spec.type()) {
                case CONCURRENCY -> concurrency(run, spec, key);
                case RATE -> rate(run, spec, key);
                case QUOTA -> quota(run, spec, key);
            }).whenComplete((r, ex) -> metrics.storeLatency(spec.type().name().toLowerCase(), System.nanoTime() - started));
        } catch (RuntimeException e) {
            return CompletableFuture.completedFuture(storeFailure(run, e));
        }
    }

    private CompletionStage<Rejection> concurrency(Run run, LimitSpec spec, String key) {
        long ceiling = spec.ceiling(settings.concurrencyCeiling());
        CompletionStage<AcquireResult> stage =
                store.acquire(key, spec.amount(), ceiling, spec.mode(), settings.concurrencyLease());
        return guard(run, stage, ar -> {
            if (ar.permit() != null) {
                run.permits.add(ar.permit());
                run.permitScopes.add(spec.scope());
                metrics.concurrencyActive(run.policy, spec.scope(), 1);
            }
            LimitResult r = ar.result();
            run.observe(spec, r, resetSeconds(spec));
            if (spec.mode() == Mode.ALLOW_AND_METER) {
                metrics.ceilingRatio(run.policy, spec.type(), spec.scope(), (double) r.used() / ceiling);
            }
            return judge(run, spec, r);
        });
    }

    private CompletionStage<Rejection> rate(Run run, LimitSpec spec, String key) {
        RateParams params = RateParams.of(spec, settings.rateCeiling());
        return guard(run, store.tryConsumeRate(key, params, spec.mode()), r -> {
            run.observe(spec, r, resetSeconds(spec));
            return judge(run, spec, r);
        });
    }

    private CompletionStage<Rejection> quota(Run run, LimitSpec spec, String key) {
        String period = currentPeriod();
        String quotaKey = key + ":" + period;
        long ceiling = spec.ceiling(settings.quotaCeiling());
        CompletionStage<LimitResult> stage =
                store.consumeQuota(quotaKey, spec.amount(), ceiling, spec.mode(), run.cost, quotaTtlMillis());
        return guard(run, stage, r -> {
            run.observe(spec, r, resetSeconds(spec));
            if (r.outcome() == Outcome.ALLOWED || r.outcome() == Outcome.SOFT_EXCEEDED) {
                UsageEvent event = null;
                if (r.outcome() == Outcome.SOFT_EXCEEDED && r.excess() > 0) {
                    metrics.quotaExcess(run.policy, spec.scope(), r.excess());
                    if (settings.usageEnabled()) {
                        event = UsageEvent.quotaExceeded(run.subject, run.policy, spec.scope(), period,
                                spec.amount(), r.used(), r.excess(), clock.instant(), run.correlationId);
                        run.pending.add(event);
                    }
                }
                run.quotas.add(new QuotaConsumption(quotaKey, run.cost, event));
                if (spec.mode() == Mode.ALLOW_AND_METER) {
                    warnIfNeeded(run, spec, r, ceiling);
                }
            }
            return judge(run, spec, r);
        });
    }

    private <R> CompletionStage<Rejection> guard(Run run, CompletionStage<R> stage, Function<R, Rejection> onResult) {
        return stage.handle((result, ex) -> ex != null ? storeFailure(run, ex) : onResult.apply(result));
    }

    private Rejection judge(Run run, LimitSpec spec, LimitResult r) {
        metrics.decision(run.policy, spec.type(), spec.scope(), r.outcome());
        return switch (r.outcome()) {
            case SOFT_EXCEEDED -> {
                run.overage = true;
                yield null;
            }
            case BLOCKED -> new Rejection(run.policy, spec.type(), spec.scope(),
                    Rejection.Reason.LIMIT, retrySeconds(spec, r));
            case CEILING_BLOCKED -> new Rejection(run.policy, spec.type(), spec.scope(),
                    Rejection.Reason.HARD_CEILING, retrySeconds(spec, r));
            case ALLOWED -> null;
        };
    }

    /** Aviso preventivo: loga uma vez, no momento em que o consumo cruza {@code warnAt} do teto. */
    private void warnIfNeeded(Run run, LimitSpec spec, LimitResult r, long ceiling) {
        double ratio = (double) r.used() / ceiling;
        metrics.ceilingRatio(run.policy, spec.type(), spec.scope(), ratio);
        double threshold = settings.warnAt() * ceiling;
        if (r.used() - run.cost < threshold && r.used() >= threshold) {
            LOG.log(System.Logger.Level.WARNING,
                    "Tenant {0} chegou a {1}% do teto de segurança da cota (policy={2}, escopo={3}, usado={4}, teto={5})",
                    run.subject.tenant(), Math.round(ratio * 100), run.policy, spec.scope(), r.used(), ceiling);
        }
    }

    // ---------------------------------------------------------------- desfecho

    private Decision allowedDecision(Run run) {
        run.pending.forEach(this::recordEvent);
        return new Decision(null, run.overage, run.info, run.quotaRemaining, failed -> complete(run, failed));
    }

    private Decision rejectedDecision(Run run, Rejection rejection) {
        // Desfaz o que a avaliação parcial já tinha consumido e descarta eventos pendentes.
        releasePermits(run);
        run.quotas.forEach(q -> safe(() -> store.compensateQuota(q.key(), q.units())));
        return Decision.rejected(rejection);
    }

    private CompletionStage<Void> complete(Run run, boolean failed) {
        List<CompletableFuture<Void>> pending = new ArrayList<>();
        pending.addAll(releasePermits(run));
        if (failed && settings.compensateOnError()) {
            for (QuotaConsumption q : run.quotas) {
                pending.add(safe(() -> store.compensateQuota(q.key(), q.units())));
                if (q.event() != null && settings.usageEnabled()) {
                    recordEvent(q.event().compensation(clock.instant()));
                }
            }
        }
        return CompletableFuture.allOf(pending.toArray(new CompletableFuture[0]));
    }

    private List<CompletableFuture<Void>> releasePermits(Run run) {
        List<CompletableFuture<Void>> released = new ArrayList<>();
        for (int i = 0; i < run.permits.size(); i++) {
            Permit p = run.permits.get(i);
            released.add(safe(() -> store.release(p)));
            metrics.concurrencyActive(run.policy, run.permitScopes.get(i), -1);
        }
        return released;
    }

    private void recordEvent(UsageEvent event) {
        try {
            recorder.record(event).whenComplete((v, ex) -> {
                if (ex != null) {
                    LOG.log(System.Logger.Level.ERROR, "Falha ao registrar evento de uso " + event.eventId(), ex);
                }
            });
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.ERROR, "Falha ao registrar evento de uso " + event.eventId(), e);
        }
    }

    private CompletableFuture<Void> safe(Supplier<CompletionStage<Void>> op) {
        try {
            return op.get().toCompletableFuture().exceptionally(ex -> {
                metrics.storeError("cleanup");
                LOG.log(System.Logger.Level.WARNING, "Falha ao liberar/compensar no store", ex);
                return null;
            });
        } catch (RuntimeException e) {
            metrics.storeError("cleanup");
            LOG.log(System.Logger.Level.WARNING, "Falha ao liberar/compensar no store", e);
            return CompletableFuture.completedFuture(null);
        }
    }

    // ---------------------------------------------------------------- falhas

    private Rejection storeFailure(Run run, Throwable ex) {
        metrics.storeError("evaluate");
        logFailure("Falha no store ao avaliar policy " + run.policy, ex);
        return settings.failMode() == FailMode.OPEN
                ? null
                : new Rejection(run.policy, null, null, Rejection.Reason.STORE_UNAVAILABLE, 1);
    }

    /** A métrica conta toda falha; o log sai no máximo uma vez por intervalo, com a contagem das omitidas. */
    private void logFailure(String message, Throwable ex) {
        long suppressed = failureLog.admit(System.nanoTime());
        if (suppressed >= 0) {
            String more = suppressed == 0 ? "" : " (" + suppressed + " falhas parecidas desde o último log)";
            LOG.log(System.Logger.Level.ERROR, message + more, ex);
        }
    }

    /** Plano inexistente é recusa do tenant (403); qualquer outra falha segue o fail-mode. */
    private Decision failureDecision(String policy, Throwable ex) {
        if (PlanNotFoundException.in(ex)) {
            return Decision.rejected(new Rejection(policy, null, null, Rejection.Reason.UNRESOLVED_TENANT, 0));
        }
        return onFailure(policy, ex);
    }

    private Decision onFailure(String policy, Throwable ex) {
        metrics.storeError("evaluate");
        logFailure("Falha ao avaliar policy " + policy, ex);
        return settings.failMode() == FailMode.OPEN
                ? Decision.allowed()
                : Decision.rejected(new Rejection(policy, null, null, Rejection.Reason.STORE_UNAVAILABLE, 1));
    }

    // ---------------------------------------------------------------- tempo e períodos

    private String currentPeriod() {
        return YearMonth.now(clock.withZone(settings.quotaZone())).toString();
    }

    private Duration untilNextPeriod() {
        ZonedDateTime now = ZonedDateTime.now(clock.withZone(settings.quotaZone()));
        ZonedDateTime next = now.toLocalDate().withDayOfMonth(1).plusMonths(1).atStartOfDay(settings.quotaZone());
        return Duration.between(now, next);
    }

    private long quotaTtlMillis() {
        return untilNextPeriod().toMillis() + QUOTA_TTL_MARGIN_MILLIS;
    }

    private long retrySeconds(LimitSpec spec, LimitResult r) {
        if (spec.type() == com.example.throttle.model.LimitType.QUOTA) {
            return Math.max(1, untilNextPeriod().toSeconds());
        }
        return Math.max(1, (long) Math.ceil(r.retryAfterMillis() / 1000.0));
    }

    private long resetSeconds(LimitSpec spec) {
        return switch (spec.type()) {
            case QUOTA -> Math.max(1, untilNextPeriod().toSeconds());
            case RATE -> Math.max(1, (long) Math.ceil(spec.unit().millis() / (double) spec.amount() / 1000.0));
            case CONCURRENCY -> 0;
        };
    }

    private static String correlationOf(ThrottleRequest request) {
        for (String header : List.of("x-correlation-id", "x-request-id")) {
            List<String> v = request.header(header);
            if (!v.isEmpty() && !v.get(0).isBlank()) {
                return v.get(0);
            }
        }
        return null;
    }

    // ---------------------------------------------------------------- estado de uma avaliação

    private record QuotaConsumption(String key, long units, UsageEvent event) {
    }

    /** Estado mutável de uma avaliação; uma instância por requisição, acessada em sequência. */
    private static final class Run {
        final String policy;
        final ThrottleSubject subject;
        final String correlationId;
        final long cost;
        final List<Permit> permits = new ArrayList<>();
        final List<Scope> permitScopes = new ArrayList<>();
        final List<QuotaConsumption> quotas = new ArrayList<>();
        final List<UsageEvent> pending = new ArrayList<>();
        boolean overage;
        LimitInfo info;
        double infoRatio = Double.MAX_VALUE;
        long quotaRemaining = -1;

        Run(String policy, ThrottleSubject subject, String correlationId, long cost) {
            this.policy = policy;
            this.subject = subject;
            this.correlationId = correlationId;
            this.cost = cost;
        }

        void observe(LimitSpec spec, LimitResult r, long resetSeconds) {
            if (r.limit() <= 0) {
                return;
            }
            double ratio = (double) r.remaining() / r.limit();
            if (info == null || ratio < infoRatio) {
                info = new LimitInfo(r.limit(), r.remaining(), resetSeconds);
                infoRatio = ratio;
            }
            if (spec.type() == com.example.throttle.model.LimitType.QUOTA) {
                quotaRemaining = quotaRemaining < 0 ? r.remaining() : Math.min(quotaRemaining, r.remaining());
            }
        }
    }
}
