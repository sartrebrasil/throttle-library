package com.example.throttle.engine;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;

class LogThrottleTest {

    private static final long SECOND = Duration.ofSeconds(1).toNanos();

    @Test
    void primeiroPassaOsDemaisDentroDoIntervaloSaoSuprimidosEContados() {
        LogThrottle t = new LogThrottle(Duration.ofSeconds(30), 0);

        assertEquals(0, t.admit(0));
        assertEquals(-1, t.admit(SECOND));
        assertEquals(-1, t.admit(29 * SECOND));
        assertEquals(2, t.admit(30 * SECOND)); // o próximo admitido informa quantos ficaram de fora
        assertEquals(-1, t.admit(31 * SECOND));
        assertEquals(1, t.admit(60 * SECOND));
    }
}
