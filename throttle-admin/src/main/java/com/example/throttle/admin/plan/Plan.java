package com.example.throttle.admin.plan;

public record Plan(
        String id,
        String code,
        int version,
        String name,
        String status,
        String extendsPlanId,
        boolean softByDefault) {
}
