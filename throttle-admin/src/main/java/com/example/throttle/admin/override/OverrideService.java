package com.example.throttle.admin.override;

import com.example.throttle.admin.contract.ContractService;
import com.example.throttle.admin.plan.PlanService;
import com.example.throttle.admin.audit.AuditLog;
import com.example.throttle.admin.shared.AdminException;
import com.example.throttle.admin.shared.AdminInputs;
import com.example.throttle.admin.shared.CacheInvalidator;
import com.example.throttle.admin.tenant.Tenant;
import com.example.throttle.admin.tenant.TenantService;
import com.example.throttle.model.LimitSpec;
import org.springframework.transaction.support.TransactionOperations;

import java.util.List;

public class OverrideService {

    private final OverrideRepository repo;
    private final TenantService tenantService;
    private final ContractService contractService;
    private final PlanService planService;
    private final TransactionOperations tx;
    private final CacheInvalidator cacheInvalidator;
    private final AuditLog audit;

    public OverrideService(OverrideRepository repo, TenantService tenantService,
                           ContractService contractService, PlanService planService,
                           TransactionOperations tx, CacheInvalidator cacheInvalidator) {
        this(repo, tenantService, contractService, planService, tx, cacheInvalidator, AuditLog.NOOP);
    }

    public OverrideService(OverrideRepository repo, TenantService tenantService,
                           ContractService contractService, PlanService planService,
                           TransactionOperations tx, CacheInvalidator cacheInvalidator, AuditLog audit) {
        this.audit = audit;
        this.repo = repo;
        this.tenantService = tenantService;
        this.contractService = contractService;
        this.planService = planService;
        this.tx = tx;
        this.cacheInvalidator = cacheInvalidator;
    }

    public List<TenantOverride> list(String tenantId) {
        ContractService.OpenContract open = contractService.requireOpenContract(tenantId);
        return repo.findByContract(open.contractId());
    }

    public TenantOverride add(String tenantId, String id, String planLimitId, String value, String mode,
                              Long burst, Double ceilingMultiplier, Long ceiling, String reason) {
        String cleanValue = AdminInputs.blankToNull(value);
        String cleanMode = AdminInputs.blankToNull(mode);
        String cleanReason = AdminInputs.blankToNull(reason);
        if (cleanValue == null && cleanMode == null && burst == null && ceilingMultiplier == null && ceiling == null) {
            throw AdminException.badRequest("override vazio");
        }
        if (cleanReason != null && cleanReason.length() > 300) {
            throw AdminException.badRequest("reason excede 300 caracteres");
        }
        String overrideId = AdminInputs.idOrUuid(id, 36);

        return AdminInputs.inTx(tx, () -> {
            Tenant tenant = tenantService.lockOrThrow(tenantId);
            ContractService.OpenContract open = contractService.requireOpenContract(tenant.id());
            PlanService.EffectiveLimitTarget target = planService.resolveOverrideTarget(open.planId(), planLimitId);
            LimitSpec merged = AdminInputs.mergeSpec(target.effectiveSpec(), cleanValue, cleanMode,
                    burst, ceilingMultiplier, ceiling);
            String formattedValue = cleanValue == null ? null : AdminInputs.formatValue(merged);
            String formattedMode = cleanMode == null ? null : merged.mode().name();

            repo.insert(overrideId, open.contractId(), target.limit().id(),
                    formattedValue, formattedMode, burst, ceilingMultiplier, ceiling, cleanReason);
            audit.record("OVERRIDE_ADDED", "OVERRIDE", overrideId, tenant.id(),
                    "limitId=" + target.limit().id() + " value=" + formattedValue + " mode=" + formattedMode
                            + " reason=" + cleanReason);
            cacheInvalidator.invalidateAfterCommit();
            return repo.findById(overrideId).orElseThrow();
        });
    }

    public void delete(String tenantId, String overrideId) {
        String cleanOverrideId = AdminInputs.requireText(overrideId, "overrideId", 36);
        AdminInputs.inTx(tx, () -> {
            Tenant tenant = tenantService.lockOrThrow(tenantId);
            ContractService.OpenContract open = contractService.requireOpenContract(tenant.id());
            int removed = repo.deleteByIdAndContract(cleanOverrideId, open.contractId());
            if (removed == 0) {
                throw AdminException.notFound("override não encontrado");
            }
            audit.record("OVERRIDE_REMOVED", "OVERRIDE", cleanOverrideId, tenant.id(), null);
            cacheInvalidator.invalidateAfterCommit();
            return null;
        });
    }
}
