package com.example.throttle.plan;

/**
 * O tenant não tem plano contratado: um {@link PlanProvider} a completa com ela quando a fonte diz "não existe" (o 404 do
 * {@code /internal/throttle}), diferente de "não consegui ler". O motor recusa o tenant (403) em vez de liberar pelo fail-open, e o
 * {@link CachedPlanProvider} não ressuscita o último plano guardado.
 */
public final class PlanNotFoundException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public PlanNotFoundException(String message, Throwable cause) {
        super(message, cause);
    }

    /** Se a falha, ou algo na cadeia de causas, é a de plano inexistente. */
    public static boolean in(Throwable failure) {
        for (Throwable t = failure; t != null; t = t.getCause()) {
            if (t instanceof PlanNotFoundException) {
                return true;
            }
        }
        return false;
    }
}
