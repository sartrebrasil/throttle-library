package com.example.throttle.identity;

import com.example.throttle.model.ThrottleRequest;
import com.example.throttle.spi.UserResolver;

import java.util.Optional;

/** Resolve o usuário a partir de uma claim do token (padrão {@code sub}). */
public final class ClaimUserResolver implements UserResolver {

    private final String claim;

    public ClaimUserResolver(String claim) {
        this.claim = claim;
    }

    @Override
    public Optional<String> resolve(ThrottleRequest request) {
        return request.claim(claim);
    }
}
