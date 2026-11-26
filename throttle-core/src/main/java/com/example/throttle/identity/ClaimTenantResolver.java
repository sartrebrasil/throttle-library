package com.example.throttle.identity;

import com.example.throttle.model.TenantId;
import com.example.throttle.model.ThrottleRequest;
import com.example.throttle.spi.TenantResolver;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

/** Resolve o tenant a partir de uma claim do token (padrão {@code tenant_id}). */
public final class ClaimTenantResolver implements TenantResolver {

    private final String claim;

    public ClaimTenantResolver(String claim) {
        this.claim = claim;
    }

    @Override
    public CompletionStage<Optional<TenantId>> resolve(ThrottleRequest request) {
        return CompletableFuture.completedFuture(request.claim(claim).map(TenantId::new));
    }
}
