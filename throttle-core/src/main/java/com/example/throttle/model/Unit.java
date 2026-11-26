package com.example.throttle.model;

import java.util.Locale;

/** Unidade de tempo de um limite ({@code 10/s}, {@code 5000/month}). */
public enum Unit {
    SECOND("s", 1_000L),
    MINUTE("m", 60_000L),
    HOUR("h", 3_600_000L),
    DAY("d", 86_400_000L),
    MONTH("month", -1L);

    private final String symbol;
    private final long millis;

    Unit(String symbol, long millis) {
        this.symbol = symbol;
        this.millis = millis;
    }

    public String symbol() {
        return symbol;
    }

    /** Duração fixa em ms. Não existe para MONTH (período de calendário). */
    public long millis() {
        if (this == MONTH) {
            throw new IllegalStateException("MONTH não tem duração fixa");
        }
        return millis;
    }

    public static Unit parse(String text) {
        String t = text.trim().toLowerCase(Locale.ROOT);
        for (Unit u : values()) {
            if (u.symbol.equals(t) || u.name().toLowerCase(Locale.ROOT).equals(t)) {
                return u;
            }
        }
        throw new IllegalArgumentException("Unidade inválida: '" + text + "' (use s, m, h, d ou month)");
    }
}
