package com.example.throttle.engine;

import com.example.throttle.model.LimitSpec;

import java.time.Duration;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

/**
 * Configuração do motor, independente de Spring.
 *
 * @param quotaCeiling       multiplicador padrão do teto de segurança da cota
 * @param rateCeiling        multiplicador padrão do teto de segurança do rate
 * @param concurrencyCeiling multiplicador padrão do teto de segurança da concorrência
 * @param warnAt             fração do teto em que se emite o aviso preventivo (ex.: 0.8)
 * @param globalDefaults     política -> limites default globais (menor precedência)
 */
public record ThrottleSettings(String keyPrefix, ZoneId quotaZone, UnresolvedTenant unresolvedTenant,
                               String defaultPlan, Duration concurrencyLease,
                               double quotaCeiling, double rateCeiling, double concurrencyCeiling, double warnAt,
                               FailMode failMode, boolean usageEnabled, boolean compensateOnError,
                               String clientClaim, Map<String, List<LimitSpec>> globalDefaults) {

    /** O que fazer quando o tenant não pôde ser resolvido. */
    public enum UnresolvedTenant { DENY, DEFAULT_PLAN, SKIP }

    /** O que fazer quando o store está indisponível. */
    public enum FailMode { OPEN, CLOSED }

    public ThrottleSettings {
        globalDefaults = globalDefaults == null ? Map.of() : globalDefaults;
    }

    public static ThrottleSettings defaults() {
        return new ThrottleSettings("throttle", ZoneId.of("America/Sao_Paulo"), UnresolvedTenant.DENY, "free",
                Duration.ofSeconds(60), 2.0, 2.0, 1.5, 0.8, FailMode.OPEN, true, false, "azp", Map.of());
    }
}
