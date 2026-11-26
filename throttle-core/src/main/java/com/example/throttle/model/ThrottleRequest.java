package com.example.throttle.model;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Visão neutra de uma requisição, preenchida por cada adaptador (servlet, reativo, fila...). */
public record ThrottleRequest(String method, String path, String remoteAddress,
                              Map<String, List<String>> headers, Map<String, Object> claims) {

    public ThrottleRequest {
        headers = headers == null ? Map.of() : headers;
        claims = claims == null ? Map.of() : claims;
    }

    public Optional<String> claim(String name) {
        Object v = claims.get(name);
        if (v == null) {
            return Optional.empty();
        }
        String s = String.valueOf(v);
        return s.isBlank() ? Optional.empty() : Optional.of(s);
    }

    /** Valores do header, sem diferenciar maiúsculas de minúsculas. */
    public List<String> header(String name) {
        for (Map.Entry<String, List<String>> e : headers.entrySet()) {
            if (e.getKey().equalsIgnoreCase(name)) {
                return e.getValue() == null ? List.of() : e.getValue();
            }
        }
        return List.of();
    }
}
