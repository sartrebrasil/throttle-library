package com.example.throttle.admin.plan;

public record PlanLimit(
        String id,
        String planId,
        String policy,
        String type,
        String scope,
        String value,
        String mode,
        Long burst,
        Double ceilingMultiplier,
        Long ceiling) {
}
