package com.example.throttle.admin.security;

/**
 * Authorities verificadas pelas rotas do {@code throttle-admin}, no padrão {@code <domínio>:<ação>}.
 * São roles de plataforma/serviço: nunca atribua ao token de um cliente final de tenant.
 */
public final class ThrottleAdminRoles {

    private ThrottleAdminRoles() {
    }

    /** Listagens e consultas administrativas sob {@code /v1/throttle/**}. */
    public static final String READ = "throttle:read";

    /** Criação e alteração de tenants, planos, limites, contratações e overrides sob {@code /v1/throttle/**}. */
    public static final String WRITE = "throttle:write";

    /**
     * Leitura apenas do plano já resolvido ({@code GET /internal/throttle/**}), destinada aos microserviços
     * que avaliam limites remotamente: não abre nenhuma rota de gestão.
     */
    public static final String POLICY_READ = "throttle:policy-read";
}
