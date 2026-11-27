package com.example.throttle.admin.delivery;

import com.example.throttle.plan.RemotePlan;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Plano já resolvido para engines remotos sem acesso ao banco. */
@RestController
@RequestMapping("/internal/throttle")
public class PolicyDeliveryController {

    private final PolicyDeliveryService service;

    public PolicyDeliveryController(PolicyDeliveryService service) {
        this.service = service;
    }

    @GetMapping("/tenants/{tenantId}")
    RemotePlan tenant(@PathVariable String tenantId) {
        return service.resolveTenant(tenantId);
    }

    @GetMapping("/plans/default")
    RemotePlan fallback(@RequestParam(required = false) String name) {
        return service.resolveDefault(name);
    }
}
