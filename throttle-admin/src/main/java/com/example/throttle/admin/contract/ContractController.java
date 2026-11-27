package com.example.throttle.admin.contract;

import com.example.throttle.admin.shared.AdminException;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("${throttle.admin.base-path:/v1/throttle}/tenants/{tenantId}/plans")
public class ContractController {

    private final ContractService service;

    public ContractController(ContractService service) {
        this.service = service;
    }

    @GetMapping
    List<Contract> list(@PathVariable String tenantId) {
        return service.list(tenantId);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Contract assign(@PathVariable String tenantId, @RequestBody(required = false) AssignPlanRequest body) {
        if (body == null) {
            throw AdminException.badRequest("corpo da requisição é obrigatório");
        }
        return service.assign(tenantId, body.id(), body.planId());
    }

    public record AssignPlanRequest(String id, String planId) {
    }
}
