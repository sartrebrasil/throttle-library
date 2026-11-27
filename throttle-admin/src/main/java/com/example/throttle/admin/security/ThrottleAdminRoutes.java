package com.example.throttle.admin.security;

import com.example.throttle.admin.autoconfigure.ThrottleAdminProperties;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AuthorizeHttpRequestsConfigurer;

/**
 * Regras de autorização das rotas do {@code throttle-admin}, para o host plugar em seu próprio
 * {@code SecurityFilterChain}: o host permanece dono da autenticação (JWT/OAuth2, formato de 401/403,
 * {@code denyAll}), e este módulo apenas declara qual authority cada rota exige.
 *
 * <pre>{@code
 * http.authorizeHttpRequests(routes -> {
 *     ThrottleAdminRoutes.apply(routes); // ou apply(routes, "/v1/throttle") antes do anyRequest().denyAll()
 *     routes.anyRequest().denyAll();
 * });
 * }</pre>
 */
public final class ThrottleAdminRoutes {

    public static final String DEFAULT_BASE_PATH = ThrottleAdminProperties.DEFAULT_BASE_PATH;

    private ThrottleAdminRoutes() {
    }

    /** Aplica as regras usando o prefixo padrão ({@value ThrottleAdminProperties#DEFAULT_BASE_PATH}). */
    public static AuthorizeHttpRequestsConfigurer<HttpSecurity>.AuthorizationManagerRequestMatcherRegistry apply(
            AuthorizeHttpRequestsConfigurer<HttpSecurity>.AuthorizationManagerRequestMatcherRegistry routes) {
        return apply(routes, DEFAULT_BASE_PATH);
    }

    /**
     * @param basePath o mesmo valor configurado em {@code throttle.admin.base-path}
     */
    public static AuthorizeHttpRequestsConfigurer<HttpSecurity>.AuthorizationManagerRequestMatcherRegistry apply(
            AuthorizeHttpRequestsConfigurer<HttpSecurity>.AuthorizationManagerRequestMatcherRegistry routes,
            String basePath) {
        String cleanBase = ThrottleAdminProperties.validateBasePath(basePath);
        return routes
                .requestMatchers(HttpMethod.GET, "/internal/throttle/tenants/*", "/internal/throttle/plans/default")
                .hasAuthority(ThrottleAdminRoles.POLICY_READ)
                .requestMatchers(HttpMethod.HEAD, "/internal/throttle/tenants/*", "/internal/throttle/plans/default")
                .hasAuthority(ThrottleAdminRoles.POLICY_READ)
                .requestMatchers("/internal/throttle/**")
                .denyAll()
                .requestMatchers(HttpMethod.GET, cleanBase + "/**")
                .hasAuthority(ThrottleAdminRoles.READ)
                .requestMatchers(HttpMethod.HEAD, cleanBase + "/**")
                .hasAuthority(ThrottleAdminRoles.READ)
                .requestMatchers(cleanBase + "/**")
                .hasAuthority(ThrottleAdminRoles.WRITE);
    }
}
