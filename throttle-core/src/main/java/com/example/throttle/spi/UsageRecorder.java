package com.example.throttle.spi;

import com.example.throttle.model.UsageEvent;

import java.util.concurrent.CompletionStage;

/** Destino dos eventos de uso (billing). Assíncrono; uma falha aqui nunca derruba a requisição. */
public interface UsageRecorder {

    CompletionStage<Void> record(UsageEvent event);
}
