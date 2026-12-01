package com.example.throttle.admin.plan;

import com.example.throttle.admin.shared.AdminException;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("${throttle.admin.base-path:/v1/throttle}/plans")
public class PlanController {

    private final PlanService service;

    public PlanController(PlanService service) {
        this.service = service;
    }

    @GetMapping
    List<Plan> list() {
        return service.list();
    }

    @GetMapping("/{id}")
    Plan get(@PathVariable String id) {
        return service.get(id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Plan create(@RequestBody(required = false) CreatePlanRequest body) {
        if (body == null) {
            throw AdminException.badRequest("corpo da requisição é obrigatório");
        }
        if (body.version() == null) {
            throw AdminException.badRequest("version é obrigatório");
        }
        return service.create(body.id(), body.code(), body.version(), body.name(), body.extendsPlanId(),
                Boolean.TRUE.equals(body.softByDefault()));
    }

    @PutMapping("/{id}/extends")
    Plan extend(@PathVariable String id, @RequestBody(required = false) UpdateExtendsRequest body) {
        if (body == null) {
            throw AdminException.badRequest("corpo da requisição é obrigatório");
        }
        return service.extend(id, body.extendsPlanId());
    }

    @PostMapping("/{id}/deprecate")
    Plan deprecate(@PathVariable String id) {
        return service.deprecate(id);
    }

    @PostMapping("/{id}/clone")
    @ResponseStatus(HttpStatus.CREATED)
    Plan cloneNextVersion(@PathVariable String id) {
        return service.cloneNextVersion(id);
    }

    @GetMapping("/{id}/limits")
    List<PlanLimit> limits(@PathVariable String id) {
        return service.limits(id);
    }

    @PostMapping("/{id}/limits")
    @ResponseStatus(HttpStatus.CREATED)
    PlanLimit addLimit(@PathVariable String id, @RequestBody(required = false) CreateLimitRequest body) {
        if (body == null) {
            throw AdminException.badRequest("corpo da requisição é obrigatório");
        }
        return service.addLimit(id, body.id(), body.policy(), body.type(), body.scope(), body.value(), body.mode(),
                body.burst(), body.ceilingMultiplier(), body.ceiling());
    }

    @DeleteMapping("/{id}/limits/{limitId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteLimit(@PathVariable String id, @PathVariable String limitId) {
        service.deleteLimit(id, limitId);
    }

    public record CreatePlanRequest(
            String id,
            String code,
            Integer version,
            String name,
            String extendsPlanId,
            Boolean softByDefault) {
    }

    public record UpdateExtendsRequest(String extendsPlanId) {
    }

    public record CreateLimitRequest(
            String id,
            String policy,
            String type,
            String scope,
            String value,
            String mode,
            Long burst,
            Double ceilingMultiplier,
            Long ceiling) {
    }
}
