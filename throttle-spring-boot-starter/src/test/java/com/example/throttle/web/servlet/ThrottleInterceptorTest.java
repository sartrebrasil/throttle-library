package com.example.throttle.web.servlet;

import com.example.throttle.annotation.Throttled;
import com.example.throttle.engine.ThrottleEngine;
import com.example.throttle.engine.ThrottleSettings;
import com.example.throttle.identity.ClaimTenantResolver;
import com.example.throttle.identity.ClaimUserResolver;
import com.example.throttle.model.TenantId;
import com.example.throttle.plan.PlanProvider;
import com.example.throttle.plan.PlanNotFoundException;
import com.example.throttle.plan.ResolvedPlan;
import com.example.throttle.spi.ThrottleMetrics;
import com.example.throttle.store.memory.InMemoryLimitStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.time.Clock;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ThrottleInterceptorTest {

    @RestController
    static class Docs {

        /** A cota só vale no 202 (documento novo aceito): o 200 é o reenvio, o resto é recusa. */
        @PostMapping("/aceitar")
        @Throttled(policy = "aceitar", rate = "1000/s", quota = "2/month", countOn = {202})
        ResponseEntity<String> aceitar(@RequestParam int s) {
            return ResponseEntity.status(s).body("x");
        }

        /** O 200 do reenvio e o 200 do documento novo (emissão síncrona) são iguais: o handler marca o que não gastou. */
        @PostMapping("/marcar")
        @Throttled(policy = "marcar", rate = "1000/s", quota = "2/month", countOn = {200, 202})
        ResponseEntity<String> marcar(@RequestParam int s, @RequestParam boolean replay, jakarta.servlet.http.HttpServletRequest request) {
            if (replay) {
                ThrottleInterceptor.markNotCounted(request);
            }
            return ResponseEntity.status(s).body("x");
        }

        /** Sem countOn: o comportamento de sempre, só o 5xx devolve a unidade. */
        @PostMapping("/padrao")
        @Throttled(policy = "padrao", rate = "1000/s", quota = "2/month")
        ResponseEntity<String> padrao(@RequestParam int s) {
            return ResponseEntity.status(s).body("x");
        }
    }

    @RestControllerAdvice
    static class Mine {

        @ExceptionHandler(MineRefusal.class)
        ResponseEntity<String> refused(MineRefusal e) {
            return ResponseEntity.status(418).body("recusa-minha:" + e.getMessage());
        }
    }

    static final class MineRefusal extends RuntimeException {
        MineRefusal(String message) {
            super(message);
        }
    }

    private PlanProvider plans;
    private ThrottleEngine engine;

    @BeforeEach
    void setUp() {
        plans = new PlanProvider() {
            @Override
            public CompletionStage<ResolvedPlan> resolve(TenantId tenant) {
                if ("sem-plano".equals(tenant.value())) {
                    return CompletableFuture.failedFuture(new PlanNotFoundException("sem plano", null));
                }
                return CompletableFuture.completedFuture(new ResolvedPlan(tenant, "free@1", Map.of())); // sem política: valem as anotações
            }

            @Override
            public CompletionStage<ResolvedPlan> defaultPlan(String planName) {
                return CompletableFuture.completedFuture(new ResolvedPlan(null, planName, Map.of()));
            }
        };
        ThrottleSettings d = ThrottleSettings.defaults();
        ThrottleSettings settings = new ThrottleSettings(d.keyPrefix(), d.quotaZone(), d.unresolvedTenant(), d.defaultPlan(),
                d.concurrencyLease(), d.quotaCeiling(), d.rateCeiling(), d.concurrencyCeiling(), d.warnAt(),
                ThrottleSettings.FailMode.OPEN, true, true, d.clientClaim(), Map.of());
        Clock clock = Clock.systemUTC();
        engine = new ThrottleEngine(plans, new InMemoryLimitStore(clock), new ClaimTenantResolver("tenant_id"),
                new ClaimUserResolver("sub"), r -> r.remoteAddress(), event -> CompletableFuture.completedFuture(null),
                ThrottleMetrics.NOOP, settings, clock);
    }

    private MockMvc mvc(ThrottleRejectionHandler rejections) {
        ServletClaimsExtractor claims = request -> Map.of("tenant_id", request.getHeader("X-Tenant") == null ? "acme" : request.getHeader("X-Tenant"));
        return MockMvcBuilders.standaloneSetup(new Docs()).setControllerAdvice(new Mine())
                .addInterceptors(new ThrottleInterceptor(engine, claims, () -> null, rejections)).build();
    }

    @Test
    void comCountOnSoOStatusDaListaGastaACota() throws Exception {
        MockMvc mvc = mvc(ThrottleRejectionHandler.PROBLEM_JSON);
        for (int i = 0; i < 6; i++) { // reenvios (200) e recusas (409, 422) devolvem a unidade
            mvc.perform(post("/aceitar?s=200")).andExpect(status().isOk());
            mvc.perform(post("/aceitar?s=409")).andExpect(status().isConflict());
            mvc.perform(post("/aceitar?s=422")).andExpect(status().isUnprocessableContent());
        }
        mvc.perform(post("/aceitar?s=202")).andExpect(status().isAccepted()); // 1 de 2
        mvc.perform(post("/aceitar?s=202")).andExpect(status().isAccepted()); // 2 de 2
        mvc.perform(post("/aceitar?s=202")).andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.reason").value("LIMIT"));
    }

    @Test
    void oHandlerPodeMarcarQueARequisicaoNaoGastouACota() throws Exception {
        MockMvc mvc = mvc(ThrottleRejectionHandler.PROBLEM_JSON);
        for (int i = 0; i < 6; i++) { // o mesmo 200 do reenvio, marcado: não gasta
            mvc.perform(post("/marcar?s=200&replay=true")).andExpect(status().isOk());
        }
        mvc.perform(post("/marcar?s=200&replay=false")).andExpect(status().isOk()); // 1 de 2: o 200 do documento novo conta
        mvc.perform(post("/marcar?s=202&replay=false")).andExpect(status().isAccepted()); // 2 de 2
        mvc.perform(post("/marcar?s=200&replay=false")).andExpect(status().isTooManyRequests());
    }

    @Test
    void marcadoENaoContadoComCincoXXDevolveUmaVezSo() throws Exception {
        MockMvc mvc = mvc(ThrottleRejectionHandler.PROBLEM_JSON);
        mvc.perform(post("/marcar?s=503&replay=true")).andExpect(status().isServiceUnavailable()); // 5xx e marcado: a unidade volta uma vez só
        mvc.perform(post("/marcar?s=202&replay=false")).andExpect(status().isAccepted());
        mvc.perform(post("/marcar?s=202&replay=false")).andExpect(status().isAccepted());
        mvc.perform(post("/marcar?s=202&replay=false")).andExpect(status().isTooManyRequests()); // 2 de 2: a devolução não foi em dobro
    }

    @Test
    void semCountOnSoOCincoXXDevolveAUnidade() throws Exception {
        MockMvc mvc = mvc(ThrottleRejectionHandler.PROBLEM_JSON);
        mvc.perform(post("/padrao?s=503")).andExpect(status().isServiceUnavailable()); // devolve
        mvc.perform(post("/padrao?s=409")).andExpect(status().isConflict()); // gasta
        mvc.perform(post("/padrao?s=200")).andExpect(status().isOk()); // gasta
        mvc.perform(post("/padrao?s=200")).andExpect(status().isTooManyRequests());
    }

    @Test
    void oServicoResponderARecusaNoFormatoDele() throws Exception {
        ThrottleRejectionHandler mine = (request, response, rejection) -> {
            throw new MineRefusal(rejection.reason() + ":" + rejection.limitType());
        };
        MockMvc mvc = mvc(mine);
        mvc.perform(post("/aceitar?s=202")).andExpect(status().isAccepted());
        mvc.perform(post("/aceitar?s=202")).andExpect(status().isAccepted());
        mvc.perform(post("/aceitar?s=202")).andExpect(status().is(418))
                .andExpect(header().exists("Retry-After")) // o cabeçalho da recusa já estava na resposta
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content().string("recusa-minha:LIMIT:QUOTA"));
    }

    @Test
    void tenantSemPlanoERecusadoEntaoNaoPassaPeloFailOpen() throws Exception {
        MockMvc mvc = mvc(ThrottleRejectionHandler.PROBLEM_JSON);
        mvc.perform(post("/aceitar?s=202").header("X-Tenant", "sem-plano")).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.reason").value("UNRESOLVED_TENANT"));
        mvc.perform(post("/aceitar?s=202").header("X-Tenant", "com-plano")).andExpect(status().isAccepted());
    }
}
