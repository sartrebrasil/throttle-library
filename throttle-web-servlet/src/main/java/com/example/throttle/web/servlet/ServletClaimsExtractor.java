package com.example.throttle.web.servlet;

import jakarta.servlet.http.HttpServletRequest;

import java.util.Map;

/** Extrai as claims do token da requisição atual (usadas para resolver tenant e usuário). */
@FunctionalInterface
public interface ServletClaimsExtractor {

    ServletClaimsExtractor NONE = request -> Map.of();

    Map<String, Object> extract(HttpServletRequest request);
}
