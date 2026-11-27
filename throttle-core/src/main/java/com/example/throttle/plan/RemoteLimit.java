package com.example.throttle.plan;

/** Um limite já efetivo, no mesmo texto usado no cadastro ({@code 10/s}, {@code 2/month}, {@code 20}). */
public record RemoteLimit(String type, String scope, String value, String mode, Long burst,
                          Double ceilingMultiplier, Long ceiling) {
}
