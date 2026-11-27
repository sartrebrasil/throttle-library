package com.example.throttle.autoconfigure;

import com.example.throttle.model.TenantId;
import com.example.throttle.plan.TenantAssignment;
import com.example.throttle.plan.TenantAssignmentSource;
import com.example.throttle.plan.TenantLookup;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

/** Atribuição de plano por tenant vinda de {@code throttle.tenants.*} (YAML). */
final class PropertiesTenantAssignmentSource implements TenantAssignmentSource {

    private final Map<String, TenantAssignment> assignments;

    PropertiesTenantAssignmentSource(Map<String, TenantAssignment> assignments) {
        this.assignments = assignments;
    }

    @Override
    public CompletionStage<TenantLookup> find(TenantId tenant) {
        TenantAssignment assignment = assignments.get(tenant.value());
        return CompletableFuture.completedFuture(
                assignment == null ? TenantLookup.unknown() : TenantLookup.active(assignment));
    }
}
