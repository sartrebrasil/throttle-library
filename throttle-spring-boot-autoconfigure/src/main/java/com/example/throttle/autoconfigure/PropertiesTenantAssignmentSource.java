package com.example.throttle.autoconfigure;

import com.example.throttle.model.TenantId;
import com.example.throttle.plan.TenantAssignment;
import com.example.throttle.plan.TenantAssignmentSource;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

/** Atribuição de plano por tenant vinda de {@code throttle.tenants.*} (YAML). */
final class PropertiesTenantAssignmentSource implements TenantAssignmentSource {

    private final Map<String, TenantAssignment> assignments;

    PropertiesTenantAssignmentSource(Map<String, TenantAssignment> assignments) {
        this.assignments = assignments;
    }

    @Override
    public CompletionStage<Optional<TenantAssignment>> find(TenantId tenant) {
        return CompletableFuture.completedFuture(Optional.ofNullable(assignments.get(tenant.value())));
    }
}
