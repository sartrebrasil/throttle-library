package com.example.throttle.model;

public record TenantId(String value) {
    public TenantId {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("tenantId não pode ser vazio");
        }
    }

    @Override
    public String toString() {
        return value;
    }
}
