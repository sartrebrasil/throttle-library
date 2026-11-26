# throttle — rate limit, cota e concorrência por plano (Spring Boot MVC e WebFlux)

Starter Spring Boot autoconfigurável. Controllers anotados com `@Throttled` trazem valores **default**;
quando existe plano para o tenant, os valores do plano **sobrescrevem** a anotação.

Veja o documento de design (`docs/design-starter-throttling-planos.md`) para as decisões de arquitetura.

## Módulos

| Módulo | Conteúdo |
|---|---|
| `throttle-core` | Modelos, `ThrottleEngine`, planos com herança, SPIs, `ThrottleService`, `UsageMeter`. Sem Spring. |
| `throttle-store-memory` | `InMemoryLimitStore` (testes e instância única). |
| `throttle-store-redis` | `RedisLimitStore`: Lettuce assíncrono + scripts Lua atômicos. Redis 6+. |
| `throttle-store-bucket4j` | `Bucket4jLimitStore`: rate via Bucket4j (Lettuce, assíncrono); cota e concorrência delegadas ao store Redis. Opcional. |
| `throttle-plans-jdbc` | Catálogo JDBC: tenant, plano versionado, limite, contratação e override. |
| `throttle-web-servlet` | `ThrottleInterceptor` (Spring MVC). |
| `throttle-web-reactive` | `ThrottleWebFilter` (WebFlux). |
| `throttle-spring-boot-autoconfigure` | Autoconfiguração e `throttle.*`. |
| `throttle-spring-boot-starter` | Core + autoconfigure + store em memória + os dois adaptadores web. |
| `example/throttle-demo-yaml` | API de exemplo: planos e tenants no `application.yaml`. |
| `example/throttle-demo-jdbc` | A mesma API: catálogo no YAML, plano e overrides do tenant no H2. |

Redis e JDBC são módulos à parte: adicione `throttle-store-redis` e/ou `throttle-plans-jdbc` ao projeto
quando for usá-los.

## Uso

```xml
<dependency>
  <groupId>com.example.throttle</groupId>
  <artifactId>throttle-spring-boot-starter</artifactId>
  <version>0.1.0-SNAPSHOT</version>
</dependency>
<!-- produção com várias réplicas: -->
<dependency>
  <groupId>com.example.throttle</groupId>
  <artifactId>throttle-store-redis</artifactId>
  <version>0.1.0-SNAPSHOT</version>
</dependency>
```

```java
@RestController
class NotaController {

    @PostMapping("/notas")
    @Throttled(policy = "emitir-nota", rate = "10/s", quota = "5000/month", concurrency = 20,
               scopes = {Scope.TENANT})
    Nota emitir(@RequestBody Pedido pedido) { ... }

    @GetMapping("/notas")
    @Throttled(policy = "listar-notas", limits = {
        @Limit(type = LimitType.RATE, scope = Scope.USER, value = "20/s"),
        @Limit(type = LimitType.RATE, scope = Scope.IP,   value = "50/s", burst = 100)
    })
    List<Nota> listar() { ... }
}
```

## Configuração (`application.yml`)

```yaml
throttle:
  store: redis                 # memory | redis
  redis:
    uri: redis://localhost:6379
    rate-engine: lua           # lua (padrão) | bucket4j (exige o módulo throttle-store-bucket4j)
  fail-mode: open              # open | closed (store indisponível)
  unresolved-tenant: deny      # deny | default-plan | skip
  default-plan: free
  quota-zone: America/Sao_Paulo
  identity: { tenant-claim: tenant_id, user-claim: sub, client-claim: azp }
  ip: { trusted-proxies: [10.0.0.0/8] }
  hard-ceiling: { quota: 2.0, rate: 2.0, concurrency: 1.5, warn-at: 0.8 }
  usage: { enabled: true, compensate-on-error: false }

  plans:
    free:
      policies:
        emitir-nota:
          limits:
            - { type: RATE,        scope: TENANT, value: 1/s,       mode: BLOCK }
            - { type: QUOTA,       scope: TENANT, value: 100/month, mode: BLOCK }
            - { type: CONCURRENCY, scope: TENANT, value: 2,         mode: BLOCK }
    basic:
      extends: free
      policies:
        emitir-nota:
          limits:
            - { type: RATE,  scope: TENANT, value: 5/s }
            - { type: QUOTA, scope: TENANT, value: 5000/month }
    pro:        { extends: basic, policies: { ... } }
    enterprise: { extends: pro,   policies: { ... } }
    custom:
      extends: enterprise
      soft-by-default: true    # limites herdados passam a ALLOW_AND_METER

  tenants:                     # tenant-source: properties (padrão)
    tenant-123:
      plan: custom
      overrides:
        emitir-nota:
          - { type: QUOTA, scope: TENANT, value: 200000/month, mode: ALLOW_AND_METER, ceiling-multiplier: 1.5 }
```

Para ler o cadastro do banco: `throttle.tenant-source: jdbc`. H2 usa `db/throttle/schema.sql`;
PostgreSQL usa `db/throttle/schema-postgres.sql` (índice parcial da contratação aberta).
Nesse modo o YAML de `throttle.plans` e `throttle.tenants` não entra: planos, limites, contratação e
overrides vêm das tabelas. A chave do plano no catálogo é `código@versão`; `throttle.default-plan` continua
sendo o código e aponta para a única versão `ACTIVE`. Tenant `SUSPENDED` recebe 403 sem consumir contador.

Em endpoints MVC/WebFlux, `@Throttled` pode omitir `policy`: a chave será derivada como
`MÉTODO /path/{}` (por exemplo, `POST /notas` ou `GET /notas/{}`). O path usa o padrão da rota,
não o valor concreto do parâmetro. Para compartilhar uma cota entre endpoints, informe uma `policy`
explícita nos métodos e use essa mesma chave no plano; chamadas via `ThrottleService` continuam
exigindo a chave explicitamente.
Em YAML, chaves derivadas precisam de colchetes para preservar espaços e caracteres da rota:
`"[POST /notas]":` e `"[GET /notas/{}]":`.

Os dois exemplos em `example/` sobem essa API (três endpoints). O tenant vem do header `X-Tenant-Id`.
O de YAML guarda planos e tenants em `throttle.*`. O de JDBC usa H2 em memória (`data.sql`).

### Precedência de valores

1. override do tenant → 2. plano do tenant (herança resolvida) → 3. anotação → 4. `throttle.defaults.*`

### Excedente (plano custom)

`mode: ALLOW_AND_METER` deixa passar e contabiliza. Só a **cota** gera `UsageEvent` cobrável; rate e concorrência
em modo soft geram apenas métrica. O **teto de segurança** (`hard-ceiling`) bloqueia mesmo em modo soft
(HTTP 429, `reason=HARD_CEILING`). Por limite, `ceiling-multiplier` ou `ceiling` (absoluto) vencem o default por tipo.

## Pontos de extensão

Declare um bean para substituir qualquer um: `PlanProvider`, `TenantAssignmentSource`, `TenantResolver`,
`UserResolver`, `ClientIpResolver`, `LimitStore`, `UsageRecorder` (padrão: só log), `ThrottleMetrics`,
`ServletClaimsExtractor`, `ReactiveClaimsExtractor`.

- **`UsageRecorder`**: grave os eventos em outbox/fila para o billing consumir.
- **Fora de HTTP**: injete `ThrottleService` (`check`, `guard`) e `UsageMeter` (documentos processados, sem bloqueio).

## Rate com Bucket4j (opcional)

Adicione `throttle-store-bucket4j` e configure `throttle.store: redis` + `throttle.redis.rate-engine: bucket4j`.
Só o rate passa pelo Bucket4j; cota e concorrência seguem nos scripts Lua do `RedisLimitStore`.

- **Configuração na chave:** um balde distribuído do Bucket4j mantém a configuração de quando foi criado. Para
  que upgrades de plano e overrides valham, a chave do balde inclui `capacidade-reposição-período`: mudou o
  limite, nasce um balde novo (cheio) e o antigo expira.
- **Teto de segurança:** em modo soft há um segundo balde só para o excedente (capacidade e reposição = teto
  menos contratado). O caminho normal faz uma ida ao Redis; acima do contratado, duas, e os dois baldes não são
  atualizados atomicamente entre si (no Lua são).
- Versão do Bucket4j na propriedade `bucket4j.version` do pom pai (8.20.0; confirme no Maven Central).
  O artefato é `bucket4j_jdk17-lettuce` (o nome antigo `bucket4j-redis` não existe mais a partir da 8.11).

## Respostas HTTP

429 (`LIMIT` / `HARD_CEILING`), 403 (tenant não resolvido, política `deny`), 503 (store fora do ar com
`fail-mode: closed`). Corpo `application/problem+json`; headers `Retry-After`, `X-RateLimit-*`,
`X-Quota-Remaining`, `X-Throttle-Overage`.

## Build

```bash
mvn verify          # Java 21, Spring Boot 4.2 (propriedade spring-boot.version no pom pai)
```

Renomear o pacote/`groupId` (`com.example.throttle`) é uma troca global de texto e de diretórios.

## Estado desta versão

- `mvn verify` passa em Java 21 / Spring Boot 4.2: os nove módulos compilam.
- Testes: limites, planos e IP no `throttle-core`; 11 cenários do motor no store em memória; 6 do
  `Bucket4jLimitStore` com backend falso (sem Redis).
- `LettuceBucket4jRateBackend` compila contra Bucket4j 8.20.0. É a única classe que toca a API dele; se a
  versão mudar, confira o builder (a sintaxe mudou na 8.11).
- Sem testes de integração ainda (Redis com Testcontainers; contrato web servlet x reativo).

## Limitações conhecidas

- Cota só mensal (calendário, na zona `quota-zone`).
- O lease de concorrência no Redis precisa ser maior que a duração máxima de uma requisição.
- Scripts Lua enviados via `EVAL` a cada chamada (sem `EVALSHA`); otimização futura.
- Cache de planos sem limite de tamanho (adequado a milhares de tenants).
- Endpoints funcionais do WebFlux (`RouterFunction`): use `ThrottleService`.
