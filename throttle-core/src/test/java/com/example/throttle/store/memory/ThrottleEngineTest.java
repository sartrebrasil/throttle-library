package com.example.throttle.store.memory;

import com.example.throttle.engine.Decision;
import com.example.throttle.engine.Rejection;
import com.example.throttle.engine.ThrottleEngine;
import com.example.throttle.engine.ThrottleSettings;
import com.example.throttle.identity.ClaimTenantResolver;
import com.example.throttle.identity.ClaimUserResolver;
import com.example.throttle.model.AcquireResult;
import com.example.throttle.model.LimitResult;
import com.example.throttle.model.LimitSpec;
import com.example.throttle.model.LimitType;
import com.example.throttle.model.Mode;
import com.example.throttle.model.Permit;
import com.example.throttle.model.RateParams;
import com.example.throttle.model.Scope;
import com.example.throttle.model.ThrottleRequest;
import com.example.throttle.model.UsageEvent;
import com.example.throttle.model.UsageEventType;
import com.example.throttle.plan.CachingPlanProvider;
import com.example.throttle.plan.PlanCatalog;
import com.example.throttle.plan.PlanDefinition;
import com.example.throttle.plan.TenantAssignment;
import com.example.throttle.plan.TenantAssignmentSource;
import com.example.throttle.plan.TenantLookup;
import com.example.throttle.spi.LimitStore;
import com.example.throttle.spi.ThrottleMetrics;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ThrottleEngineTest {

    private static final String POLICY = "emitir-nota";

    // ------------------------------------------------------------ infraestrutura de teste

    static final class MutableClock extends Clock {
        private final AtomicLong millis;
        private final ZoneId zone;

        MutableClock(long start) {
            this(new AtomicLong(start), ZoneId.of("UTC"));
        }

        private MutableClock(AtomicLong millis, ZoneId zone) {
            this.millis = millis;
            this.zone = zone;
        }

        @Override
        public ZoneId getZone() {
            return zone;
        }

        @Override
        public Clock withZone(ZoneId z) {
            return new MutableClock(millis, z);
        }

        @Override
        public Instant instant() {
            return Instant.ofEpochMilli(millis.get());
        }

        @Override
        public long millis() {
            return millis.get();
        }

        void advance(Duration d) {
            millis.addAndGet(d.toMillis());
        }
    }

    private static LimitSpec spec(LimitType t, Scope s, String v, Mode m) {
        return LimitSpec.of(t, s, v, m);
    }

    private final MutableClock clock = new MutableClock(Instant.parse("2026-11-24T12:00:00Z").toEpochMilli());
    private final List<UsageEvent> events = new CopyOnWriteArrayList<>();
    private final Map<String, TenantAssignment> assignments = new HashMap<>();
    private final Set<String> suspended = new HashSet<>();

    private ThrottleEngine engine(LimitStore store, ThrottleSettings settings) {
        PlanCatalog catalog = new PlanCatalog(List.of(
                new PlanDefinition("free", null, false, Map.of(POLICY, List.of(
                        spec(LimitType.RATE, Scope.TENANT, "1/s", Mode.BLOCK),
                        spec(LimitType.QUOTA, Scope.TENANT, "3/month", Mode.BLOCK),
                        spec(LimitType.CONCURRENCY, Scope.TENANT, "1", Mode.BLOCK)))),
                new PlanDefinition("custom", "free", true, Map.of())));
        TenantAssignmentSource source = tenant -> {
            if (suspended.contains(tenant.value())) {
                return CompletableFuture.completedFuture(TenantLookup.suspended());
            }
            TenantAssignment assignment = assignments.get(tenant.value());
            return CompletableFuture.completedFuture(
                    assignment == null ? TenantLookup.unknown() : TenantLookup.active(assignment));
        };
        CachingPlanProvider plans = new CachingPlanProvider(catalog, source, "free", Duration.ofSeconds(60));
        return new ThrottleEngine(plans, store, new ClaimTenantResolver("tenant_id"), new ClaimUserResolver("sub"),
                r -> r.remoteAddress(), event -> {
            events.add(event);
            return CompletableFuture.completedFuture(null);
        }, ThrottleMetrics.NOOP, settings, clock);
    }

    private ThrottleSettings settings(boolean compensateOnError, ThrottleSettings.FailMode failMode) {
        ThrottleSettings d = ThrottleSettings.defaults();
        return new ThrottleSettings(d.keyPrefix(), d.quotaZone(), d.unresolvedTenant(), d.defaultPlan(),
                d.concurrencyLease(), d.quotaCeiling(), d.rateCeiling(), d.concurrencyCeiling(), d.warnAt(),
                failMode, true, compensateOnError, d.clientClaim(), Map.of());
    }

    private ThrottleEngine engine() {
        return engine(new InMemoryLimitStore(clock), settings(false, ThrottleSettings.FailMode.OPEN));
    }

    private static ThrottleRequest req(String tenant, String user, String ip) {
        Map<String, Object> claims = new HashMap<>();
        if (tenant != null) {
            claims.put("tenant_id", tenant);
        }
        if (user != null) {
            claims.put("sub", user);
        }
        return new ThrottleRequest("POST", "/notas", ip, Map.of(), claims);
    }

    private static Decision eval(ThrottleEngine e, String policy, List<LimitSpec> defaults, ThrottleRequest r) {
        return e.evaluate(policy, defaults, r).toCompletableFuture().join();
    }

    // ------------------------------------------------------------ cenários

    @Test
    void planoInexistenteERecusadoComoTenantSemPlanoEOutraFalhaSegueOFailMode() {
        com.example.throttle.plan.PlanProvider noPlan = new com.example.throttle.plan.PlanProvider() {
            @Override
            public CompletionStage<com.example.throttle.plan.ResolvedPlan> resolve(com.example.throttle.model.TenantId tenant) {
                return CompletableFuture.failedFuture(new com.example.throttle.plan.PlanNotFoundException("sem plano", null));
            }

            @Override
            public CompletionStage<com.example.throttle.plan.ResolvedPlan> defaultPlan(String planName) {
                return resolve(null);
            }
        };
        com.example.throttle.plan.PlanProvider down = new com.example.throttle.plan.PlanProvider() {
            @Override
            public CompletionStage<com.example.throttle.plan.ResolvedPlan> resolve(com.example.throttle.model.TenantId tenant) {
                return CompletableFuture.failedFuture(new IllegalStateException("admin fora"));
            }

            @Override
            public CompletionStage<com.example.throttle.plan.ResolvedPlan> defaultPlan(String planName) {
                return resolve(null);
            }
        };
        ThrottleSettings open = settings(false, ThrottleSettings.FailMode.OPEN);
        ThrottleEngine unplanned = new ThrottleEngine(noPlan, new InMemoryLimitStore(clock), new ClaimTenantResolver("tenant_id"),
                new ClaimUserResolver("sub"), r -> r.remoteAddress(), event -> CompletableFuture.completedFuture(null), ThrottleMetrics.NOOP, open, clock);
        Decision refused = unplanned.evaluate(POLICY, List.of(), req("acme", null, "1.1.1.1")).toCompletableFuture().join();
        assertTrue(refused.isRejected());
        assertEquals(Rejection.Reason.UNRESOLVED_TENANT, refused.rejection().reason());
        ThrottleEngine unreadable = new ThrottleEngine(down, new InMemoryLimitStore(clock), new ClaimTenantResolver("tenant_id"),
                new ClaimUserResolver("sub"), r -> r.remoteAddress(), event -> CompletableFuture.completedFuture(null), ThrottleMetrics.NOOP, open, clock);
        assertTrue(unreadable.evaluate(POLICY, List.of(), req("acme", null, "1.1.1.1")).toCompletableFuture().join().isAllowed(),
                "falha de leitura: fail-open");
    }

    @Test
    void valorDoPlanoSobrescreveODefaultDaAnotacao() {
        ThrottleEngine e = engine();
        List<LimitSpec> anotacao = List.of(spec(LimitType.RATE, Scope.TENANT, "100/s", Mode.BLOCK));

        Decision primeira = eval(e, POLICY, anotacao, req("t1", "u1", "1.1.1.1"));
        assertTrue(primeira.isAllowed());
        primeira.complete(false);

        // o plano free diz 1/s; a anotação (100/s) perde
        Decision segunda = eval(e, POLICY, anotacao, req("t1", "u1", "1.1.1.1"));
        assertTrue(segunda.isRejected());
        assertEquals(Rejection.Reason.LIMIT, segunda.rejection().reason());
        assertEquals(LimitType.RATE, segunda.rejection().limitType());
    }

    @Test
    void semPlanoParaAPoliticaValeAAnotacao() {
        ThrottleEngine e = engine();
        List<LimitSpec> anotacao = List.of(spec(LimitType.RATE, Scope.TENANT, "2/s", Mode.BLOCK));

        assertTrue(eval(e, "outra", anotacao, req("t1", null, "1.1.1.1")).isAllowed());
        assertTrue(eval(e, "outra", anotacao, req("t1", null, "1.1.1.1")).isAllowed());
        assertTrue(eval(e, "outra", anotacao, req("t1", null, "1.1.1.1")).isRejected());
    }

    @Test
    void rateReabasteceComOTempo() {
        ThrottleEngine e = engine();
        Decision primeira = eval(e, POLICY, List.of(), req("t1", null, "1.1.1.1"));
        assertTrue(primeira.isAllowed());
        primeira.complete(false); // libera a vaga de concorrência; o que sobra bloqueando é o rate
        Decision bloqueada = eval(e, POLICY, List.of(), req("t1", null, "1.1.1.1"));
        assertTrue(bloqueada.isRejected());
        assertTrue(bloqueada.rejection().retryAfterSeconds() >= 1);

        clock.advance(Duration.ofSeconds(1));
        assertTrue(eval(e, POLICY, List.of(), req("t1", null, "1.1.1.1")).isAllowed());
    }

    @Test
    void cotaEmBlockBloqueiaNoLimite() {
        ThrottleEngine e = engine();
        for (int i = 0; i < 3; i++) {
            Decision d = eval(e, POLICY, List.of(), req("t1", null, "1.1.1.1"));
            assertTrue(d.isAllowed());
            d.complete(false);
            clock.advance(Duration.ofSeconds(2)); // não esbarra no rate de 1/s
        }
        Decision quarta = eval(e, POLICY, List.of(), req("t1", null, "1.1.1.1"));
        assertTrue(quarta.isRejected());
        assertEquals(LimitType.QUOTA, quarta.rejection().limitType());
        assertEquals(Rejection.Reason.LIMIT, quarta.rejection().reason());
        assertTrue(quarta.rejection().retryAfterSeconds() > 0);
    }

    @Test
    void custoConsomeVariasUnidadesDaCotaEUmaSoVagaDeRate() {
        ThrottleEngine e = engine();
        var subject = new com.example.throttle.model.ThrottleSubject(
                new com.example.throttle.model.TenantId("t1"), null, "1.1.1.1", null);

        Decision lote = e.evaluate(POLICY, List.of(), subject, null, 2).toCompletableFuture().join();
        assertTrue(lote.isAllowed());
        assertEquals(1, lote.quotaRemaining().getAsLong()); // cota 3, consumiu 2
        lote.complete(false);
        clock.advance(Duration.ofSeconds(2));

        Decision estoura = e.evaluate(POLICY, List.of(), subject, null, 2).toCompletableFuture().join();
        assertTrue(estoura.isRejected()); // 2 + 2 > 3: não cabe, e nada é somado
        assertEquals(LimitType.QUOTA, estoura.rejection().limitType());
        clock.advance(Duration.ofSeconds(2));

        Decision cabe = e.evaluate(POLICY, List.of(), subject, null, 1).toCompletableFuture().join();
        assertTrue(cabe.isAllowed()); // a recusa anterior não deixou rastro na cota
    }

    @Test
    void metricasDeLatenciaDoStoreEVagasAtivasVoltamAZeroAoLiberar() {
        List<String> latencias = new CopyOnWriteArrayList<>();
        AtomicInteger ativas = new AtomicInteger();
        ThrottleMetrics metrics = new ThrottleMetrics() {
            @Override
            public void storeLatency(String operation, long nanos) {
                latencias.add(operation);
            }

            @Override
            public void concurrencyActive(String policy, Scope scope, int delta) {
                ativas.addAndGet(delta);
            }
        };
        ThrottleSettings s = settings(false, ThrottleSettings.FailMode.OPEN);
        ThrottleEngine e = new ThrottleEngine(
                engineProviderForMetrics(), new InMemoryLimitStore(clock),
                new ClaimTenantResolver("tenant_id"), new ClaimUserResolver("sub"), r -> r.remoteAddress(),
                event -> CompletableFuture.completedFuture(null), metrics, s, clock);

        Decision d = eval(e, POLICY, List.of(), req("t1", null, "1.1.1.1"));
        assertTrue(d.isAllowed());
        assertEquals(1, ativas.get());
        assertTrue(latencias.containsAll(List.of("concurrency", "rate", "quota")), latencias.toString());

        d.complete(false);
        assertEquals(0, ativas.get());
    }

    private com.example.throttle.plan.PlanProvider engineProviderForMetrics() {
        PlanCatalog catalog = new PlanCatalog(List.of(
                new PlanDefinition("free", null, false, Map.of(POLICY, List.of(
                        spec(LimitType.RATE, Scope.TENANT, "5/s", Mode.BLOCK),
                        spec(LimitType.QUOTA, Scope.TENANT, "30/month", Mode.BLOCK),
                        spec(LimitType.CONCURRENCY, Scope.TENANT, "2", Mode.BLOCK))))));
        return new CachingPlanProvider(catalog,
                tenant -> CompletableFuture.completedFuture(TenantLookup.unknown()), "free", Duration.ofSeconds(60));
    }

    @Test
    void custoForaDoIntervaloEhRecusado() {
        ThrottleEngine e = engine();
        var subject = new com.example.throttle.model.ThrottleSubject(
                new com.example.throttle.model.TenantId("t1"), null, "1.1.1.1", null);
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> e.evaluate(POLICY, List.of(), subject, null, 0));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> e.evaluate(POLICY, List.of(), subject, null, ThrottleEngine.MAX_COST + 1));
    }

    @Test
    void customExcedeACotaGeraEventoEBateNoTeto() {
        // cota contratada 2, teto 1.5x = 3
        assignments.put("t-custom", new TenantAssignment("custom", Map.of(POLICY, List.of(
                LimitSpec.of(LimitType.QUOTA, Scope.TENANT, "2/month", Mode.ALLOW_AND_METER, null, 1.5, null)))));
        ThrottleEngine e = engine();

        Decision d1 = eval(e, POLICY, List.of(), req("t-custom", "u1", "1.1.1.1"));
        d1.complete(false);
        clock.advance(Duration.ofSeconds(2));
        Decision d2 = eval(e, POLICY, List.of(), req("t-custom", "u1", "1.1.1.1"));
        d2.complete(false);
        clock.advance(Duration.ofSeconds(2));
        assertFalse(d1.overage());
        assertFalse(d2.overage());
        assertEquals(0, events.size());

        Decision d3 = eval(e, POLICY, List.of(), req("t-custom", "u1", "1.1.1.1"));
        d3.complete(false);
        clock.advance(Duration.ofSeconds(2));
        assertTrue(d3.isAllowed());
        assertTrue(d3.overage());
        assertEquals(1, events.size());
        UsageEvent ev = events.get(0);
        assertEquals(UsageEventType.QUOTA_EXCEEDED, ev.eventType());
        assertEquals("t-custom", ev.tenantId());
        assertEquals("u1", ev.userId());
        assertEquals(2L, ev.contracted());
        assertEquals(3L, ev.observed());
        assertEquals(1L, ev.excessUnits());
        assertEquals("2026-11", ev.period());

        Decision d4 = eval(e, POLICY, List.of(), req("t-custom", "u1", "1.1.1.1"));
        assertTrue(d4.isRejected());
        assertEquals(Rejection.Reason.HARD_CEILING, d4.rejection().reason());
        assertEquals(1, events.size()); // rejeitada não gera evento
    }

    @Test
    void falhaCompensaACotaEEmiteEventoDeCompensacao() {
        assignments.put("t-custom", new TenantAssignment("custom", Map.of(POLICY, List.of(
                LimitSpec.of(LimitType.QUOTA, Scope.TENANT, "2/month", Mode.ALLOW_AND_METER, null, 1.5, null)))));
        ThrottleEngine e = engine(new InMemoryLimitStore(clock), settings(true, ThrottleSettings.FailMode.OPEN));

        for (int i = 0; i < 2; i++) {
            eval(e, POLICY, List.of(), req("t-custom", null, "1.1.1.1")).complete(false);
            clock.advance(Duration.ofSeconds(2));
        }
        Decision excedente = eval(e, POLICY, List.of(), req("t-custom", null, "1.1.1.1"));
        clock.advance(Duration.ofSeconds(2));
        assertTrue(excedente.overage());
        excedente.complete(true); // a requisição falhou: devolve a cota

        Decision outra = eval(e, POLICY, List.of(), req("t-custom", null, "1.1.1.1"));
        assertTrue(outra.overage()); // voltou a contar a partir de 2, então esta é de novo a 3ª

        List<UsageEventType> tipos = new ArrayList<>();
        events.forEach(ev -> tipos.add(ev.eventType()));
        assertEquals(List.of(UsageEventType.QUOTA_EXCEEDED, UsageEventType.COMPENSATION, UsageEventType.QUOTA_EXCEEDED), tipos);
        assertEquals(events.get(0).eventId(), events.get(1).compensates());
    }

    @Test
    void concorrenciaLiberaAVagaAoCompletar() {
        ThrottleEngine e = engine();
        List<LimitSpec> semRate = List.of(); // plano free: concorrência 1, rate 1/s
        Decision primeira = eval(e, POLICY, semRate, req("t1", null, "1.1.1.1"));
        assertTrue(primeira.isAllowed());

        clock.advance(Duration.ofSeconds(2));
        Decision segunda = eval(e, POLICY, semRate, req("t1", null, "1.1.1.1"));
        assertTrue(segunda.isRejected());
        assertEquals(LimitType.CONCURRENCY, segunda.rejection().limitType());

        primeira.complete(false);
        Decision terceira = eval(e, POLICY, semRate, req("t1", null, "1.1.1.1"));
        assertTrue(terceira.isAllowed());
    }

    @Test
    void rejeicaoDesfazAsVagasJaAdquiridas() {
        assignments.put("t2", new TenantAssignment("free", Map.of(POLICY, List.of(
                spec(LimitType.CONCURRENCY, Scope.TENANT, "2", Mode.BLOCK)))));
        ThrottleEngine e = engine();

        Decision d1 = eval(e, POLICY, List.of(), req("t2", null, "1.1.1.1")); // vaga 1 (fica presa)
        assertTrue(d1.isAllowed());
        Decision d2 = eval(e, POLICY, List.of(), req("t2", null, "1.1.1.1")); // pega vaga 2, mas o rate bloqueia
        assertTrue(d2.isRejected());
        assertEquals(LimitType.RATE, d2.rejection().limitType());

        clock.advance(Duration.ofSeconds(2));
        // se a vaga da requisição rejeitada tivesse vazado, haveria 2 ativas e esta seria barrada
        Decision d3 = eval(e, POLICY, List.of(), req("t2", null, "1.1.1.1"));
        assertTrue(d3.isAllowed());
    }

    @Test
    void tenantSuspensoNaoConsomeContador() {
        suspended.add("parado");
        AtomicInteger hits = new AtomicInteger();
        LimitStore store = new LimitStore() {
            private final InMemoryLimitStore delegate = new InMemoryLimitStore(clock);

            @Override
            public CompletionStage<LimitResult> tryConsumeRate(String key, RateParams p, Mode mode) {
                hits.incrementAndGet();
                return delegate.tryConsumeRate(key, p, mode);
            }

            @Override
            public CompletionStage<LimitResult> consumeQuota(String key, long limit, long ceiling, Mode mode, long units, long ttl) {
                hits.incrementAndGet();
                return delegate.consumeQuota(key, limit, ceiling, mode, units, ttl);
            }

            @Override
            public CompletionStage<AcquireResult> acquire(String key, long max, long ceiling, Mode mode, Duration lease) {
                hits.incrementAndGet();
                return delegate.acquire(key, max, ceiling, mode, lease);
            }

            @Override
            public CompletionStage<Void> release(Permit permit) {
                return delegate.release(permit);
            }

            @Override
            public CompletionStage<Void> compensateQuota(String key, long units) {
                return delegate.compensateQuota(key, units);
            }
        };
        Decision d = eval(engine(store, settings(false, ThrottleSettings.FailMode.OPEN)),
                POLICY, List.of(), req("parado", null, "1.1.1.1"));
        assertTrue(d.isRejected());
        assertEquals(Rejection.Reason.TENANT_SUSPENDED, d.rejection().reason());
        assertEquals(0, hits.get());
    }

    @Test
    void tenantNaoResolvidoENegadoPorPadrao() {
        Decision d = eval(engine(), POLICY, List.of(), req(null, "u1", "1.1.1.1"));
        assertTrue(d.isRejected());
        assertEquals(Rejection.Reason.UNRESOLVED_TENANT, d.rejection().reason());
    }

    @Test
    void escopoSemIdentidadeNaoSeAplica() {
        ThrottleEngine e = engine();
        List<LimitSpec> porUsuario = List.of(spec(LimitType.RATE, Scope.USER, "1/s", Mode.BLOCK));
        // sem "sub" no token, o limite por USER não se aplica; o do plano (TENANT 1/s) é espaçado pelo relógio
        for (int i = 0; i < 3; i++) {
            Decision d = eval(e, "so-usuario", porUsuario, req("t3", null, "1.1.1.1"));
            assertTrue(d.isAllowed());
        }
    }

    @Test
    void falhaDoStoreRespeitaOFailMode() {
        LimitStore quebrado = new LimitStore() {
            private <T> CompletionStage<T> boom() {
                return CompletableFuture.failedFuture(new IllegalStateException("redis fora do ar"));
            }

            @Override
            public CompletionStage<LimitResult> tryConsumeRate(String key, RateParams p, Mode mode) {
                return boom();
            }

            @Override
            public CompletionStage<LimitResult> consumeQuota(String key, long limit, long ceiling, Mode mode, long units, long ttl) {
                return boom();
            }

            @Override
            public CompletionStage<AcquireResult> acquire(String key, long max, long ceiling, Mode mode, Duration lease) {
                return boom();
            }

            @Override
            public CompletionStage<Void> release(Permit permit) {
                return boom();
            }

            @Override
            public CompletionStage<Void> compensateQuota(String key, long units) {
                return boom();
            }
        };

        Decision aberto = eval(engine(quebrado, settings(false, ThrottleSettings.FailMode.OPEN)),
                POLICY, List.of(), req("t1", null, "1.1.1.1"));
        assertTrue(aberto.isAllowed());

        Decision fechado = eval(engine(quebrado, settings(false, ThrottleSettings.FailMode.CLOSED)),
                POLICY, List.of(), req("t1", null, "1.1.1.1"));
        assertTrue(fechado.isRejected());
        assertEquals(Rejection.Reason.STORE_UNAVAILABLE, fechado.rejection().reason());
        assertNull(fechado.rejection().scope());
    }
}
