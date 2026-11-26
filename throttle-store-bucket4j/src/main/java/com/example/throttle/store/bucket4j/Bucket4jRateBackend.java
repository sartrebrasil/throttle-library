package com.example.throttle.store.bucket4j;

import java.time.Duration;
import java.util.concurrent.CompletionStage;

/**
 * Fronteira mínima entre a lógica do store e a biblioteca Bucket4j. Existe para que só uma classe
 * ({@link LettuceBucket4jRateBackend}) dependa da API do Bucket4j, que mudou entre versões, e para que
 * a lógica do {@link Bucket4jLimitStore} seja testável sem Redis.
 */
public interface Bucket4jRateBackend {

    /**
     * Tenta consumir 1 token do balde {@code key}. Se o balde ainda não existe, ele é criado com
     * {@code capacity} e reposição gradual de {@code refillTokens} por {@code period}.
     * A configuração de um balde já existente NÃO muda: por isso a chave carrega a configuração.
     */
    CompletionStage<Probe> tryConsume(String key, long capacity, long refillTokens, Duration period);

    /** @param nanosToWaitForRefill tempo até haver 1 token disponível (0 se consumiu) */
    record Probe(boolean consumed, long remainingTokens, long nanosToWaitForRefill) {
    }
}
