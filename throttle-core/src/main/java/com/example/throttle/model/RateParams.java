package com.example.throttle.model;

/** Parâmetros do token bucket enviados ao store (balde principal e balde do teto de segurança). */
public record RateParams(long capacity, long amount, long periodMillis, long ceilingCapacity, long ceilingAmount) {

    public static RateParams of(LimitSpec spec, double defaultCeilingMultiplier) {
        long ceilAmount = spec.ceiling(defaultCeilingMultiplier);
        double ratio = (double) ceilAmount / spec.amount();
        long cap = spec.capacity();
        long ceilCap = Math.max(cap, (long) Math.ceil(cap * ratio));
        return new RateParams(cap, spec.amount(), spec.unit().millis(), ceilCap, ceilAmount);
    }

    /** Tempo para os dois baldes encherem por completo; depois disso o estado pode expirar. */
    public long ttlMillis() {
        double p = (double) capacity / amount * periodMillis;
        double q = (double) ceilingCapacity / ceilingAmount * periodMillis;
        return (long) Math.ceil(Math.max(p, q)) + periodMillis;
    }
}
