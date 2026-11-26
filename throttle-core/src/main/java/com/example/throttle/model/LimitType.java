package com.example.throttle.model;

/** Tipo de limite. A ordem de declaração é a ordem de avaliação: concorrência, rate, cota. */
public enum LimitType { CONCURRENCY, RATE, QUOTA }
