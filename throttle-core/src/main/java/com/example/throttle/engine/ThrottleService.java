package com.example.throttle.engine;

import com.example.throttle.model.LimitSpec;
import com.example.throttle.model.ThrottleRequest;
import com.example.throttle.model.ThrottleSubject;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.Supplier;

/** API programática para usar fora de HTTP (consumidores de fila) e em endpoints funcionais do WebFlux. */
public final class ThrottleService {

    private final ThrottleEngine engine;

    public ThrottleService(ThrottleEngine engine) {
        this.engine = engine;
    }

    public CompletionStage<Decision> check(String policy, ThrottleRequest request, LimitSpec... defaults) {
        return engine.evaluate(policy, List.of(defaults), request);
    }

    public CompletionStage<Decision> check(String policy, ThrottleSubject subject, LimitSpec... defaults) {
        return engine.evaluate(policy, List.of(defaults), subject, null);
    }

    /** Como {@code check}, mas a cota consome {@code cost} unidades (ex.: itens de um lote), de 1 a {@link ThrottleEngine#MAX_COST}. */
    public CompletionStage<Decision> check(String policy, ThrottleSubject subject, long cost, LimitSpec... defaults) {
        return engine.evaluate(policy, List.of(defaults), subject, null, cost);
    }

    /**
     * Avalia, executa a operação e libera as vagas ao terminar. Se rejeitada, o estágio retornado falha com
     * {@link ThrottleRejectedException} e a operação não é executada.
     */
    public <T> CompletionStage<T> guard(String policy, ThrottleSubject subject, List<LimitSpec> defaults,
                                        Supplier<CompletionStage<T>> operation) {
        return engine.evaluate(policy, defaults, subject, null).thenCompose(decision -> {
            if (decision.isRejected()) {
                return CompletableFuture.<T>failedFuture(new ThrottleRejectedException(decision.rejection()));
            }
            CompletionStage<T> result;
            try {
                result = operation.get();
            } catch (RuntimeException e) {
                decision.complete(true);
                return CompletableFuture.<T>failedFuture(e);
            }
            return result.whenComplete((value, ex) -> decision.complete(ex != null));
        });
    }
}
