package com.example.throttle.admin.contract;

import com.example.throttle.admin.plan.PlanService;
import com.example.throttle.admin.audit.AuditLog;
import com.example.throttle.admin.shared.AdminException;
import com.example.throttle.admin.shared.AdminInputs;
import com.example.throttle.admin.shared.CacheInvalidator;
import com.example.throttle.admin.tenant.Tenant;
import com.example.throttle.admin.tenant.TenantService;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public class ContractService {

    public record OpenContract(String contractId, String planId) {
    }

    private final ContractRepository repo;
    private final TenantService tenantService;
    private final PlanService planService;
    private final TransactionOperations tx;
    private final CacheInvalidator cacheInvalidator;
    private final AuditLog audit;

    public ContractService(ContractRepository repo, TenantService tenantService, PlanService planService,
                           TransactionOperations tx, CacheInvalidator cacheInvalidator) {
        this(repo, tenantService, planService, tx, cacheInvalidator, AuditLog.NOOP);
    }

    public ContractService(ContractRepository repo, TenantService tenantService, PlanService planService,
                           TransactionOperations tx, CacheInvalidator cacheInvalidator, AuditLog audit) {
        this.audit = audit;
        this.repo = repo;
        this.tenantService = tenantService;
        this.planService = planService;
        this.tx = tx;
        this.cacheInvalidator = cacheInvalidator;
    }

    public List<Contract> list(String tenantId) {
        Tenant tenant = tenantService.get(tenantId);
        return repo.findByTenant(tenant.id());
    }

    public OpenContract requireOpenContract(String tenantId) {
        Tenant tenant = tenantService.get(tenantId);
        ContractRepository.OpenRow open = repo.findOpen(tenant.id())
                .orElseThrow(() -> AdminException.badRequest("tenant sem contratação aberta"));
        return new OpenContract(open.id(), open.planId());
    }

    public Contract assign(String tenantId, String id, String planId) {
        String contractId = AdminInputs.idOrUuid(id, 36);
        String cleanPlanId = AdminInputs.requireText(planId, "planId", 36);
        Instant requestedAt = Instant.now();

        return AdminInputs.inTx(tx, () -> {
            Tenant tenant = tenantService.lockOrThrow(tenantId);
            planService.requireActiveForContract(cleanPlanId);

            Optional<ContractRepository.OpenRow> open = repo.findOpen(tenant.id());
            Instant start = requestedAt;
            if (open.isPresent()) {
                Instant previousStart = open.get().validFrom();
                if (!start.isAfter(previousStart)) {
                    start = previousStart.plusMillis(1);
                }
                repo.closeOpen(tenant.id(), start);
            }
            repo.insert(contractId, tenant.id(), cleanPlanId, start);
            audit.record("PLAN_ASSIGNED", "CONTRACT", contractId, tenant.id(),
                    "planId=" + cleanPlanId + " from=" + start + " replaced="
                            + open.map(ContractRepository.OpenRow::planId).orElse(null));
            cacheInvalidator.invalidateAfterCommit();
            return repo.findById(contractId).orElseThrow();
        });
    }
}
