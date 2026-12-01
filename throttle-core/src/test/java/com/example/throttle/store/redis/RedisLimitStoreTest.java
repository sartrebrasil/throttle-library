package com.example.throttle.store.redis;

import com.example.throttle.model.AcquireResult;
import com.example.throttle.model.LimitResult;
import com.example.throttle.model.Mode;
import com.example.throttle.model.Outcome;
import com.example.throttle.model.RateParams;
import io.lettuce.core.RedisClient;
import io.lettuce.core.api.StatefulRedisConnection;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Os scripts Lua só valem se rodarem num Redis de verdade: este teste os exercita contra um contêiner. */
@Testcontainers(disabledWithoutDocker = true)
class RedisLimitStoreTest {

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    static RedisClient client;
    static StatefulRedisConnection<String, String> connection;

    RedisLimitStore store;
    String key;

    @BeforeAll
    static void connect() {
        client = RedisClient.create("redis://" + REDIS.getHost() + ":" + REDIS.getMappedPort(6379));
        connection = client.connect();
    }

    @AfterAll
    static void disconnect() {
        connection.close();
        client.shutdown();
    }

    @BeforeEach
    void fresh() {
        store = new RedisLimitStore(connection.async());
        key = "t:" + UUID.randomUUID(); // chave nova por teste: não precisa limpar o Redis
    }

    private LimitResult rate(RateParams p, Mode mode) {
        return store.tryConsumeRate(key, p, mode).toCompletableFuture().join();
    }

    private LimitResult quota(long limit, long ceiling, Mode mode, long units) {
        return store.consumeQuota(key, limit, ceiling, mode, units, 60_000).toCompletableFuture().join();
    }

    private AcquireResult acquire(long max, long ceiling, Mode mode, Duration lease) {
        return store.acquire(key, max, ceiling, mode, lease).toCompletableFuture().join();
    }

    // ------------------------------------------------------------------ rate

    @Test
    void rateBlockBloqueiaQuandoOBaldeEsvaziaEInformaQuandoTentarDeNovo() {
        RateParams p = new RateParams(2, 2, 1000, 4, 4);

        assertEquals(Outcome.ALLOWED, rate(p, Mode.BLOCK).outcome());
        assertEquals(Outcome.ALLOWED, rate(p, Mode.BLOCK).outcome());
        LimitResult bloqueada = rate(p, Mode.BLOCK);
        assertEquals(Outcome.BLOCKED, bloqueada.outcome());
        assertTrue(bloqueada.retryAfterMillis() > 0 && bloqueada.retryAfterMillis() <= 1000);
    }

    @Test
    void rateReabasteceComOTempoDoRedis() throws InterruptedException {
        RateParams p = new RateParams(1, 1, 200, 2, 2);
        assertEquals(Outcome.ALLOWED, rate(p, Mode.BLOCK).outcome());
        assertEquals(Outcome.BLOCKED, rate(p, Mode.BLOCK).outcome());

        Thread.sleep(300);
        assertEquals(Outcome.ALLOWED, rate(p, Mode.BLOCK).outcome());
    }

    @Test
    void rateSoftExcedeAteOTetoDeSeguranca() {
        // contratado 2, teto 4: 2 normais, 2 excedentes, depois o teto bloqueia
        RateParams p = new RateParams(2, 2, 60_000, 4, 4);

        assertEquals(Outcome.ALLOWED, rate(p, Mode.ALLOW_AND_METER).outcome());
        assertEquals(Outcome.ALLOWED, rate(p, Mode.ALLOW_AND_METER).outcome());
        assertEquals(Outcome.SOFT_EXCEEDED, rate(p, Mode.ALLOW_AND_METER).outcome());
        assertEquals(Outcome.SOFT_EXCEEDED, rate(p, Mode.ALLOW_AND_METER).outcome());
        assertEquals(Outcome.CEILING_BLOCKED, rate(p, Mode.ALLOW_AND_METER).outcome());
    }

    // ------------------------------------------------------------------ cota

    @Test
    void cotaBlockSomaUnidadesENaoDeixaRastroQuandoNaoCabe() {
        LimitResult a = quota(5, 10, Mode.BLOCK, 3);
        assertEquals(Outcome.ALLOWED, a.outcome());
        assertEquals(3, a.used());
        assertEquals(2, a.remaining());

        LimitResult recusada = quota(5, 10, Mode.BLOCK, 3); // 3 + 3 > 5
        assertEquals(Outcome.BLOCKED, recusada.outcome());
        assertEquals(3, recusada.used());

        LimitResult cabe = quota(5, 10, Mode.BLOCK, 2);
        assertEquals(Outcome.ALLOWED, cabe.outcome());
        assertEquals(5, cabe.used());
    }

    @Test
    void cotaSoftContaOExcedenteSoDestaChamadaEBateNoTeto() {
        assertEquals(Outcome.ALLOWED, quota(2, 3, Mode.ALLOW_AND_METER, 2).outcome());

        LimitResult excedeu = quota(2, 3, Mode.ALLOW_AND_METER, 1);
        assertEquals(Outcome.SOFT_EXCEEDED, excedeu.outcome());
        assertEquals(1, excedeu.excess());

        assertEquals(Outcome.CEILING_BLOCKED, quota(2, 3, Mode.ALLOW_AND_METER, 1).outcome());
    }

    @Test
    void cotaCriaAChaveComValidade() {
        quota(5, 10, Mode.BLOCK, 1);
        long ttl = connection.sync().pttl(key);
        assertTrue(ttl > 0 && ttl <= 60_000, "pttl=" + ttl);
    }

    @Test
    void compensacaoDevolveUnidadesSemFicarAbaixoDeZeroEPreservaOTtl() {
        quota(10, 10, Mode.BLOCK, 4);

        store.compensateQuota(key, 3).toCompletableFuture().join();
        assertEquals("1", connection.sync().get(key));
        assertTrue(connection.sync().pttl(key) > 0);

        store.compensateQuota(key, 99).toCompletableFuture().join();
        assertEquals("0", connection.sync().get(key));
    }

    @Test
    void cotaEmBlockNuncaPassaDoLimiteComChamadasConcorrentes() {
        AtomicInteger permitidas = new AtomicInteger();
        List<CompletableFuture<Void>> chamadas = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            chamadas.add(store.consumeQuota(key, 20, 20, Mode.BLOCK, 1, 60_000).toCompletableFuture()
                    .thenAccept(r -> {
                        if (r.outcome() == Outcome.ALLOWED) {
                            permitidas.incrementAndGet();
                        }
                    }));
        }
        CompletableFuture.allOf(chamadas.toArray(new CompletableFuture[0])).join();

        assertEquals(20, permitidas.get());
        assertEquals("20", connection.sync().get(key));
    }

    // ------------------------------------------------------------------ concorrência

    @Test
    void concorrenciaRespeitaOMaximoELiberaComRelease() {
        Duration lease = Duration.ofSeconds(30);
        AcquireResult a = acquire(2, 3, Mode.BLOCK, lease);
        AcquireResult b = acquire(2, 3, Mode.BLOCK, lease);
        assertNotNull(a.permit());
        assertNotNull(b.permit());

        AcquireResult c = acquire(2, 3, Mode.BLOCK, lease);
        assertEquals(Outcome.BLOCKED, c.result().outcome());
        assertNull(c.permit());

        store.release(a.permit()).toCompletableFuture().join();
        assertNotNull(acquire(2, 3, Mode.BLOCK, lease).permit());
    }

    @Test
    void concorrenciaSoftExcedeAteOTeto() {
        Duration lease = Duration.ofSeconds(30);
        assertEquals(Outcome.ALLOWED, acquire(1, 2, Mode.ALLOW_AND_METER, lease).result().outcome());
        assertEquals(Outcome.SOFT_EXCEEDED, acquire(1, 2, Mode.ALLOW_AND_METER, lease).result().outcome());
        AcquireResult teto = acquire(1, 2, Mode.ALLOW_AND_METER, lease);
        assertEquals(Outcome.CEILING_BLOCKED, teto.result().outcome());
        assertNull(teto.permit());
    }

    @Test
    void vagaDeInstanciaQueCaiVoltaQuandoOLeaseExpira() throws InterruptedException {
        assertNotNull(acquire(1, 1, Mode.BLOCK, Duration.ofMillis(200)).permit()); // ninguém libera
        assertNull(acquire(1, 1, Mode.BLOCK, Duration.ofMillis(200)).permit());

        Thread.sleep(300);
        assertNotNull(acquire(1, 1, Mode.BLOCK, Duration.ofSeconds(30)).permit());
    }

    @Test
    void concorrenciaNuncaPassaDoMaximoComChamadasConcorrentes() {
        List<CompletableFuture<AcquireResult>> chamadas = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            chamadas.add(store.acquire(key, 5, 5, Mode.BLOCK, Duration.ofSeconds(30)).toCompletableFuture());
        }
        long concedidas = chamadas.stream().map(CompletableFuture::join).filter(r -> r.permit() != null).count();

        assertEquals(5, concedidas);
        assertEquals(5, connection.sync().zcard(key));
    }
}
