package com.example.throttle.admin.autoconfigure;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "throttle.admin")
public class ThrottleAdminProperties {

    public static final String DEFAULT_BASE_PATH = "/v1/throttle";

    private boolean enabled = true;
    private String basePath = DEFAULT_BASE_PATH;
    private boolean allowUnsecured = false;
    private final Tenants tenants = new Tenants();

    public static String validateBasePath(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("throttle.admin.base-path não pode ser vazio");
        }
        String trimmed = raw.trim();
        if (!trimmed.equals(raw) || !trimmed.startsWith("/") || trimmed.equals("/") || trimmed.endsWith("/") || trimmed.contains("//")) {
            throw new IllegalArgumentException(
                    "throttle.admin.base-path inválido ('" + raw + "'): deve iniciar com '/', não ser '/' e não terminar com '/'");
        }
        return trimmed;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getBasePath() {
        return basePath;
    }

    public void setBasePath(String basePath) {
        this.basePath = validateBasePath(basePath);
    }

    public boolean isAllowUnsecured() {
        return allowUnsecured;
    }

    public void setAllowUnsecured(boolean allowUnsecured) {
        this.allowUnsecured = allowUnsecured;
    }

    public Tenants getTenants() {
        return tenants;
    }

    public static class Tenants {
        private boolean write = true;

        public boolean isWrite() {
            return write;
        }

        public void setWrite(boolean write) {
            this.write = write;
        }
    }
}
