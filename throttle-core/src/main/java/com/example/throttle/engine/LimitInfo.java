package com.example.throttle.engine;

/** Dados do limite mais restritivo avaliado, para headers {@code X-RateLimit-*}. */
public record LimitInfo(long limit, long remaining, long resetSeconds) {
}
