package com.example.throttle.model;

/** O que fazer quando o limite contratado é excedido. */
public enum Mode {
    /** Rejeita a requisição (HTTP 429). */
    BLOCK,
    /** Deixa passar e contabiliza o excedente, até o teto de segurança. */
    ALLOW_AND_METER
}
