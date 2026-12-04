package com.example.throttle.web.servlet;

import com.example.throttle.engine.Rejection;
import com.example.throttle.http.ThrottleHttp;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.nio.charset.StandardCharsets;

/**
 * Como a aplicação responde a uma recusa do throttle. O padrão ({@link #PROBLEM_JSON}) escreve o {@code application/problem+json} da biblioteca.
 * Um serviço com formato de erro próprio declara um bean desta interface e lança a exceção dele daqui: ela sobe do {@code preHandle} e o
 * {@code @ControllerAdvice} a responde. Os cabeçalhos da recusa ({@code Retry-After}) já estão na resposta quando isto é chamado.
 */
@FunctionalInterface
public interface ThrottleRejectionHandler {

    void reject(HttpServletRequest request, HttpServletResponse response, Rejection rejection) throws Exception;

    ThrottleRejectionHandler PROBLEM_JSON = (request, response, rejection) -> {
        response.setStatus(ThrottleHttp.status(rejection));
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(ThrottleHttp.PROBLEM_JSON);
        response.getWriter().write(ThrottleHttp.problemJson(rejection));
    };
}
