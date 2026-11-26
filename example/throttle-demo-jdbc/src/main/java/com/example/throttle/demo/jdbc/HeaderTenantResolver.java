package com.example.throttle.demo.jdbc;

import com.example.throttle.model.TenantId;
import com.example.throttle.model.ThrottleRequest;
import com.example.throttle.spi.TenantResolver;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

/** Tenant de demonstração: o header {@code X-Tenant-Id}, no lugar de uma claim do token. */
@Component
public class HeaderTenantResolver implements TenantResolver {

    static final String HEADER = "X-Tenant-Id";

    @Override
    public CompletionStage<Optional<TenantId>> resolve(ThrottleRequest request) {
        List<String> values = request.header(HEADER);
        String id = values.isEmpty() || values.get(0) == null ? "" : values.get(0).trim();
        Optional<TenantId> tenant = id.isEmpty() ? Optional.empty() : Optional.of(new TenantId(id));
        return CompletableFuture.completedFuture(tenant);
    }
}
