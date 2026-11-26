package com.example.throttle.model;

/** Resultado de {@code acquire}: o permit só existe se a vaga foi concedida. */
public record AcquireResult(LimitResult result, Permit permit) {
}
