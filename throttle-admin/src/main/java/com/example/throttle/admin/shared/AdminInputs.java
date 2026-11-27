package com.example.throttle.admin.shared;

import com.example.throttle.annotation.EndpointPolicyKeys;
import com.example.throttle.model.LimitSpec;
import com.example.throttle.model.LimitType;
import com.example.throttle.model.Mode;
import com.example.throttle.model.Scope;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.support.TransactionOperations;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Pattern;

public final class AdminInputs {

    private static final Pattern SAFE_ID = Pattern.compile("[A-Za-z0-9._:-]+");
    private static final Set<String> HTTP_METHODS = Set.of(
            "GET", "POST", "PUT", "DELETE", "PATCH", "HEAD", "OPTIONS");

    private AdminInputs() {
    }

    public static String idOrUuid(String raw, int maxLen) {
        if (raw == null || raw.isBlank()) {
            return UUID.randomUUID().toString();
        }
        return validId(raw, "id", maxLen);
    }

    public static String validId(String raw, String field, int maxLen) {
        String trimmed = requireText(raw, field, maxLen);
        if (!SAFE_ID.matcher(trimmed).matches()) {
            throw AdminException.badRequest(field + " contém caracteres inválidos");
        }
        return trimmed;
    }

    public static String requireText(String raw, String field, int maxLen) {
        if (raw == null || raw.isBlank()) {
            throw AdminException.badRequest(field + " é obrigatório");
        }
        String trimmed = raw.trim();
        if (trimmed.length() > maxLen) {
            throw AdminException.badRequest(field + " excede " + maxLen + " caracteres");
        }
        return trimmed;
    }

    public static String blankToNull(String raw) {
        return raw == null || raw.isBlank() ? null : raw.trim();
    }

    public static String normalizePolicy(String raw) {
        String policy = requireText(raw, "policy", 100);
        int space = policy.indexOf(' ');
        if (space > 0) {
            String verb = policy.substring(0, space).toUpperCase();
            String rest = policy.substring(space + 1).trim();
            if (HTTP_METHODS.contains(verb) && rest.startsWith("/")) {
                policy = EndpointPolicyKeys.of(verb, rest);
            }
        }
        if (policy.length() > 100) {
            throw AdminException.badRequest("policy excede 100 caracteres");
        }
        return policy;
    }

    public static LimitSpec parseSpec(String type, String scope, String value, String mode,
                                      Long burst, Double ceilingMultiplier, Long ceiling) {
        String cleanType = requireText(type, "type", 20);
        String cleanScope = requireText(scope, "scope", 20);
        String cleanValue = requireText(value, "value", 50);
        String cleanMode = blankToNull(mode);
        try {
            return LimitSpec.of(
                    LimitType.valueOf(cleanType),
                    Scope.valueOf(cleanScope),
                    cleanValue,
                    cleanMode == null ? Mode.BLOCK : Mode.valueOf(cleanMode),
                    burst,
                    ceilingMultiplier,
                    ceiling);
        } catch (IllegalArgumentException e) {
            throw AdminException.badRequest(e.getMessage());
        }
    }

    public static LimitSpec mergeSpec(LimitSpec base, String value, String mode,
                                      Long burst, Double ceilingMultiplier, Long ceiling) {
        String effectiveValue = value != null ? value : formatValue(base);
        try {
            Mode effectiveMode = mode != null ? Mode.valueOf(mode) : base.mode();
            return LimitSpec.of(
                    base.type(),
                    base.scope(),
                    effectiveValue,
                    effectiveMode,
                    burst != null ? burst : base.burst(),
                    ceilingMultiplier != null ? ceilingMultiplier : base.ceilingMultiplier(),
                    ceiling != null ? ceiling : base.ceilingAbsolute());
        } catch (IllegalArgumentException e) {
            throw AdminException.badRequest(e.getMessage());
        }
    }

    public static String formatValue(LimitSpec spec) {
        return spec.unit() == null ? Long.toString(spec.amount()) : spec.amount() + "/" + spec.unit().symbol();
    }

    public static <T> T inTx(TransactionOperations tx, Supplier<T> work) {
        try {
            return tx.execute(status -> work.get());
        } catch (DuplicateKeyException e) {
            throw AdminException.conflict("cadastro duplicado");
        } catch (DataIntegrityViolationException e) {
            throw AdminException.badRequest("dados inválidos para o cadastro");
        }
    }

    public static Long nullableLong(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }

    public static Double nullableDouble(ResultSet rs, String column) throws SQLException {
        double value = rs.getDouble(column);
        return rs.wasNull() ? null : value;
    }
}
