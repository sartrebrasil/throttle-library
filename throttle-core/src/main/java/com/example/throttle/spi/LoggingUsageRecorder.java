package com.example.throttle.spi;

import com.example.throttle.model.UsageEvent;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

/** Implementação padrão: apenas registra em log. Troque por uma que grave em outbox, fila ou banco. */
public final class LoggingUsageRecorder implements UsageRecorder {

    private static final System.Logger LOG = System.getLogger(LoggingUsageRecorder.class.getName());

    @Override
    public CompletionStage<Void> record(UsageEvent e) {
        LOG.log(System.Logger.Level.INFO, "usage-event type={0} tenant={1} policy={2} period={3} contracted={4} observed={5} excess={6} id={7} compensates={8}",
                e.eventType(), e.tenantId(), e.policy(), e.period(), e.contracted(), e.observed(), e.excessUnits(),
                e.eventId(), e.compensates());
        return CompletableFuture.completedFuture(null);
    }
}
