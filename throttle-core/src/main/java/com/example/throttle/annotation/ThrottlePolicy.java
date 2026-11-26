package com.example.throttle.annotation;

import com.example.throttle.model.LimitSpec;

import java.util.List;

/** Política extraída de {@link Throttled}: nome explícito ou ainda vazio para resolução HTTP. */
public record ThrottlePolicy(String policy, List<LimitSpec> limits) {
}
