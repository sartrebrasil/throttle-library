package com.example.throttle.autoconfigure;

import org.springframework.boot.autoconfigure.condition.ConditionOutcome;
import org.springframework.boot.autoconfigure.condition.SpringBootCondition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.env.Environment;
import org.springframework.core.type.AnnotatedTypeMetadata;
import org.springframework.util.StringUtils;

import java.util.Locale;

/**
 * Resolve {@code throttle.plan-source} ({@code auto}, {@code properties}, {@code jdbc}, {@code http}),
 * preservando compatibilidade com o legado {@code throttle.tenant-source}.
 */
final class PlanSourceConditions {

    private PlanSourceConditions() {
    }

    static ThrottleProperties.PlanSource effectiveMode(Environment env) {
        String raw = env.getProperty("throttle.plan-source");
        if (StringUtils.hasText(raw)) {
            return ThrottleProperties.PlanSource.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        }
        String legacy = env.getProperty("throttle.tenant-source");
        if (StringUtils.hasText(legacy)) {
            return "jdbc".equalsIgnoreCase(legacy.trim())
                    ? ThrottleProperties.PlanSource.JDBC
                    : ThrottleProperties.PlanSource.PROPERTIES;
        }
        return ThrottleProperties.PlanSource.AUTO;
    }

    static boolean hasHttpBaseUrl(Environment env) {
        return StringUtils.hasText(env.getProperty("throttle.http-plan.base-url"));
    }

    static final class OnHttpPlan extends SpringBootCondition {
        @Override
        public ConditionOutcome getMatchOutcome(ConditionContext context, AnnotatedTypeMetadata metadata) {
            Environment env = context.getEnvironment();
            ThrottleProperties.PlanSource mode = effectiveMode(env);
            if (mode == ThrottleProperties.PlanSource.HTTP) {
                return ConditionOutcome.match("throttle.plan-source=http");
            }
            if (mode == ThrottleProperties.PlanSource.AUTO && hasHttpBaseUrl(env)) {
                return ConditionOutcome.match("plan-source=auto com throttle.http-plan.base-url");
            }
            return ConditionOutcome.noMatch("plan-source não é http");
        }
    }

    static final class OnJdbcPlan extends SpringBootCondition {
        @Override
        public ConditionOutcome getMatchOutcome(ConditionContext context, AnnotatedTypeMetadata metadata) {
            Environment env = context.getEnvironment();
            ThrottleProperties.PlanSource mode = effectiveMode(env);
            if (mode == ThrottleProperties.PlanSource.JDBC) {
                return ConditionOutcome.match("throttle.plan-source=jdbc");
            }
            if (mode == ThrottleProperties.PlanSource.AUTO && !hasHttpBaseUrl(env)) {
                return ConditionOutcome.match("plan-source=auto sem base-url HTTP");
            }
            return ConditionOutcome.noMatch("plan-source não permite jdbc");
        }
    }
}
