package com.example.throttle.model;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class LimitSpecTest {

    @Test
    void interpretaRateCotaEConcorrencia() {
        LimitSpec rate = LimitSpec.of(LimitType.RATE, Scope.TENANT, "10/s", Mode.BLOCK);
        assertEquals(10L, rate.amount());
        assertEquals(Unit.SECOND, rate.unit());

        LimitSpec quota = LimitSpec.of(LimitType.QUOTA, Scope.TENANT, "5000/month", Mode.BLOCK);
        assertEquals(5000L, quota.amount());
        assertEquals(Unit.MONTH, quota.unit());

        LimitSpec conc = LimitSpec.of(LimitType.CONCURRENCY, Scope.USER, "20", null);
        assertEquals(20L, conc.amount());
        assertEquals(Mode.BLOCK, conc.mode());
    }

    @Test
    void rejeitaValoresInvalidos() {
        assertThrows(IllegalArgumentException.class, () -> LimitSpec.of(LimitType.RATE, Scope.IP, "10", Mode.BLOCK));
        assertThrows(IllegalArgumentException.class, () -> LimitSpec.of(LimitType.RATE, Scope.IP, "10/month", Mode.BLOCK));
        assertThrows(IllegalArgumentException.class, () -> LimitSpec.of(LimitType.QUOTA, Scope.TENANT, "100/day", Mode.BLOCK));
        assertThrows(IllegalArgumentException.class, () -> LimitSpec.of(LimitType.CONCURRENCY, Scope.TENANT, "0", Mode.BLOCK));
        assertThrows(IllegalArgumentException.class, () -> LimitSpec.of(LimitType.RATE, Scope.TENANT, "abc/s", Mode.BLOCK));
        assertThrows(IllegalArgumentException.class, () -> LimitSpec.of(LimitType.QUOTA, Scope.TENANT, "10/month", Mode.BLOCK, 5L, null, null));
        assertThrows(IllegalArgumentException.class, () -> LimitSpec.of(LimitType.RATE, Scope.TENANT, "10/s", Mode.ALLOW_AND_METER, null, Double.NaN, null));
        assertThrows(IllegalArgumentException.class, () -> LimitSpec.of(LimitType.RATE, Scope.TENANT, "10/s", Mode.ALLOW_AND_METER, null, Double.POSITIVE_INFINITY, null));
    }

    @Test
    void calculaTetoDeSeguranca() {
        LimitSpec base = LimitSpec.of(LimitType.QUOTA, Scope.TENANT, "100/month", Mode.ALLOW_AND_METER);
        assertEquals(200L, base.ceiling(2.0));

        LimitSpec mult = LimitSpec.of(LimitType.QUOTA, Scope.TENANT, "100/month", Mode.ALLOW_AND_METER, null, 1.2, null);
        assertEquals(120L, mult.ceiling(2.0));

        LimitSpec abs = LimitSpec.of(LimitType.QUOTA, Scope.TENANT, "100/month", Mode.ALLOW_AND_METER, null, null, 150L);
        assertEquals(150L, abs.ceiling(2.0));

        LimitSpec menorQueContratado = LimitSpec.of(LimitType.QUOTA, Scope.TENANT, "100/month", Mode.ALLOW_AND_METER, null, null, 50L);
        assertEquals(100L, menorQueContratado.ceiling(2.0));
    }
}
