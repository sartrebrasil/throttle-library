package com.example.throttle.admin.override;

public record TenantOverride(
        String id,
        String planLimitId,
        String value,
        String mode,
        Long burst,
        Double ceilingMultiplier,
        Long ceiling,
        String reason) {
}
