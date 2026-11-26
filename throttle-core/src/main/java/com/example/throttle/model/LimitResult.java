package com.example.throttle.model;

/**
 * Resultado de uma operação no store.
 *
 * @param limit             valor contratado (capacidade, cota ou máximo de concorrência)
 * @param remaining         o que ainda resta antes do contratado
 * @param used              consumo atual (cota e concorrência)
 * @param excess            unidades acima do contratado geradas por ESTA operação (só cota)
 * @param retryAfterMillis  quando faz sentido tentar de novo (rate)
 */
public record LimitResult(Outcome outcome, long limit, long remaining, long used, long excess, long retryAfterMillis) {
}
