package com.example.throttle.annotation;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class EndpointPolicyKeysTest {

    @Test
    void derivaVerboEPathComVariavelCanonica() {
        assertEquals("GET /notas/{}", EndpointPolicyKeys.of("get", "/notas/{id}/"));
    }

    @Test
    void usaRaizParaPathVazio() {
        assertEquals("POST /", EndpointPolicyKeys.of("POST", ""));
    }

    @Test
    void normalizaVariavelComRegexAninhada() {
        assertEquals("GET /notas/{}", EndpointPolicyKeys.of("GET", "/notas/{id:[0-9]{4}}"));
    }
}
