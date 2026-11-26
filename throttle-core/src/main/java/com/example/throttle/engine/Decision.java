package com.example.throttle.engine;

import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

/**
 * Resultado da avaliação. Se permitido, o chamador DEVE chamar {@link #complete(boolean)} ao fim da
 * requisição (sucesso, erro ou cancelamento) para liberar vagas de concorrência. Idempotente.
 */
public final class Decision {

    private final Rejection rejection;
    private final boolean overage;
    private final LimitInfo info;
    private final long quotaRemaining;
    private final Function<Boolean, CompletionStage<Void>> completion;
    private final AtomicBoolean completed = new AtomicBoolean();

    Decision(Rejection rejection, boolean overage, LimitInfo info, long quotaRemaining,
             Function<Boolean, CompletionStage<Void>> completion) {
        this.rejection = rejection;
        this.overage = overage;
        this.info = info;
        this.quotaRemaining = quotaRemaining;
        this.completion = completion;
    }

    /** Permitida sem nenhum limite aplicado (sem política, tenant ignorado ou falha com fail-open). */
    public static Decision allowed() {
        return new Decision(null, false, null, -1, failed -> done());
    }

    public static Decision rejected(Rejection rejection) {
        return new Decision(rejection, false, null, -1, failed -> done());
    }

    public boolean isAllowed() {
        return rejection == null;
    }

    public boolean isRejected() {
        return rejection != null;
    }

    public Rejection rejection() {
        return rejection;
    }

    /** Verdadeiro se algum limite soft (ALLOW_AND_METER) foi excedido nesta requisição. */
    public boolean overage() {
        return overage;
    }

    public Optional<LimitInfo> info() {
        return Optional.ofNullable(info);
    }

    public OptionalLong quotaRemaining() {
        return quotaRemaining < 0 ? OptionalLong.empty() : OptionalLong.of(quotaRemaining);
    }

    /** Libera as vagas e, se {@code failed} e a compensação estiver ligada, devolve a cota consumida. */
    public CompletionStage<Void> complete(boolean failed) {
        if (!completed.compareAndSet(false, true)) {
            return done();
        }
        return completion.apply(failed);
    }

    private static CompletionStage<Void> done() {
        return CompletableFuture.completedFuture(null);
    }
}
