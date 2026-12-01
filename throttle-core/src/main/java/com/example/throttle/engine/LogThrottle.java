package com.example.throttle.engine;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;

/** Deixa passar um evento por intervalo e conta o resto: uma queda do store loga uma vez por intervalo, não uma por requisição. */
final class LogThrottle {
    private final long intervalNanos;
    private final AtomicLong nextAt;
    private final LongAdder suppressed = new LongAdder();

    /** O primeiro evento é admitido. */
    LogThrottle(Duration interval, long nowNanos) {
        this.intervalNanos = interval.toNanos();
        this.nextAt = new AtomicLong(nowNanos);
    }

    /** Devolve -1 se o evento deve ser suprimido; senão, quantos foram suprimidos desde o último admitido. */
    long admit(long nowNanos) {
        long next = nextAt.get();
        if (nowNanos - next >= 0 && nextAt.compareAndSet(next, nowNanos + intervalNanos)) {
            return suppressed.sumThenReset();
        }
        suppressed.increment();
        return -1;
    }
}
