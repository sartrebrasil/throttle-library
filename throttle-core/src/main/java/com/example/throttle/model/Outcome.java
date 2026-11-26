package com.example.throttle.model;

/** Resultado da avaliação de um limite no store. */
public enum Outcome {
    ALLOWED,
    /** Passou do contratado, mas o modo é ALLOW_AND_METER. */
    SOFT_EXCEEDED,
    BLOCKED,
    /** Passou do teto de segurança: bloqueia mesmo em ALLOW_AND_METER. */
    CEILING_BLOCKED
}
