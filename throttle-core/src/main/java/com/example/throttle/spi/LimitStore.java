package com.example.throttle.spi;

import com.example.throttle.model.AcquireResult;
import com.example.throttle.model.LimitResult;
import com.example.throttle.model.Mode;
import com.example.throttle.model.Permit;
import com.example.throttle.model.RateParams;

import java.time.Duration;
import java.util.concurrent.CompletionStage;

/**
 * Armazenamento dos contadores. Todas as operações devem ser atômicas e não bloquear a thread chamadora.
 * Em {@code ALLOW_AND_METER} o store aplica também o teto de segurança (CEILING_BLOCKED).
 */
public interface LimitStore {

    /** Consome 1 token. {@code key} já vem completa (prefixo, política, escopo e id). */
    CompletionStage<LimitResult> tryConsumeRate(String key, RateParams params, Mode mode);

    /**
     * Soma {@code units} à cota. Em BLOCK só soma se couber no limite; em ALLOW_AND_METER só soma se couber no teto.
     * {@code ttlMillis} é a validade da chave (fim do período + margem).
     */
    CompletionStage<LimitResult> consumeQuota(String key, long limit, long ceiling, Mode mode, long units, long ttlMillis);

    /** Adquire uma vaga de concorrência com lease; o permit só vem preenchido se a vaga foi concedida. */
    CompletionStage<AcquireResult> acquire(String key, long max, long ceiling, Mode mode, Duration lease);

    CompletionStage<Void> release(Permit permit);

    /** Devolve unidades à cota (nunca abaixo de zero). */
    CompletionStage<Void> compensateQuota(String key, long units);
}
