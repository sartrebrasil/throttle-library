package com.example.throttle.plan;

import com.example.throttle.model.LimitSpec;
import com.example.throttle.model.LimitType;
import com.example.throttle.model.Mode;
import com.example.throttle.model.Scope;
import com.example.throttle.model.TenantId;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RemotePlansTest {

    @Test
    void idaEVoltaMantemOPlanoEfetivo() {
        LimitSpec quota = LimitSpec.of(LimitType.QUOTA, Scope.TENANT, "2/month", Mode.ALLOW_AND_METER, null, null, 4L);
        ResolvedPlan original = new ResolvedPlan(new TenantId("acme"), "free@1",
                Map.of("POST /notas", Map.of(quota.id(), quota)));

        ResolvedPlan restored = RemotePlans.to(RemotePlans.from(original));

        LimitSpec limit = restored.limits("POST /notas").get(quota.id());
        assertEquals("free@1", restored.planName());
        assertEquals("acme", restored.tenant().value());
        assertEquals(2, limit.amount());
        assertEquals(Mode.ALLOW_AND_METER, limit.mode());
        assertEquals(4L, limit.ceilingAbsolute());
    }

    @Test
    void suspensoEPlanoDefaultNaoTemTenant() {
        RemotePlan suspended = RemotePlans.from(ResolvedPlan.suspended(new TenantId("parado")));
        assertTrue(suspended.suspended());
        assertTrue(RemotePlans.to(suspended).suspended());

        RemotePlan fallback = RemotePlans.from(new ResolvedPlan(null, "free@1", Map.of()));
        assertNull(fallback.tenant());
        assertNull(RemotePlans.to(fallback).tenant());
    }
}
