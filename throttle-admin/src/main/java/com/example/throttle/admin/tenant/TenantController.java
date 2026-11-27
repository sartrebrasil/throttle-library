package com.example.throttle.admin.tenant;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("${throttle.admin.base-path:/v1/throttle}/tenants")
public class TenantController {

    private final TenantService service;

    public TenantController(TenantService service) {
        this.service = service;
    }

    @GetMapping
    List<Tenant> list(@RequestParam(required = false) Integer limit,
                      @RequestParam(required = false) String afterId) {
        return service.list(limit, afterId);
    }

    @GetMapping("/{id}")
    Tenant get(@PathVariable String id) {
        return service.get(id);
    }
}
