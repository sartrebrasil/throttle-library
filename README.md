# throttle — rate limit, cota e concorrência por plano (Spring Boot MVC e WebFlux)

Starter Spring Boot autoconfigurável. Controllers anotados com `@Throttled` trazem valores **default**;
quando existe plano para o tenant, os valores do plano **sobrescrevem** a anotação.

Veja o documento de design (`docs/design-starter-throttling-planos.md`) para as decisões de arquitetura.

## Módulos

| Módulo | Conteúdo |
|---|---|
| `throttle-core` | Modelos, `ThrottleEngine`, planos com herança, SPIs, stores (`InMemoryLimitStore`, `RedisLimitStore`, `Bucket4jLimitStore`) e `HttpPlanProvider`. Bibliotecas externas são opcionais. |
| `throttle-spring-boot-starter` | Autoconfiguração (`throttle.*`), adaptadores Spring MVC (`ThrottleInterceptor`) e WebFlux (`ThrottleWebFilter`), e seleção automática da fonte de planos (`auto`, `http`, `jdbc`, `properties`). |
| `throttle-admin` | Catálogo JDBC (`JdbcThrottleCatalog` + migrações Flyway `db/throttle/{vendor}/V202611270001__tenants_plans_and_limits.sql`) + API REST de cadastro (`/v1/throttle`) e entrega de planos resolvidos (`/internal/throttle`). Opcional (fora do starter). |
| `example/throttle-demo-yaml` | API de exemplo: planos e tenants no `application.yaml`. |
| `example/throttle-demo-jdbc` | API de exemplo em serviço único (`starter` + `throttle-admin` + H2, lendo direto via JDBC sem REST). |

## Perfis de uso

**1. Microserviço de negócio (usa `@Throttled`, sem banco)**
```xml
<dependency>
  <groupId>com.example.throttle</groupId>
  <artifactId>throttle-spring-boot-starter</artifactId>
  <version>0.1.0-SNAPSHOT</version>
</dependency>
<!-- produção com várias réplicas: basta adicionar lettuce-core -->
<dependency>
  <groupId>io.lettuce</groupId>
  <artifactId>lettuce-core</artifactId>
</dependency>
```
E aponte para o serviço `throttle-admin` (`throttle.http-plan.base-url: http://throttle-admin:8080`).

**2. Serviço `throttle-admin` dedicado (ou serviço único com `@Throttled` + banco no mesmo processo)**
```xml
<dependency>
  <groupId>com.example.throttle</groupId>
  <artifactId>throttle-spring-boot-starter</artifactId>
  <version>0.1.0-SNAPSHOT</version>
</dependency>
<dependency>
  <groupId>com.example.throttle</groupId>
  <artifactId>throttle-admin</artifactId>
  <version>0.1.0-SNAPSHOT</version>
</dependency>
```
Sem `throttle.http-plan.base-url`, o modo padrão (`plan-source: auto`) detecta `throttle-admin` + `DataSource` e lê os planos direto via JDBC com cache em memória (sem chamada REST).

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
  plan-source: auto            # auto (padrão) | http | jdbc | properties
  store: redis                 # memory | redis
  redis:
    uri: redis://localhost:6379
    rate-engine: lua           # lua (padrão) | bucket4j (exige bucket4j_jdk17-lettuce)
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

Com `throttle.plan-source: auto` (padrão):
1. Se `throttle.http-plan.base-url` estiver configurada → busca o plano resolvido via HTTP no `throttle-admin` com cache (`throttle.plan-cache-ttl`) e *stale-on-error* (`throttle.http-plan.stale-for`, padrão 2× TTL; timeouts `connect-timeout: 2s`, `read-timeout: 2s`, `request-timeout: 3s`). A autenticação fica nos interceptors/headers do `RestClient.Builder` da aplicação (clonado sem mutar o builder original).
2. Senão, se `throttle-admin` e um `DataSource` estiverem presentes → lê direto via JDBC, sem passar por HTTP. O schema precisa existir antes (ver *Schema do catálogo JDBC*).
3. Senão → lê `throttle.plans` e `throttle.tenants` do YAML (`properties`).

#### Schema do catálogo JDBC

O `throttle-admin` traz as migrações Flyway em `db/throttle/h2` e `db/throttle/postgresql` (tabelas `throttle_*`, versão `V202611270001`). Elas não rodam sozinhas: adicione `spring-boot-starter-flyway` (e `flyway-database-postgresql` no PostgreSQL) e aponte o Flyway para o diretório do seu banco, junto com as migrações da aplicação:

```yaml
spring.flyway.locations: classpath:db/migration,classpath:db/throttle/postgresql
```

Cuidados:
- Use **um** diretório de vendor por vez; apontar para `classpath:db/throttle` carrega h2 e postgresql juntos (versão duplicada).
- A versão `202611270001` entra no mesmo histórico da aplicação e vira a maior. Se as migrações da aplicação são sequenciais (`V1..Vn`), as próximas serão rejeitadas por estarem fora de ordem. Nesse caso use um histórico próprio (um bean `Flyway` com `table("throttle_schema_history")` e `locations` do throttle) ou migrações da aplicação com versão por data.
- A demo `throttle-demo-jdbc` mostra a configuração em H2. O teste `ThrottleMigrationTest` roda as migrações de H2 e PostgreSQL (Testcontainers, ignorado sem Docker).
- Migrações antigas em `db/throttle/schema.sql` e `schema-postgres.sql` foram removidas, e as tabelas ganharam o prefixo `throttle_`: quem usava os scripts antigos precisa migrar para os novos.

No catálogo JDBC, a chave do plano é `código@versão`; `throttle.default-plan` continua sendo o código e aponta para a única versão `ACTIVE`. Tenant `SUSPENDED` recebe 403 sem consumir contador.

Em endpoints MVC/WebFlux, `@Throttled` pode omitir `policy`: a chave será derivada como
`MÉTODO /path/{}` (por exemplo, `POST /notas` ou `GET /notas/{}`). O path usa o padrão da rota,
não o valor concreto do parâmetro. Para compartilhar uma cota entre endpoints, informe uma `policy`
explícita nos métodos e use essa mesma chave no plano; chamadas via `ThrottleService` continuam
exigindo a chave explicitamente.
Em YAML, chaves derivadas precisam de colchetes para preservar espaços e caracteres da rota:
`"[POST /notas]":` e `"[GET /notas/{}]":`.

Os dois exemplos em `example/` sobem essa API (três endpoints), lendo o tenant do header `X-Tenant-Id`:
o de YAML guarda planos e tenants em `throttle.*`; o de JDBC junta `throttle-spring-boot-starter` + `throttle-admin` + H2, servindo também `/v1/throttle` e `/internal/throttle`.

### Segurança do `throttle-admin`

O `throttle-admin` **não autentica** por conta própria: a aplicação hospedeira continua dona do `SecurityFilterChain` (validação de JWT/Keycloak, handlers de 401/403 e `denyAll`), e o módulo fornece as roles (`ThrottleAdminRoles`), o mapeamento de rotas (`ThrottleAdminRoutes`) e uma trava na subida (`ThrottleAdminSecurityGuard`):

| Authority | O que libera |
|---|---|
| `throttle:policy-read` | Apenas `GET /internal/throttle/**` (para os microserviços que resolvem planos remotamente; não abre nada da gestão) |
| `throttle:read` | Leituras `GET` sob `/v1/throttle/**` |
| `throttle:write` | Criação e alteração (`POST`, `PUT`, `DELETE`) sob `/v1/throttle/**` |

```java
@Bean
SecurityFilterChain security(HttpSecurity http) throws Exception {
    return http.authorizeHttpRequests(routes -> {
        ThrottleAdminRoutes.apply(routes); // ou apply(routes, "/v1/throttle") antes do denyAll
        routes.anyRequest().denyAll();
    }).oauth2ResourceServer(...).build();
}
```

Propriedades de controle:
- `throttle.admin.enabled` (`true`): `false` desliga a API administrativa mesmo com o jar no classpath.
- `throttle.admin.base-path` (`/v1/throttle`): prefixo das rotas de gestão (passe o mesmo valor a `ThrottleAdminRoutes.apply`).
- `throttle.admin.tenants.write` (`true`): `false` omite `POST /tenants` e `PUT /tenants/{id}/status` quando outro serviço é dono do cadastro de tenants.
- `throttle.admin.allow-unsecured` (`false`): sem um `SecurityFilterChain` no contexto, a aplicação **recusa subir**. Use `true` apenas em demo local ou quando um gateway/proxy externo já autentica à frente (emite `WARNING` no log).

### Planos em uso e auditoria

Um plano que algum tenant já contratou (ou que um plano contratado herda) não aceita mais `POST/DELETE .../limits` nem
`PUT .../extends`: responde 409 (`PLAN_IN_USE`). Para mudar, `POST /plans/{id}/clone` cria a próxima versão `ACTIVE`, com os
mesmos limites e herança; quem já contratou fica na versão anterior até trocar de plano.

Toda escrita do cadastro grava em `throttle_audit` (ação, entidade, tenant, ator e um resumo) **na mesma transação** da mudança.
O ator é o `Authentication.getName()` do Spring Security, ou `unknown`; declare um bean `Supplier<String>` chamado
`throttleAdminActor` para outra origem. No PostgreSQL um gatilho recusa `UPDATE` e `DELETE`; no H2 (demo e testes) não há gatilho.
A migração é `V202612010001__audit.sql`, no mesmo diretório de vendor das demais.

### Quando a cota fica gasta (`countOn`) e quando o plano não existe

`@Throttled` cobra a taxa e a cota **antes** do handler; a unidade da cota só volta (com `throttle.usage.compensate-on-error=true`) em 5xx ou exceção.
Para um endpoint em que só uma resposta conta, `countOn` lista os status em que a cota fica gasta; em qualquer outro a unidade volta. A taxa nunca volta.

```java
@PostMapping("/documentos")
@Throttled(policy = "aceitar", rate = "10/s", quota = "100/month", countOn = {202}) // o 200 (reenvio) e as recusas 4xx não gastam
```

- **Plano inexistente:** um `PlanProvider` completa com `PlanNotFoundException` quando a fonte diz que o tenant não tem plano (o `HttpPlanProvider` faz isso com o
  404 do `/internal/throttle`). O motor recusa o tenant (`UNRESOLVED_TENANT`, 403) em vez de liberar pelo fail-open, e o `CachedPlanProvider` não devolve o último
  plano guardado. Qualquer outra falha de leitura segue o `throttle.fail-mode`.
- **Recusa no formato do serviço:** um bean `ThrottleRejectionHandler` (MVC) decide como a recusa sai; ele pode lançar a exceção do serviço (sobe do `preHandle` e o
  `@ControllerAdvice` a responde). Os cabeçalhos da recusa (`Retry-After`) já estão na resposta. O padrão é o `application/problem+json` da biblioteca.
- **Contadores de um serviço só:** `throttle.key-prefix` separa os contadores no mesmo Redis; dois serviços com a mesma política e prefixos diferentes têm os mesmos
  valores de plano e contadores próprios.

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
- **Custo**: `ThrottleService.check(policy, subject, custo, ...)` faz a cota consumir `custo` unidades (um lote de 500 itens custa 500; de 1 a 1e9). Rate e concorrência seguem contando uma requisição. O custo vem do código do serviço, nunca de header do cliente.

## Rate com Bucket4j (opcional)

Adicione `com.bucket4j:bucket4j_jdk17-lettuce` ao projeto e configure `throttle.store: redis` + `throttle.redis.rate-engine: bucket4j`.
Só o rate passa pelo Bucket4j; cota e concorrência seguem nos scripts Lua do `RedisLimitStore`.

- **Configuração na chave:** um balde distribuído do Bucket4j mantém a configuração de quando foi criado. Para
  que upgrades de plano e overrides valham, a chave do balde inclui `capacidade-reposição-período`: mudou o
  limite, nasce um balde novo (cheio) e o antigo expira.
- **Teto de segurança:** em modo soft há um segundo balde só para o excedente (capacidade e reposição = teto
  menos contratado). O caminho normal faz uma ida ao Redis; acima do contratado, duas, e os dois baldes não são
  atualizados atomicamente entre si (no Lua são).
- Versão do Bucket4j na propriedade `bucket4j.version` do pom pai (8.20.0; confirme no Maven Central).
  O artefato é `bucket4j_jdk17-lettuce` (o nome antigo `bucket4j-redis` não existe mais a partir da 8.11).

## Observabilidade

Com Micrometer: `throttle.decisions`, `throttle.quota.excess`, `throttle.store.errors`, `throttle.ceiling.usage_ratio`,
`throttle.store.latency{operation=rate|quota|concurrency}` (timer), `throttle.concurrency.active{policy,scope}`
(gauge, **por instância**), `throttle.plan.cache{cache=catalog|http,result=hit|miss|stale}` e `throttle.plan.cache.size{cache}`.
`miss` é uma ida ao backend de planos (JDBC/YAML ou HTTP); `stale` é o backend falhando e valendo a resposta antiga; quem pega
carona numa consulta em andamento conta `hit`. O cache interno de entrega do `throttle-admin` não reporta. Nunca há tag de tenant. Com o store fora, o log de erro sai no máximo uma vez a cada 30 s,
com a contagem das falhas omitidas (a métrica conta todas).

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

- `mvn verify` passa em Java 21 / Spring Boot 4.2: os 3 módulos de biblioteca (`throttle-core`, `throttle-spring-boot-starter`, `throttle-admin`) e os 2 exemplos compilam e passam nos testes.
- `LettuceBucket4jRateBackend` compila contra Bucket4j 8.20.0. É a única classe que toca a API dele; se a
  versão mudar, confira o builder (a sintaxe mudou na 8.11).
- `RedisLimitStoreTest` roda os scripts Lua contra um Redis em contêiner (ignorado sem Docker). Ainda faltam testes de contrato web servlet x reativo.

## Limitações conhecidas

- Cota só mensal (calendário, na zona `quota-zone`).
- O lease de concorrência no Redis precisa ser maior que a duração máxima de uma requisição.
- Scripts Lua enviados via `EVAL` a cada chamada (sem `EVALSHA`); otimização futura.
- Cache de planos limitado por `throttle.plan-cache-max-entries` (padrão 100000); acima disso saem as entradas vencidas e depois quaisquer (não é LRU).
- Endpoints funcionais do WebFlux (`RouterFunction`): use `ThrottleService`.
