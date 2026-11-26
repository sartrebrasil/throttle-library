package com.example.throttle.demo.jdbc;

import com.example.throttle.annotation.Limit;
import com.example.throttle.annotation.Throttled;
import com.example.throttle.model.LimitType;
import com.example.throttle.model.Scope;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Três endpoints. Os valores da anotação são o default; o plano do tenant (banco) os substitui
 * quando declara o mesmo par tipo+escopo.
 */
@RestController
@RequestMapping("/notas")
public class NotaController {

    @PostMapping
    @Throttled(policy = "emitir-nota", rate = "10/s", quota = "100/month", concurrency = 5,
            scopes = {Scope.TENANT})
    Nota emitir(@RequestHeader(HeaderTenantResolver.HEADER) String tenant) {
        return new Nota(tenant, "emitida");
    }

    @GetMapping
    @Throttled(policy = "listar-notas", limits = {
            @Limit(type = LimitType.RATE, scope = Scope.TENANT, value = "20/s"),
            @Limit(type = LimitType.RATE, scope = Scope.IP, value = "30/s", burst = 40)
    })
    List<Nota> listar(@RequestHeader(HeaderTenantResolver.HEADER) String tenant) {
        return List.of(new Nota(tenant, "nfe-1"));
    }

    @GetMapping("/{id}")
    @Throttled(policy = "consultar-nota", rate = "15/s")
    Nota consultar(@RequestHeader(HeaderTenantResolver.HEADER) String tenant, @PathVariable String id) {
        return new Nota(tenant, id);
    }

    public record Nota(String tenant, String id) {
    }
}
