package com.example.throttle.admin.override;

import com.example.throttle.admin.shared.AdminException;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("${throttle.admin.base-path:/v1/throttle}/tenants/{tenantId}/overrides")
public class OverrideController {

    private final OverrideService service;

    public OverrideController(OverrideService service) {
        this.service = service;
    }

    @GetMapping
    List<TenantOverride> list(@PathVariable String tenantId) {
        return service.list(tenantId);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    TenantOverride create(@PathVariable String tenantId,
                          @RequestBody(required = false) CreateOverrideRequest body) {
        if (body == null) {
            throw AdminException.badRequest("corpo da requisição é obrigatório");
        }
        return service.add(tenantId, body.id(), body.planLimitId(), body.value(), body.mode(),
                body.burst(), body.ceilingMultiplier(), body.ceiling(), body.reason());
    }

    @DeleteMapping("/{overrideId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable String tenantId, @PathVariable String overrideId) {
        service.delete(tenantId, overrideId);
    }

    public record CreateOverrideRequest(
            String id,
            String planLimitId,
            String value,
            String mode,
            Long burst,
            Double ceilingMultiplier,
            Long ceiling,
            String reason) {
    }
}
