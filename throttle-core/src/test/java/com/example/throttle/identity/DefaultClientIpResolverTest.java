package com.example.throttle.identity;

import com.example.throttle.model.ThrottleRequest;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DefaultClientIpResolverTest {

    private static ThrottleRequest req(String remote, String xff) {
        Map<String, List<String>> headers = xff == null ? Map.of() : Map.of("X-Forwarded-For", List.of(xff));
        return new ThrottleRequest("GET", "/", remote, headers, Map.of());
    }

    @Test
    void semProxiesConfiaveisIgnoraOHeader() {
        DefaultClientIpResolver r = new DefaultClientIpResolver("X-Forwarded-For", List.of());
        assertEquals("198.51.100.7", r.resolve(req("198.51.100.7", "1.2.3.4")));
    }

    @Test
    void comProxyConfiavelPegaOPrimeiroEnderecoNaoConfiavelDaDireita() {
        DefaultClientIpResolver r = new DefaultClientIpResolver("X-Forwarded-For", List.of("10.0.0.0/8"));
        assertEquals("203.0.113.9", r.resolve(req("10.0.0.5", "6.6.6.6, 203.0.113.9, 10.0.0.7")));
    }

    @Test
    void conexaoVindaDeForaDaListaIgnoraOHeaderForjado() {
        DefaultClientIpResolver r = new DefaultClientIpResolver("X-Forwarded-For", List.of("10.0.0.0/8"));
        assertEquals("198.51.100.7", r.resolve(req("198.51.100.7", "6.6.6.6")));
    }

    @Test
    void aceitaEnderecoComPorta() {
        DefaultClientIpResolver r = new DefaultClientIpResolver("X-Forwarded-For", List.of("10.0.0.1"));
        assertEquals("203.0.113.9", r.resolve(req("10.0.0.1", "203.0.113.9:51234")));
    }
}
