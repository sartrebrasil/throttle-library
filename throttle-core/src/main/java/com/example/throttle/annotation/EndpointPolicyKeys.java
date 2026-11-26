package com.example.throttle.annotation;

import java.util.Locale;

/** Constrói chaves estáveis para políticas derivadas de endpoints HTTP. */
public final class EndpointPolicyKeys {

    private EndpointPolicyKeys() {
    }

    public static String of(String method, String pattern) {
        return method.toUpperCase(Locale.ROOT) + " " + normalizePath(pattern);
    }

    static String normalizePath(String pattern) {
        String path = pattern == null || pattern.isBlank() ? "/" : pattern;
        path = collapseTemplates(path);
        if (path.length() > 1 && path.endsWith("/")) {
            path = path.substring(0, path.length() - 1);
        }
        return path.startsWith("/") ? path : "/" + path;
    }

    private static String collapseTemplates(String path) {
        StringBuilder normalized = new StringBuilder(path.length());
        int depth = 0;
        for (char c : path.toCharArray()) {
            if (depth == 0) {
                if (c == '{') {
                    normalized.append("{}");
                    depth = 1;
                } else {
                    normalized.append(c);
                }
            } else if (c == '{') {
                depth++;
            } else if (c == '}') {
                depth--;
            }
        }
        return normalized.toString();
    }
}
