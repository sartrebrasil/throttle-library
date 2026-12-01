package com.example.throttle.admin.plan;

import com.example.throttle.admin.audit.AuditLog;
import com.example.throttle.admin.shared.AdminException;
import com.example.throttle.admin.shared.AdminInputs;
import com.example.throttle.admin.shared.CacheInvalidator;
import com.example.throttle.model.LimitSpec;
import com.example.throttle.model.LimitType;
import com.example.throttle.model.Mode;
import com.example.throttle.model.Scope;
import org.springframework.transaction.support.TransactionOperations;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public class PlanService {

    public record EffectiveLimitTarget(PlanLimit limit, LimitSpec effectiveSpec) {
    }

    private final PlanRepository repo;
    private final TransactionOperations tx;
    private final CacheInvalidator cacheInvalidator;
    private final AuditLog audit;

    public PlanService(PlanRepository repo, TransactionOperations tx, CacheInvalidator cacheInvalidator) {
        this(repo, tx, cacheInvalidator, AuditLog.NOOP);
    }

    public PlanService(PlanRepository repo, TransactionOperations tx, CacheInvalidator cacheInvalidator,
                       AuditLog audit) {
        this.repo = repo;
        this.tx = tx;
        this.cacheInvalidator = cacheInvalidator;
        this.audit = audit;
    }

    public List<Plan> list() {
        return repo.findAll();
    }

    public Plan get(String id) {
        String cleanId = AdminInputs.requireText(id, "id", 36);
        return repo.findById(cleanId).orElseThrow(() -> AdminException.notFound("plano não encontrado"));
    }

    public Plan requireActiveForContract(String planId) {
        String cleanId = AdminInputs.requireText(planId, "planId", 36);
        Plan chosen = repo.lockById(cleanId).orElseThrow(() -> AdminException.notFound("plano não encontrado"));
        if (!"ACTIVE".equals(chosen.status())) {
            throw AdminException.badRequest("plano DEPRECATED não pode ser contratado");
        }
        return chosen;
    }

    public Plan create(String id, String code, int version, String name, String extendsPlanId, boolean softByDefault) {
        String planId = AdminInputs.idOrUuid(id, 36);
        String cleanCode = AdminInputs.validId(code, "code", 60);
        String cleanName = AdminInputs.requireText(name, "name", 200);
        if (version < 1) {
            throw AdminException.badRequest("version deve ser >= 1");
        }
        String parentId = AdminInputs.blankToNull(extendsPlanId);
        return AdminInputs.inTx(tx, () -> {
            Map<String, Plan> byId = byId(repo.lockAll());
            if (byId.containsKey(planId)) {
                throw AdminException.conflict("id de plano já existente");
            }
            for (Plan existing : byId.values()) {
                if (existing.code().equals(cleanCode) && existing.version() == version) {
                    throw AdminException.conflict("versão já cadastrada para o código " + cleanCode);
                }
            }
            if (parentId != null) {
                if (!byId.containsKey(parentId)) {
                    throw AdminException.notFound("plano base não encontrado");
                }
                ensureNoCycle(planId, parentId, byId);
            }
            repo.deprecateActiveByCode(cleanCode);
            repo.insertPlan(planId, cleanCode, version, cleanName, parentId, softByDefault);
            audit.record("PLAN_CREATED", "PLAN", planId, null,
                    "code=" + cleanCode + " version=" + version + " extends=" + parentId);
            cacheInvalidator.invalidateAfterCommit();
            return repo.findById(planId).orElseThrow();
        });
    }

    public Plan extend(String id, String extendsPlanId) {
        String planId = AdminInputs.requireText(id, "id", 36);
        String parentId = AdminInputs.blankToNull(extendsPlanId);
        return AdminInputs.inTx(tx, () -> {
            Map<String, Plan> byId = byId(repo.lockAll());
            Plan target = byId.get(planId);
            if (target == null) {
                throw AdminException.notFound("plano não encontrado");
            }
            if (parentId != null) {
                if (!byId.containsKey(parentId)) {
                    throw AdminException.notFound("plano base não encontrado");
                }
                ensureNoCycle(planId, parentId, byId);
            }
            requireNotContracted(planId, byId);
            Map<String, Plan> simulated = new LinkedHashMap<>(byId);
            simulated.put(planId, new Plan(target.id(), target.code(), target.version(), target.name(),
                    target.status(), parentId, target.softByDefault()));
            ensureOpenOverridesRemainValid(simulated, repo.findAllLimits());

            repo.updateExtends(planId, parentId);
            audit.record("PLAN_EXTENDS_CHANGED", "PLAN", planId, null, "extends=" + parentId);
            cacheInvalidator.invalidateAfterCommit();
            return repo.findById(planId).orElseThrow();
        });
    }

    public Plan deprecate(String id) {
        String planId = AdminInputs.requireText(id, "id", 36);
        return AdminInputs.inTx(tx, () -> {
            repo.lockById(planId).orElseThrow(() -> AdminException.notFound("plano não encontrado"));
            repo.updateStatus(planId, "DEPRECATED");
            audit.record("PLAN_DEPRECATED", "PLAN", planId, null, null);
            cacheInvalidator.invalidateAfterCommit();
            return repo.findById(planId).orElseThrow();
        });
    }

    /**
     * Cria a próxima versão do código, com os mesmos limites e herança, e a torna a ACTIVE. Quem já contratou a
     * versão anterior continua nela: é o caminho para mudar um plano que já tem contratantes.
     */
    public Plan cloneNextVersion(String id) {
        String planId = AdminInputs.requireText(id, "id", 36);
        return AdminInputs.inTx(tx, () -> {
            Map<String, Plan> byId = byId(repo.lockAll());
            Plan source = byId.get(planId);
            if (source == null) {
                throw AdminException.notFound("plano não encontrado");
            }
            int next = byId.values().stream().filter(p -> p.code().equals(source.code()))
                    .mapToInt(Plan::version).max().orElse(0) + 1;
            String newId = UUID.randomUUID().toString();
            repo.deprecateActiveByCode(source.code());
            repo.insertPlan(newId, source.code(), next, source.name(), source.extendsPlanId(), source.softByDefault());
            for (PlanLimit l : repo.findLimitsByPlan(planId)) {
                repo.insertLimit(UUID.randomUUID().toString(), newId, l.policy(), l.type(), l.scope(), l.value(),
                        l.mode(), l.burst(), l.ceilingMultiplier(), l.ceiling());
            }
            audit.record("PLAN_CLONED", "PLAN", newId, null,
                    "code=" + source.code() + " version=" + next + " from=" + planId);
            cacheInvalidator.invalidateAfterCommit();
            return repo.findById(newId).orElseThrow();
        });
    }

    /**
     * Um plano que algum tenant já contratou (ele ou um plano que o herda) não muda por baixo dos contratantes:
     * a mudança de limite valeria retroativamente e sem versão anterior para voltar. Clone a versão e edite a cópia.
     */
    private void requireNotContracted(String planId, Map<String, Plan> byId) {
        Set<String> affected = new HashSet<>();
        affected.add(planId);
        for (Plan candidate : byId.values()) {
            String cursor = candidate.extendsPlanId();
            for (int hops = 0; cursor != null && hops <= byId.size(); hops++) {
                if (cursor.equals(planId)) {
                    affected.add(candidate.id());
                    break;
                }
                Plan parent = byId.get(cursor);
                cursor = parent == null ? null : parent.extendsPlanId();
            }
        }
        if (repo.hasContracts(affected)) {
            throw AdminException.conflict(
                    "PLAN_IN_USE: o plano (ou um que o herda) já foi contratado; clone a versão e edite a cópia");
        }
    }

    private static String describe(String policy, LimitSpec spec, String value) {
        return "policy=" + policy + " " + spec.type() + "/" + spec.scope() + " " + value + " mode=" + spec.mode();
    }

    public List<PlanLimit> limits(String planId) {
        get(planId);
        return repo.findLimitsByPlan(planId.trim());
    }

    public PlanLimit addLimit(String planId, String id, String policy, String type, String scope, String value,
                              String mode, Long burst, Double ceilingMultiplier, Long ceiling) {
        String cleanPlanId = AdminInputs.requireText(planId, "planId", 36);
        String limitId = AdminInputs.idOrUuid(id, 36);
        String cleanPolicy = AdminInputs.normalizePolicy(policy);
        LimitSpec spec = AdminInputs.parseSpec(type, scope, value, mode, burst, ceilingMultiplier, ceiling);
        String formattedValue = AdminInputs.formatValue(spec);

        return AdminInputs.inTx(tx, () -> {
            Map<String, Plan> byId = byId(repo.lockAll());
            if (!byId.containsKey(cleanPlanId)) {
                throw AdminException.notFound("plano não encontrado");
            }
            requireNotContracted(cleanPlanId, byId);
            List<PlanLimit> simulatedLimits = new ArrayList<>(repo.findAllLimits());
            PlanLimit candidate = new PlanLimit(limitId, cleanPlanId, cleanPolicy, spec.type().name(),
                    spec.scope().name(), formattedValue, spec.mode().name(), burst, ceilingMultiplier, ceiling);
            simulatedLimits.add(candidate);
            ensureOpenOverridesRemainValid(byId, simulatedLimits);

            repo.insertLimit(limitId, cleanPlanId, cleanPolicy, spec.type().name(), spec.scope().name(),
                    formattedValue, spec.mode().name(), burst, ceilingMultiplier, ceiling);
            audit.record("PLAN_LIMIT_ADDED", "PLAN", cleanPlanId, null, describe(cleanPolicy, spec, formattedValue));
            cacheInvalidator.invalidateAfterCommit();
            return repo.findLimitById(limitId).orElseThrow();
        });
    }

    public void deleteLimit(String planId, String limitId) {
        String cleanPlanId = AdminInputs.requireText(planId, "planId", 36);
        String cleanLimitId = AdminInputs.requireText(limitId, "limitId", 36);
        AdminInputs.inTx(tx, () -> {
            Map<String, Plan> byId = byId(repo.lockAll());
            get(cleanPlanId);
            requireNotContracted(cleanPlanId, byId);
            if (repo.hasAnyOverrideReferencing(cleanLimitId)) {
                throw AdminException.conflict("limite referenciado por override de tenant");
            }
            int removed = repo.deleteLimit(cleanPlanId, cleanLimitId);
            if (removed == 0) {
                throw AdminException.notFound("limite não encontrado neste plano");
            }
            audit.record("PLAN_LIMIT_REMOVED", "PLAN", cleanPlanId, null, "limitId=" + cleanLimitId);
            cacheInvalidator.invalidateAfterCommit();
            return null;
        });
    }

    /**
     * Valida que {@code planLimitId} existe, pertence à cadeia do {@code contractedPlanId} e é o limite
     * efetivo (não sombreado por plano filho), retornando o {@link LimitSpec} efetivo (já considerando
     * {@code softByDefault} de planos filhos).
     */
    public EffectiveLimitTarget resolveOverrideTarget(String contractedPlanId, String planLimitId) {
        String cleanLimitId = AdminInputs.requireText(planLimitId, "planLimitId", 36);
        Map<String, Plan> byId = byId(repo.lockAll());
        List<PlanLimit> allLimits = repo.findAllLimits();
        return resolveTargetInGraph(byId, allLimits, contractedPlanId, cleanLimitId, false);
    }

    private void ensureOpenOverridesRemainValid(Map<String, Plan> plansById, List<PlanLimit> allLimits) {
        for (PlanRepository.OpenOverrideRef ref : repo.findOpenOverrides()) {
            resolveTargetInGraph(plansById, allLimits, ref.contractedPlanId(), ref.planLimitId(), true);
        }
    }

    private static EffectiveLimitTarget resolveTargetInGraph(
            Map<String, Plan> plansById, List<PlanLimit> allLimits,
            String contractedPlanId, String planLimitId, boolean conflictOnFailure) {

        PlanLimit target = null;
        for (PlanLimit l : allLimits) {
            if (l.id().equals(planLimitId)) {
                target = l;
                break;
            }
        }
        if (target == null) {
            throw conflictOnFailure
                    ? AdminException.conflict("existem overrides ativos apontando para o limite removido")
                    : AdminException.badRequest("limite não encontrado");
        }

        List<Plan> chain = chainFromLeaf(plansById, contractedPlanId);
        int targetIdx = -1;
        for (int i = 0; i < chain.size(); i++) {
            if (chain.get(i).id().equals(target.planId())) {
                targetIdx = i;
                break;
            }
        }
        if (targetIdx < 0) {
            throw conflictOnFailure
                    ? AdminException.conflict("existem overrides ativos que ficariam fora da nova cadeia de herança")
                    : AdminException.badRequest("limite fora da cadeia do plano contratado");
        }

        boolean softInherited = false;
        for (int i = 0; i < targetIdx; i++) {
            Plan descendant = chain.get(i);
            if (descendant.softByDefault()) {
                softInherited = true;
            }
            for (PlanLimit l : allLimits) {
                if (l.planId().equals(descendant.id())
                        && l.policy().equals(target.policy())
                        && l.type().equals(target.type())
                        && l.scope().equals(target.scope())) {
                    throw conflictOnFailure
                            ? AdminException.conflict("existem overrides ativos que seriam sombreados pelo novo limite")
                            : AdminException.badRequest("limite sombreado por definição mais específica na cadeia do plano");
                }
            }
        }

        LimitSpec spec = LimitSpec.of(
                LimitType.valueOf(target.type()),
                Scope.valueOf(target.scope()),
                target.value(),
                Mode.valueOf(target.mode()),
                target.burst(),
                target.ceilingMultiplier(),
                target.ceiling());
        if (softInherited && spec.mode() == Mode.BLOCK) {
            spec = spec.withMode(Mode.ALLOW_AND_METER);
        }
        return new EffectiveLimitTarget(target, spec);
    }

    private static List<Plan> chainFromLeaf(Map<String, Plan> byId, String startPlanId) {
        List<Plan> chain = new ArrayList<>();
        Set<String> visited = new HashSet<>();
        String cursor = startPlanId;
        while (cursor != null) {
            if (!visited.add(cursor)) {
                throw AdminException.badRequest("ciclo de herança");
            }
            Plan plan = byId.get(cursor);
            if (plan == null) {
                throw AdminException.notFound("plano não encontrado: " + cursor);
            }
            chain.add(plan);
            cursor = plan.extendsPlanId();
        }
        return chain;
    }

    private static void ensureNoCycle(String planId, String parentId, Map<String, Plan> byId) {
        Set<String> visited = new HashSet<>();
        visited.add(planId);
        String cursor = parentId;
        while (cursor != null) {
            if (!visited.add(cursor)) {
                throw AdminException.badRequest("ciclo de herança");
            }
            Plan parent = byId.get(cursor);
            if (parent == null) {
                throw AdminException.notFound("plano base não encontrado");
            }
            cursor = parent.extendsPlanId();
        }
    }

    private static Map<String, Plan> byId(List<Plan> plans) {
        Map<String, Plan> map = new LinkedHashMap<>();
        for (Plan p : plans) {
            map.put(p.id(), p);
        }
        return map;
    }
}
