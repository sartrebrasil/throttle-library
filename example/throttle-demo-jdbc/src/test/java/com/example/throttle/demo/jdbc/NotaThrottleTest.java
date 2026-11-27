package com.example.throttle.demo.jdbc;

import com.example.throttle.model.TenantId;
import com.example.throttle.plan.PlanProvider;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class NotaThrottleTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    PlanProvider plans;

    @Test
    void jdbcCatalogUsesDerivedPostKey() {
        assertTrue(plans.resolve(new TenantId("acme")).toCompletableFuture().join()
                .limits("POST /notas").containsKey(new com.example.throttle.model.LimitId(
                        com.example.throttle.model.LimitType.QUOTA, com.example.throttle.model.Scope.TENANT)));
    }

    @Test
    void resolvedPlanIsServedToAnotherService() throws Exception {
        mvc.perform(get("/internal/throttle/tenants/acme"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.plan").value("free@1"))
                .andExpect(jsonPath("$.policies['POST /notas'][?(@.type == 'QUOTA')].value").value("2/month"));
        mvc.perform(get("/internal/throttle/plans/default").param("name", "free"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.plan").value("free@1"));
    }

    @Test
    void adminEndpointsLoadWithTheDependency() throws Exception {
        mvc.perform(get("/v1/throttle/tenants"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.id == 'acme')].name").value("Acme"));
    }

    @Test
    void missingTenantIsForbidden() throws Exception {
        mvc.perform(post("/notas"))
                .andExpect(status().isForbidden())
                .andExpect(content().string(containsString("UNRESOLVED_TENANT")));
    }

    @Test
    void freePlanBlocksTheThirdEmission() throws Exception {
        postOk("acme");
        postOk("acme");
        mvc.perform(post("/notas").header("X-Tenant-Id", "acme"))
                .andExpect(status().isTooManyRequests())
                .andExpect(content().string(containsString("\"reason\":\"LIMIT\"")));
    }

    @Test
    void basicPlanAllowsMoreThanFree() throws Exception {
        postOk("beta");
        postOk("beta");
        postOk("beta");
    }

    @Test
    void enterpriseKeepsALargeQuota() throws Exception {
        mvc.perform(post("/notas").header("X-Tenant-Id", "globex"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Quota-Remaining", "999"));
    }

    @Test
    void customPlanMetersOverageUntilTheCeiling() throws Exception {
        postOk("umbrella");
        postOk("umbrella");
        mvc.perform(post("/notas").header("X-Tenant-Id", "umbrella"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Throttle-Overage", "true"));
        mvc.perform(post("/notas").header("X-Tenant-Id", "umbrella"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Throttle-Overage", "true"));
        mvc.perform(post("/notas").header("X-Tenant-Id", "umbrella"))
                .andExpect(status().isTooManyRequests())
                .andExpect(content().string(containsString("HARD_CEILING")));
    }

    @Test
    void listAndGetUseTheirOwnPolicies() throws Exception {
        mvc.perform(get("/notas").header("X-Tenant-Id", "globex"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-RateLimit-Limit", "5"))
                .andExpect(jsonPath("$[0].tenant").value("globex"));
        mvc.perform(get("/notas/nfe-9").header("X-Tenant-Id", "globex"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-RateLimit-Limit", "10"))
                .andExpect(jsonPath("$.id").value("nfe-9"));
    }

    private void postOk(String tenant) throws Exception {
        mvc.perform(post("/notas").header("X-Tenant-Id", tenant))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist("X-Throttle-Overage"));
    }
}
