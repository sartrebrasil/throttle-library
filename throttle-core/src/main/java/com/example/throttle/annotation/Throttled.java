package com.example.throttle.annotation;

import com.example.throttle.model.Scope;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Declara a política de throttling de um endpoint, com valores <b>default</b>.
 * Quando existe plano para o tenant, os valores do plano sobrescrevem estes.
 *
 * <p>{@code rate}, {@code quota} e {@code concurrency} são atalhos aplicados a todos os {@code scopes}.
 * Para escopos diferentes por tipo, use {@link #limits()}.
 */
@Target({ElementType.METHOD, ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface Throttled {

    /**
     * Nome lógico da política; é a chave de busca nos planos.
     * Em endpoints HTTP vazio significa derivar {@code MÉTODO /path/{}}.
     */
    String policy() default "";

    /** Ex.: {@code "10/s"}. Vazio = sem default de rate. */
    String rate() default "";

    /** Ex.: {@code "5000/month"}. Vazio = sem default de cota. */
    String quota() default "";

    /** Máximo de requisições simultâneas. Valor menor que 1 = sem default. */
    int concurrency() default -1;

    /** Escopos dos atalhos acima. */
    Scope[] scopes() default {Scope.TENANT};

    /** Forma detalhada, com escopo, modo e burst por limite. */
    Limit[] limits() default {};

    /**
     * Os status HTTP em que a unidade da cota fica gasta. Vazio (o padrão): vale tudo o que não é 5xx nem exceção. Com valores, a cota só vale
     * nessas respostas (ex.: {@code 202} para "documento novo aceito", {@code 200}); em qualquer outra a unidade volta. A taxa não volta nunca, e a
     * devolução exige {@code throttle.usage.compensate-on-error=true}.
     */
    int[] countOn() default {};
}
