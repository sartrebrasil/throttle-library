package com.example.throttle.model;

import java.util.Objects;

/**
 * Um limite configurado: tipo + escopo + valor + modo.
 *
 * <p>Valores: {@code RATE} = {@code 10/s}; {@code QUOTA} = {@code 5000/month} (nesta versão só mensal);
 * {@code CONCURRENCY} = inteiro. {@code burst} só vale para RATE. O teto de segurança vem de
 * {@code ceilingAbsolute} (se houver) ou de {@code ceilingMultiplier} (se houver); senão, do default por tipo.
 */
public record LimitSpec(LimitType type, Scope scope, long amount, Unit unit, Long burst, Mode mode,
                        Double ceilingMultiplier, Long ceilingAbsolute) {

    public LimitSpec {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(scope, "scope");
        mode = mode == null ? Mode.BLOCK : mode;
        if (amount <= 0) {
            throw new IllegalArgumentException("O valor do limite deve ser positivo");
        }
        switch (type) {
            case CONCURRENCY -> {
                if (unit != null) {
                    throw new IllegalArgumentException("Concorrência não tem unidade de tempo");
                }
            }
            case RATE -> {
                if (unit == null || unit == Unit.MONTH) {
                    throw new IllegalArgumentException("Rate exige unidade s, m, h ou d");
                }
            }
            case QUOTA -> {
                if (unit != Unit.MONTH) {
                    throw new IllegalArgumentException("Nesta versão a cota só aceita a unidade month");
                }
            }
        }
        if (burst != null) {
            if (type != LimitType.RATE) {
                throw new IllegalArgumentException("burst só é permitido para limites RATE");
            }
            if (burst < 1) {
                throw new IllegalArgumentException("burst deve ser >= 1");
            }
        }
        if (ceilingMultiplier != null && (!Double.isFinite(ceilingMultiplier) || ceilingMultiplier < 1.0)) {
            throw new IllegalArgumentException("ceilingMultiplier deve ser finito e >= 1.0");
        }
        if (ceilingAbsolute != null && ceilingAbsolute < 1) {
            throw new IllegalArgumentException("ceiling deve ser >= 1");
        }
    }

    public static LimitSpec of(LimitType type, Scope scope, String value, Mode mode) {
        return of(type, scope, value, mode, null, null, null);
    }

    public static LimitSpec of(LimitType type, Scope scope, String value, Mode mode,
                               Long burst, Double ceilingMultiplier, Long ceilingAbsolute) {
        Objects.requireNonNull(value, "value");
        String v = value.trim();
        if (type == LimitType.CONCURRENCY) {
            return new LimitSpec(type, scope, parseAmount(v), null, burst, mode, ceilingMultiplier, ceilingAbsolute);
        }
        int slash = v.indexOf('/');
        if (slash < 0) {
            throw new IllegalArgumentException("Valor inválido '" + value + "': use <quantidade>/<unidade>, ex.: 10/s");
        }
        return new LimitSpec(type, scope, parseAmount(v.substring(0, slash)), Unit.parse(v.substring(slash + 1)),
                burst, mode, ceilingMultiplier, ceilingAbsolute);
    }

    private static long parseAmount(String text) {
        try {
            return Long.parseLong(text.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Quantidade inválida: '" + text + "'");
        }
    }

    public LimitId id() {
        return new LimitId(type, scope);
    }

    public LimitSpec withMode(Mode newMode) {
        return new LimitSpec(type, scope, amount, unit, burst, newMode, ceilingMultiplier, ceilingAbsolute);
    }

    /** Capacidade do balde (RATE): burst, se informado, senão o próprio valor. */
    public long capacity() {
        return burst != null ? burst : amount;
    }

    /** Teto de segurança na mesma unidade do limite. Nunca menor que o contratado. */
    public long ceiling(double defaultMultiplier) {
        if (ceilingAbsolute != null) {
            return Math.max(amount, ceilingAbsolute);
        }
        double m = ceilingMultiplier != null ? ceilingMultiplier : defaultMultiplier;
        return Math.max(amount, (long) Math.ceil(amount * m));
    }
}
