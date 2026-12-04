package com.example.throttle.annotation;

import com.example.throttle.model.LimitSpec;

import java.util.List;
import java.util.Set;

/**
 * Política extraída de {@link Throttled}: nome explícito ou ainda vazio para resolução HTTP.
 *
 * @param countOn os status HTTP em que a cota fica gasta; vazio = todos menos 5xx e exceção ({@link Throttled#countOn()})
 */
public record ThrottlePolicy(String policy, List<LimitSpec> limits, Set<Integer> countOn) {

    public ThrottlePolicy {
        limits = List.copyOf(limits);
        countOn = Set.copyOf(countOn);
    }

    public ThrottlePolicy(String policy, List<LimitSpec> limits) {
        this(policy, limits, Set.of());
    }

    /** A mesma política com outro nome (a derivada de {@code MÉTODO /path}). */
    public ThrottlePolicy named(String name) {
        return new ThrottlePolicy(name, limits, countOn);
    }

    /** Se a unidade da cota volta para uma resposta com este status. */
    public boolean refunds(int status) {
        return status >= 500 || (!countOn.isEmpty() && !countOn.contains(status));
    }
}
