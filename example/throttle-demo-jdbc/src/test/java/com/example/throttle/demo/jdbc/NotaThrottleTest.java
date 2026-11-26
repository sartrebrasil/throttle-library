package com.example.throttle.demo.jdbc;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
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
                .andExpect(jsonPath("$[0].tenant").value("globex"));
        mvc.perform(get("/notas/nfe-9").header("X-Tenant-Id", "globex"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("nfe-9"));
    }

    private void postOk(String tenant) throws Exception {
        mvc.perform(post("/notas").header("X-Tenant-Id", tenant))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist("X-Throttle-Overage"));
    }
}
