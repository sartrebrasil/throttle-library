package com.example.throttle.spi;

import com.example.throttle.model.TenantId;
import com.example.throttle.model.ThrottleRequest;

import java.util.Optional;
import java.util.concurrent.CompletionStage;

@FunctionalInterface
public interface TenantResolver {

    CompletionStage<Optional<TenantId>> resolve(ThrottleRequest request);
}
