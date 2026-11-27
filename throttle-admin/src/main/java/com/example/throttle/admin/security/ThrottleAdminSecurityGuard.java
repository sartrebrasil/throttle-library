package com.example.throttle.admin.security;

import com.example.throttle.admin.autoconfigure.ThrottleAdminProperties;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.config.ConfigurableBeanFactory;
import org.springframework.util.ClassUtils;

/**
 * Verificação na subida: a API administrativa altera planos, limites e contratações e não autentica
 * ninguém por conta própria. Se a aplicação esquecer de configurar um {@code SecurityFilterChain},
 * a subida falha imediatamente — a menos que {@code throttle.admin.allow-unsecured=true} seja declarado
 * explicitamente (por exemplo, quando um gateway/proxy já autentica na frente).
 */
public final class ThrottleAdminSecurityGuard implements SmartInitializingSingleton {

    private static final System.Logger LOG = System.getLogger(ThrottleAdminSecurityGuard.class.getName());
    private static final String CHAIN = "org.springframework.security.web.SecurityFilterChain";

    private final ListableBeanFactory beans;
    private final boolean allowUnsecured;
    private final String basePath;

    public ThrottleAdminSecurityGuard(ListableBeanFactory beans, boolean allowUnsecured, String basePath) {
        this.beans = beans;
        this.allowUnsecured = allowUnsecured;
        this.basePath = basePath;
    }

    @Override
    public void afterSingletonsInstantiated() {
        verify();
    }

    public void verify() {
        ThrottleAdminProperties.validateBasePath(basePath);
        if (allowUnsecured) {
            LOG.log(System.Logger.Level.WARNING,
                    "throttle.admin.allow-unsecured=true: a API do throttle-admin confia em proteção externa à aplicação");
            return;
        }
        boolean secured;
        try {
            ClassLoader cl = beans instanceof ConfigurableBeanFactory cbf
                    ? cbf.getBeanClassLoader()
                    : ThrottleAdminSecurityGuard.class.getClassLoader();
            Class<?> chainType = ClassUtils.forName(CHAIN, cl);
            secured = beans.getBeanNamesForType(chainType, true, false).length > 0;
        } catch (ClassNotFoundException | LinkageError e) {
            secured = false;
        }
        if (!secured) {
            throw new IllegalStateException(
                    "throttle-admin expõe endpoints que alteram tenants, planos e contratações, mas a aplicação não possui "
                            + "nenhum SecurityFilterChain. Adicione o Spring Security e chame ThrottleAdminRoutes.apply(...) "
                            + "na sua chain, ou defina throttle.admin.allow-unsecured=true se outro componente à frente "
                            + "já autentica os chamadores.");
        }
    }
}
