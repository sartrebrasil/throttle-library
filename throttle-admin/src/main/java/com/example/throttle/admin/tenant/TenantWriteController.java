package com.example.throttle.admin.tenant;

import com.example.throttle.admin.shared.AdminException;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Escrita de tenants ({@code POST /tenants}, {@code PUT /tenants/{id}/status}).
 * Pode ser desligada com {@code throttle.admin.tenants.write=false} quando outro serviço é dono do cadastro.
 */
@RestController
@RequestMapping("${throttle.admin.base-path:/v1/throttle}/tenants")
public class TenantWriteController {

    private final TenantService service;

    public TenantWriteController(TenantService service) {
        this.service = service;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Tenant create(@RequestBody(required = false) CreateTenantRequest body) {
        if (body == null) {
            throw AdminException.badRequest("corpo da requisição é obrigatório");
        }
        return service.create(body.id(), body.name());
    }

    @PutMapping("/{id}/status")
    Tenant setStatus(@PathVariable String id, @RequestBody(required = false) UpdateStatusRequest body) {
        if (body == null) {
            throw AdminException.badRequest("corpo da requisição é obrigatório");
        }
        return service.setStatus(id, body.status());
    }

    public record CreateTenantRequest(String id, String name) {
    }

    public record UpdateStatusRequest(String status) {
    }
}
