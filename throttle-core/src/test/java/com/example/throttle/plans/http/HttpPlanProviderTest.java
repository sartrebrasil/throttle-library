package com.example.throttle.plans.http;

import com.example.throttle.model.TenantId;
import com.example.throttle.plan.ResolvedPlan;
import com.example.throttle.http.HttpPlanProvider;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class HttpPlanProviderTest {

    @Test
    void leOPlanoResolvidoDoAdmin() {
        RestClient.Builder builder = RestClient.builder()
                .baseUrl("http://admin")
                .messageConverters(converters -> converters.add(new JacksonJsonHttpMessageConverter()));
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("http://admin/internal/throttle/tenants/acme"))
                .andRespond(withSuccess("""
                        {"tenant":"acme","plan":"free@1","suspended":false,
                         "policies":{"POST /notas":[{"type":"QUOTA","scope":"TENANT","value":"2/month","mode":"BLOCK"}]}}
                        """, MediaType.APPLICATION_JSON));
        HttpPlanProvider provider = new HttpPlanProvider(builder.build(), Runnable::run);

        ResolvedPlan plan = provider.resolve(new TenantId("acme")).toCompletableFuture().join();

        assertEquals("free@1", plan.planName());
        assertEquals(2, plan.limits("POST /notas").values().iterator().next().amount());
        server.verify();
    }

    @Test
    void leOPlanoDefault() {
        RestClient.Builder builder = RestClient.builder()
                .baseUrl("http://admin")
                .messageConverters(converters -> converters.add(new JacksonJsonHttpMessageConverter()));
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("http://admin/internal/throttle/plans/default?name=free"))
                .andRespond(withSuccess("""
                        {"plan":"free@1","suspended":false,"policies":{}}
                        """, MediaType.APPLICATION_JSON));
        HttpPlanProvider provider = new HttpPlanProvider(builder.build(), Runnable::run);

        ResolvedPlan plan = provider.defaultPlan("free").toCompletableFuture().join();

        assertEquals("free@1", plan.planName());
        assertTrue(plan.policies().isEmpty());
        server.verify();
    }
}
