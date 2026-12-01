package com.example.throttle.admin.tenant;

import com.example.throttle.admin.audit.AuditLog;
import com.example.throttle.admin.shared.AdminException;
import com.example.throttle.admin.shared.AdminInputs;
import com.example.throttle.admin.shared.CacheInvalidator;
import org.springframework.transaction.support.TransactionOperations;

import java.util.List;

public class TenantService {

    private static final int DEFAULT_LIMIT = 200;
    private static final int MAX_LIMIT = 1000;

    private final TenantRepository repo;
    private final TransactionOperations tx;
    private final CacheInvalidator cacheInvalidator;
    private final AuditLog audit;

    public TenantService(TenantRepository repo, TransactionOperations tx, CacheInvalidator cacheInvalidator) {
        this(repo, tx, cacheInvalidator, AuditLog.NOOP);
    }

    public TenantService(TenantRepository repo, TransactionOperations tx, CacheInvalidator cacheInvalidator,
                         AuditLog audit) {
        this.repo = repo;
        this.tx = tx;
        this.cacheInvalidator = cacheInvalidator;
        this.audit = audit;
    }

    public List<Tenant> list(Integer limit, String afterId) {
        int pageSize = limit == null ? DEFAULT_LIMIT : limit;
        if (pageSize < 1 || pageSize > MAX_LIMIT) {
            throw AdminException.badRequest("limit deve estar entre 1 e " + MAX_LIMIT);
        }
        return repo.findPage(pageSize, AdminInputs.blankToNull(afterId));
    }

    public Tenant get(String id) {
        String cleanId = AdminInputs.requireText(id, "id", 100);
        return repo.findById(cleanId).orElseThrow(() -> AdminException.notFound("tenant não encontrado"));
    }

    public Tenant lockOrThrow(String id) {
        String cleanId = AdminInputs.requireText(id, "tenantId", 100);
        return repo.lockById(cleanId).orElseThrow(() -> AdminException.notFound("tenant não encontrado"));
    }

    public Tenant create(String id, String name) {
        String tenantId = AdminInputs.idOrUuid(id, 100);
        String cleanName = AdminInputs.requireText(name, "name", 200);
        return AdminInputs.inTx(tx, () -> {
            repo.insert(tenantId, cleanName);
            audit.record("TENANT_CREATED", "TENANT", tenantId, tenantId, "name=" + cleanName);
            cacheInvalidator.invalidateAfterCommit();
            return repo.findById(tenantId).orElseThrow();
        });
    }

    public Tenant setStatus(String id, String status) {
        String cleanStatus = AdminInputs.requireText(status, "status", 20);
        if (!"ACTIVE".equals(cleanStatus) && !"SUSPENDED".equals(cleanStatus)) {
            throw AdminException.badRequest("status inválido: use ACTIVE ou SUSPENDED");
        }
        return AdminInputs.inTx(tx, () -> {
            lockOrThrow(id);
            repo.updateStatus(id.trim(), cleanStatus);
            audit.record("TENANT_STATUS_CHANGED", "TENANT", id.trim(), id.trim(), "status=" + cleanStatus);
            cacheInvalidator.invalidateAfterCommit();
            return repo.findById(id.trim()).orElseThrow();
        });
    }
}
