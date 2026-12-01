package com.example.throttle.admin.autoconfigure;

import org.springframework.util.ClassUtils;

import java.util.function.Supplier;

/** O Spring Security é opcional no admin: só é tocado se estiver no classpath. */
final class ThrottleAdminActors {

    private ThrottleAdminActors() {
    }

    static Supplier<String> resolver() {
        if (ClassUtils.isPresent("org.springframework.security.core.context.SecurityContextHolder",
                ThrottleAdminActors.class.getClassLoader())) {
            return SecurityActor::name;
        }
        return () -> "unknown";
    }

    private static final class SecurityActor {
        static String name() {
            var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
            return auth == null || auth.getName() == null ? "unknown" : auth.getName();
        }
    }
}
