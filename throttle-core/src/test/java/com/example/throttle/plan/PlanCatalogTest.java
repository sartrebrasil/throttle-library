package com.example.throttle.plan;

import com.example.throttle.model.LimitId;
import com.example.throttle.model.LimitSpec;
import com.example.throttle.model.LimitType;
import com.example.throttle.model.Mode;
import com.example.throttle.model.Scope;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlanCatalogTest {

    private static LimitSpec rate(String v, Mode m) {
        return LimitSpec.of(LimitType.RATE, Scope.TENANT, v, m);
    }

    private static LimitSpec quota(String v, Mode m) {
        return LimitSpec.of(LimitType.QUOTA, Scope.TENANT, v, m);
    }

    private static final LimitId RATE_ID = new LimitId(LimitType.RATE, Scope.TENANT);
    private static final LimitId QUOTA_ID = new LimitId(LimitType.QUOTA, Scope.TENANT);

    private static PlanDefinition plan(String name, String parent, boolean soft, LimitSpec... limits) {
        return new PlanDefinition(name, parent, soft, Map.of("emitir-nota", List.of(limits)));
    }

    @Test
    void filhoSubstituiOLimiteDoPaiEHerdaOsDemais() {
        PlanCatalog c = new PlanCatalog(List.of(
                plan("free", null, false, rate("1/s", Mode.BLOCK), quota("100/month", Mode.BLOCK)),
                plan("basic", "free", false, rate("5/s", Mode.BLOCK))));

        Map<LimitId, LimitSpec> basic = c.policiesOf("basic").get("emitir-nota");
        assertEquals(5L, basic.get(RATE_ID).amount());
        assertEquals(100L, basic.get(QUOTA_ID).amount());
        // o pai não é alterado
        assertEquals(1L, c.policiesOf("free").get("emitir-nota").get(RATE_ID).amount());
    }

    @Test
    void softByDefaultAbrandaApenasOsLimitesHerdados() {
        PlanCatalog c = new PlanCatalog(List.of(
                plan("enterprise", null, false, rate("50/s", Mode.BLOCK), quota("100000/month", Mode.BLOCK)),
                plan("custom", "enterprise", true, quota("300000/month", Mode.BLOCK))));

        Map<LimitId, LimitSpec> custom = c.policiesOf("custom").get("emitir-nota");
        assertEquals(Mode.ALLOW_AND_METER, custom.get(RATE_ID).mode());   // herdado: ficou soft
        assertEquals(Mode.BLOCK, custom.get(QUOTA_ID).mode());            // próprio: mantém o modo declarado
        assertEquals(300000L, custom.get(QUOTA_ID).amount());
        // o plano pai continua rígido
        assertEquals(Mode.BLOCK, c.policiesOf("enterprise").get("emitir-nota").get(RATE_ID).mode());
    }

    @Test
    void detectaCicloEPaiInexistente() {
        IllegalArgumentException ciclo = assertThrows(IllegalArgumentException.class, () -> new PlanCatalog(List.of(
                plan("a", "b", false, rate("1/s", Mode.BLOCK)),
                plan("b", "a", false, rate("1/s", Mode.BLOCK)))));
        assertTrue(ciclo.getMessage().contains("Ciclo"));

        assertThrows(IllegalArgumentException.class, () -> new PlanCatalog(List.of(
                plan("a", "nao-existe", false, rate("1/s", Mode.BLOCK)))));
    }
}
