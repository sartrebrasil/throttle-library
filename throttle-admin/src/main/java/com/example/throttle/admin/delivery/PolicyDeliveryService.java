package com.example.throttle.admin.delivery;

import com.example.throttle.admin.shared.AdminException;
import com.example.throttle.model.TenantId;
import com.example.throttle.plan.PlanProvider;
import com.example.throttle.plan.RemotePlan;
import com.example.throttle.plan.RemotePlans;

import java.util.concurrent.CompletionException;

public class PolicyDeliveryService {

    private final PlanProvider plans;
    private final String defaultPlan;

    public PolicyDeliveryService(PlanProvider plans, String defaultPlan) {
        this.plans = plans;
        this.defaultPlan = defaultPlan;
    }

    public RemotePlan resolveTenant(String rawTenantId) {
        TenantId tenantId;
        try {
            tenantId = new TenantId(rawTenantId);
        } catch (IllegalArgumentException e) {
            throw AdminException.badRequest(e.getMessage());
        }
        try {
            return RemotePlans.from(plans.resolve(tenantId).toCompletableFuture().join());
        } catch (CompletionException e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            if (cause instanceof IllegalArgumentException || cause instanceof IllegalStateException) {
                throw AdminException.notFound(cause.getMessage());
            }
            throw e;
        }
    }

    public RemotePlan resolveDefault(String name) {
        String target = name == null || name.isBlank() ? defaultPlan : name.trim();
        try {
            return RemotePlans.from(plans.defaultPlan(target).toCompletableFuture().join());
        } catch (CompletionException e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            if (cause instanceof IllegalArgumentException || cause instanceof IllegalStateException) {
                throw AdminException.notFound("plano não encontrado: " + target);
            }
            throw e;
        } catch (IllegalArgumentException | IllegalStateException e) {
            throw AdminException.notFound("plano não encontrado: " + target);
        }
    }
}
