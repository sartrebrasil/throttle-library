package com.example.throttle.admin;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(classes = ThrottleAdminTest.App.class)
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:admin-${random.uuid};DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa",
        "spring.sql.init.mode=always",
        "spring.sql.init.schema-locations=classpath:db/throttle/h2/V202611270001__tenants_plans_and_limits.sql",
        "throttle.plan-cache-ttl=5m",
        "throttle.admin.allow-unsecured=true"
})
class ThrottleAdminTest {

    @Autowired
    MockMvc mvc;

    @Test
    void contratacaoNovaNaoLevaOverrideEPlanoDepreciadoNaoEntra() throws Exception {
        created("/plans", """
                {"id":"p-free","code":"free","version":1,"name":"Free"}
                """);
        created("/plans/p-free/limits", """
                {"id":"l-free","policy":"POST /notas","type":"QUOTA","scope":"TENANT","value":"2/month","ceilingMultiplier":1.5,"ceiling":10}
                """);
        created("/plans", """
                {"id":"p-basic","code":"basic","version":1,"name":"Basic","extendsPlanId":"p-free"}
                """);
        created("/tenants", """
                {"id":"acme","name":"Acme"}
                """);
        created("/tenants/acme/plans", """
                {"id":"c1","planId":"p-free"}
                """);
        mvc.perform(post("/v1/throttle/tenants/acme/overrides")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"id":"o1","planLimitId":"l-free","value":"1/month","ceilingMultiplier":2.0,"ceiling":5,"reason":"promo"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.ceilingMultiplier").value(2.0))
                .andExpect(jsonPath("$.ceiling").value(5))
                .andExpect(jsonPath("$.reason").value("promo"));

        created("/tenants/acme/plans", """
                {"id":"c2","planId":"p-basic"}
                """);

        mvc.perform(get("/v1/throttle/tenants/acme/overrides"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
        mvc.perform(get("/v1/throttle/tenants/acme/plans"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.id == 'c1')].validTo").isNotEmpty())
                .andExpect(jsonPath("$[?(@.validTo == null)].id").value("c2"));

        mvc.perform(post("/v1/throttle/plans/p-free/deprecate")).andExpect(status().isOk());
        mvc.perform(post("/v1/throttle/tenants/acme/plans").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"planId\":\"p-free\"}"))
                .andExpect(status().isBadRequest());

        // Mesmo após depreciar free@1, tenants com contrato explícito continuam funcionando normalmente!
        mvc.perform(get("/internal/throttle/tenants/acme"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.plan").value("basic@1"));
    }

    @Test
    void evolucaoDeVersaoDepreciaAnteriorEMantemIntegracaoComCatalogoReal() throws Exception {
        // Banco vazio não quebra endpoint interno de default-plan
        mvc.perform(get("/internal/throttle/plans/default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.policies").isEmpty());

        created("/plans", """
                {"id":"p-free-v1","code":"free","version":1,"name":"Free v1"}
                """);
        created("/plans/p-free-v1/limits", """
                {"id":"l-free-v1","policy":"GET /notas/{id}","type":"RATE","scope":"TENANT","value":"5/s","burst":10}
                """);
        created("/plans", """
                {"id":"p-basic-v1","code":"basic","version":1,"name":"Basic v1","extendsPlanId":"p-free-v1"}
                """);
        created("/plans/p-basic-v1/limits", """
                {"id":"l-basic-v1","policy":"POST /notas","type":"QUOTA","scope":"TENANT","value":"50/month"}
                """);

        // Endpoint de listagem de limites preserva burst e normaliza GET /notas/{id} -> GET /notas/{}
        mvc.perform(get("/v1/throttle/plans/p-free-v1/limits"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].policy").value("GET /notas/{}"))
                .andExpect(jsonPath("$[0].burst").value(10));

        created("/tenants", """
                {"id":"legacy","name":"Legacy"}
                """);
        created("/tenants/legacy/plans", """
                {"planId":"p-free-v1"}
                """);
        created("/tenants", """
                {"id":"parado","name":"Parado"}
                """);
        mvc.perform(put("/v1/throttle/tenants/parado/status")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"SUSPENDED\"}"))
                .andExpect(status().isOk());

        // Publicar free@2 deprecia free@1 atomicamente e invalida o cache (mesmo com TTL=5m)
        created("/plans", """
                {"id":"p-free-v2","code":"free","version":2,"name":"Free v2"}
                """);
        created("/plans/p-free-v2/limits", """
                {"id":"l-free-v2","policy":"GET /notas/{}","type":"RATE","scope":"TENANT","value":"20/s"}
                """);

        mvc.perform(get("/v1/throttle/plans/p-free-v1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DEPRECATED"));

        // Default agora aponta para free@2, basic resolve para basic@1 e inexistente dá 404 (não 500!)
        mvc.perform(get("/internal/throttle/plans/default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.plan").value("free@2"))
                .andExpect(jsonPath("$.policies['GET /notas/{}'][0].value").value("20/s"));

        mvc.perform(get("/internal/throttle/plans/default").param("name", "basic"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.plan").value("basic@1"));

        mvc.perform(get("/internal/throttle/plans/default").param("name", "nao-existe"))
                .andExpect(status().isNotFound());

        // Tenant antigo segue em free@1; suspenso retorna suspended=true
        mvc.perform(get("/internal/throttle/tenants/legacy"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.plan").value("free@1"))
                .andExpect(jsonPath("$.policies['GET /notas/{}'][0].value").value("5/s"));

        mvc.perform(get("/internal/throttle/tenants/parado"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.suspended").value(true));
    }

    @Test
    void recusaCodigoRepetidoCicloOverrideSombreadoEProtegeHerancaComOverrideAtivo() throws Exception {
        created("/plans", """
                {"id":"p-a","code":"base","version":1,"name":"Base"}
                """);
        mvc.perform(post("/v1/throttle/plans").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":\"p-a2\",\"code\":\"base\",\"version\":1,\"name\":\"A2\"}"))
                .andExpect(status().isConflict());

        created("/plans/p-a/limits", """
                {"id":"l-base-quota","policy":"POST /notas","type":"QUOTA","scope":"TENANT","value":"10/month"}
                """);
        created("/plans/p-a/limits", """
                {"id":"l-base-rate","policy":"POST /notas","type":"RATE","scope":"TENANT","value":"5/s"}
                """);

        created("/plans", """
                {"id":"p-b","code":"pro","version":1,"name":"Pro","extendsPlanId":"p-a"}
                """);
        created("/plans/p-b/limits", """
                {"id":"l-pro-quota","policy":"POST /notas","type":"QUOTA","scope":"TENANT","value":"100/month"}
                """);

        // Ciclo de herança -> 400
        mvc.perform(put("/v1/throttle/plans/p-a/extends").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"extendsPlanId\":\"p-b\"}"))
                .andExpect(status().isBadRequest());

        created("/tenants", """
                {"id":"beta","name":"Beta"}
                """);
        created("/tenants/beta/plans", """
                {"planId":"p-b"}
                """);

        // Override vazio com espaços em branco -> 400
        mvc.perform(post("/v1/throttle/tenants/beta/overrides").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"planLimitId\":\"l-pro-quota\",\"mode\":\"   \"}"))
                .andExpect(status().isBadRequest());

        // Override apontando para l-base-quota (sombreado por l-pro-quota em p-b) -> 400
        mvc.perform(post("/v1/throttle/tenants/beta/overrides").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"planLimitId\":\"l-base-quota\",\"value\":\"50/month\"}"))
                .andExpect(status().isBadRequest());

        // Override em l-base-rate (herdado sem sombra!) funciona -> 201
        created("/tenants/beta/overrides", """
                {"id":"o-rate","planLimitId":"l-base-rate","value":"15/s"}
                """);

        // Tentar remover a herança de p-b (extendsPlanId: null) com override ativo em l-base-rate -> 409!
        mvc.perform(put("/v1/throttle/plans/p-b/extends").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"extendsPlanId\":null}"))
                .andExpect(status().isConflict());

        // Tentar remover o limite referenciado -> 409
        mvc.perform(delete("/v1/throttle/plans/p-a/limits/l-base-rate"))
                .andExpect(status().isConflict());

        // Após apagar o override do tenant, remover a herança e o limite passa a ser permitido
        mvc.perform(delete("/v1/throttle/tenants/beta/overrides/o-rate"))
                .andExpect(status().isNoContent());
        mvc.perform(put("/v1/throttle/plans/p-b/extends").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"extendsPlanId\":null}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.extendsPlanId").doesNotExist());
        mvc.perform(delete("/v1/throttle/plans/p-a/limits/l-base-rate"))
                .andExpect(status().isNoContent());
    }

    @Test
    void rejeitaIdInvalidoEMalformedRequestMesmoComHandlerGlobalDaAplicacao() throws Exception {
        mvc.perform(post("/v1/throttle/tenants").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":\"org/acme\",\"name\":\"Acme\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/v1/throttle/plans").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"free\",\"name\":\"Sem versao\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/v1/throttle/tenants").contentType(MediaType.APPLICATION_JSON)
                        .content("{json-invalido"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/v1/throttle/tenants").param("limit", "nao-numerico"))
                .andExpect(status().isBadRequest());
    }

    private void created(String path, String json) throws Exception {
        mvc.perform(post("/v1/throttle" + path).contentType(MediaType.APPLICATION_JSON).content(json))
                .andExpect(status().isCreated());
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration(excludeName = {
            "org.springframework.boot.security.autoconfigure.web.servlet.ServletWebSecurityAutoConfiguration",
            "org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration"
    })
    static class App {

        /**
         * Simula tanto um handler global da aplicação hospedeira capturando Exception.class
         * quanto um serviço da aplicação injetando TransactionTemplate concreto do Spring Boot.
         */
        @org.springframework.context.annotation.Bean
        String hostTransactionTemplateProbe(org.springframework.transaction.support.TransactionTemplate txTemplate) {
            return txTemplate.toString();
        }

        @RestControllerAdvice
        static class HostGlobalExceptionHandler {
            @ExceptionHandler(Exception.class)
            ResponseEntity<String> catchAll(Exception ex) {
                return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body("host-fallback");
            }
        }
    }
}
