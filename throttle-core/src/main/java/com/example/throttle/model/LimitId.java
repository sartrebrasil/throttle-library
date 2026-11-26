package com.example.throttle.model;

/** Identifica um limite dentro de uma política: no máximo um por (tipo, escopo). */
public record LimitId(LimitType type, Scope scope) {
}
