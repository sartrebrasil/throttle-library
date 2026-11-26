package com.example.throttle.annotation;

import com.example.throttle.model.LimitType;
import com.example.throttle.model.Mode;
import com.example.throttle.model.Scope;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Limite detalhado usado dentro de {@link Throttled#limits()}. */
@Target({})
@Retention(RetentionPolicy.RUNTIME)
public @interface Limit {

    LimitType type();

    Scope scope();

    /** {@code "10/s"}, {@code "5000/month"} ou {@code "20"} (concorrência). */
    String value();

    Mode mode() default Mode.BLOCK;

    /** Capacidade do balde (só RATE). Valor menor que 1 = igual ao valor do limite. */
    long burst() default -1;
}
