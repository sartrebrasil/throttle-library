package com.example.throttle.http;

import com.example.throttle.engine.Decision;
import com.example.throttle.engine.Rejection;

import java.util.LinkedHashMap;
import java.util.Map;

/** Mapeamento neutro de {@link Decision} para status, headers e corpo HTTP, compartilhado pelos adaptadores. */
public final class ThrottleHttp {

    public static final String PROBLEM_JSON = "application/problem+json";

    private ThrottleHttp() {
    }

    public static int status(Rejection r) {
        return switch (r.reason()) {
            case LIMIT, HARD_CEILING -> 429;
            case UNRESOLVED_TENANT, TENANT_SUSPENDED -> 403;
            case STORE_UNAVAILABLE -> 503;
        };
    }

    public static Map<String, String> headers(Decision d) {
        Map<String, String> h = new LinkedHashMap<>();
        if (d.isRejected()) {
            if (d.rejection().retryAfterSeconds() > 0) {
                h.put("Retry-After", String.valueOf(d.rejection().retryAfterSeconds()));
            }
            return h;
        }
        d.info().ifPresent(i -> {
            h.put("X-RateLimit-Limit", String.valueOf(i.limit()));
            h.put("X-RateLimit-Remaining", String.valueOf(i.remaining()));
            h.put("X-RateLimit-Reset", String.valueOf(i.resetSeconds()));
        });
        d.quotaRemaining().ifPresent(q -> h.put("X-Quota-Remaining", String.valueOf(q)));
        if (d.overage()) {
            h.put("X-Throttle-Overage", "true");
        }
        return h;
    }

    /** Corpo {@code application/problem+json}, montado à mão para não depender de biblioteca JSON. */
    public static String problemJson(Rejection r) {
        int status = status(r);
        String title;
        String type;
        switch (r.reason()) {
            case UNRESOLVED_TENANT -> {
                title = "Forbidden";
                type = "urn:throttle:unresolved-tenant";
            }
            case TENANT_SUSPENDED -> {
                title = "Forbidden";
                type = "urn:throttle:tenant-suspended";
            }
            case STORE_UNAVAILABLE -> {
                title = "Service Unavailable";
                type = "urn:throttle:store-unavailable";
            }
            default -> {
                title = "Too Many Requests";
                type = "urn:throttle:limit-exceeded";
            }
        }
        StringBuilder sb = new StringBuilder("{");
        field(sb, "type", type).append(',');
        field(sb, "title", title).append(',');
        sb.append("\"status\":").append(status).append(',');
        field(sb, "policy", r.policy()).append(',');
        field(sb, "limitType", r.limitType() == null ? null : r.limitType().name()).append(',');
        field(sb, "scope", r.scope() == null ? null : r.scope().name()).append(',');
        field(sb, "reason", r.reason().name());
        return sb.append('}').toString();
    }

    private static StringBuilder field(StringBuilder sb, String name, String value) {
        sb.append('"').append(name).append("\":");
        if (value == null) {
            return sb.append("null");
        }
        sb.append('"');
        for (char c : value.toCharArray()) {
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.append('"');
    }
}
