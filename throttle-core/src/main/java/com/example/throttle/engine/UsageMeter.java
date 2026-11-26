package com.example.throttle.engine;

import com.example.throttle.model.UsageEvent;
import com.example.throttle.spi.UsageRecorder;

import java.time.Clock;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.concurrent.CompletionStage;

/**
 * Medição programática, sem bloqueio: registra consumo (ex.: documentos processados em um consumidor de fila)
 * para cobrança posterior. Não consulta nem aplica limites.
 */
public final class UsageMeter {

    private final UsageRecorder recorder;
    private final Clock clock;
    private final ZoneId zone;

    public UsageMeter(UsageRecorder recorder, Clock clock, ZoneId zone) {
        this.recorder = recorder;
        this.clock = clock;
        this.zone = zone;
    }

    public CompletionStage<Void> record(String tenantId, String resource, long units, String correlationId) {
        if (units <= 0) {
            throw new IllegalArgumentException("units deve ser positivo");
        }
        String period = YearMonth.now(clock.withZone(zone)).toString();
        return recorder.record(UsageEvent.documentProcessed(tenantId, resource, units, period, clock.instant(), correlationId));
    }
}
