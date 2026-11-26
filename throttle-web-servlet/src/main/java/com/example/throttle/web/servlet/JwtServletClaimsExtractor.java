package com.example.throttle.web.servlet;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.AbstractOAuth2TokenAuthenticationToken;

import java.util.Map;

/**
 * Lê as claims do token já validado pelo Spring Security (JWT ou token opaco com introspecção).
 * Só é carregada quando {@code spring-security-oauth2-resource-server} está no classpath.
 */
public final class JwtServletClaimsExtractor implements ServletClaimsExtractor {

    @Override
    public Map<String, Object> extract(HttpServletRequest request) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth instanceof AbstractOAuth2TokenAuthenticationToken<?> token) {
            return token.getTokenAttributes();
        }
        return Map.of();
    }
}
