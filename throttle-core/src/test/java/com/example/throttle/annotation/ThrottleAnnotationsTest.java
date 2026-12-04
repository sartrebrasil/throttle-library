package com.example.throttle.annotation;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ThrottleAnnotationsTest {

    @Throttled(policy = "aceitar", rate = "10/s", quota = "100/month", countOn = {202})
    void somenteOAceite() {
    }

    @Throttled(policy = "padrao", rate = "10/s", quota = "100/month")
    void padrao() {
    }

    private static ThrottlePolicy of(String method) throws Exception {
        Method m = ThrottleAnnotationsTest.class.getDeclaredMethod(method);
        return ThrottleAnnotations.parse(m.getAnnotation(Throttled.class));
    }

    @Test
    void countOnVemDaAnotacaoEOPadraoEVazio() throws Exception {
        assertEquals(Set.of(202), of("somenteOAceite").countOn());
        assertEquals(Set.of(), of("padrao").countOn());
        assertEquals(2, of("somenteOAceite").limits().size());
    }

    @Test
    void aUnidadeDaCotaVoltaEmCincoXXEForaDoCountOn() throws Exception {
        ThrottlePolicy only202 = of("somenteOAceite");
        assertFalse(only202.refunds(202), "o 202 gasta");
        assertTrue(only202.refunds(200), "o 200 (reenvio idempotente) devolve");
        assertTrue(only202.refunds(409));
        assertTrue(only202.refunds(500));
        ThrottlePolicy defaults = of("padrao");
        assertFalse(defaults.refunds(200));
        assertFalse(defaults.refunds(409), "sem countOn, só 5xx devolve");
        assertTrue(defaults.refunds(503));
    }

    @Throttled(policy = "ruim", rate = "1/s", countOn = {503})
    void countOnComCincoXX() {
    }

    @Test
    void countOnRecusaStatusCincoXXPorqueOCincoXXSempreDevolve() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> of("countOnComCincoXX"));
    }

    @Test
    void informativosERedirecionamentosNaoDevolvemSemCountOn() throws Exception {
        ThrottlePolicy defaults = of("padrao");
        assertFalse(defaults.refunds(100));
        assertFalse(defaults.refunds(302));
        assertTrue(of("somenteOAceite").refunds(302), "com countOn só o listado fica gasto");
    }

    @Test
    void nomeadaMantemOsLimitesEOCountOn() throws Exception {
        ThrottlePolicy named = of("somenteOAceite").named("POST /notas");
        assertEquals("POST /notas", named.policy());
        assertEquals(Set.of(202), named.countOn());
        assertEquals(2, named.limits().size());
    }
}
