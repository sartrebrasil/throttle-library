# Starter Spring Boot de Rate Limit, Cota e Concorrência por Plano — Documento de Design

Versão: 0.1 (rascunho aprovado em conversa) · Data: 24/11/2026

## 1. Objetivo e escopo

Biblioteca Java (Maven) com starter Spring Boot autoconfigurável que aplica **rate limit, cota e controle de concorrência** em endpoints, com limites definidos por **planos assináveis por tenant**.

**Requisitos centrais**

- Funciona em aplicações **Spring MVC (servlet)** e **Spring WebFlux**.
- Endpoints/controllers são anotados com **valores default**; quando existe plano para o tenant, os valores do plano **sobrescrevem** os da anotação.
- Limites por **IP**, **usuário** (obtido do token), **tenant**; tipos **rate**, **cota** e **concorrência**.
- Planos: `free`, `basic`, `pro`, `enterprise` e `custom` (parte do `enterprise`), com herança e override por tenant.
- No plano `custom` é possível **exceder os limites contratados**, com **contabilização do excedente**.
- Não há gateway central: o starter roda dentro de cada serviço de acesso externo. Serviços internos não medem nem limitam.

**Fora do escopo desta versão**

- Cobrança (billing) em si: fica para a segunda fase, consumindo os eventos de uso emitidos pela biblioteca.
- Endpoints WebFlux funcionais (`RouterFunction`): usar a API programática (seção 8.4).

## 2. Glossário

| Termo | Significado |
|---|---|
| Política (`policy`) | Chave de um conjunto de limites. Pode ser explícita (`emitir-nota`) ou, em endpoints HTTP, derivada como `MÉTODO /path/{}`. |
| Limite (`limit`) | Combinação de tipo + escopo + valor + modo. |
| Tipo | `RATE`, `QUOTA`, `CONCURRENCY`. |
| Escopo | `IP`, `USER`, `TENANT`. |
| Modo | `BLOCK` (estourou, responde 429) ou `ALLOW_AND_METER` (estourou, deixa passar e contabiliza). |
| Teto de segurança | Limite rígido acima do contratado que bloqueia mesmo em `ALLOW_AND_METER`. |

## 3. Módulos

| Módulo | Responsabilidade | Depende de |
|---|---|---|
| `throttle-core` | Modelos, resolução de limites, avaliação, SPIs. Sem Spring. API assíncrona (`CompletionStage`) com wrapper síncrono. | — |
| `throttle-store-memory` | `LimitStore` em memória (testes e instância única). | core |
| `throttle-store-redis` | `LimitStore` com Lettuce assíncrono e scripts Lua atômicos (token bucket próprio, cota e concorrência). | core |
| `throttle-store-bucket4j` | `LimitStore` alternativo (opcional): rate via Bucket4j + Lettuce; cota e concorrência delegadas ao `throttle-store-redis`. | core |
| `throttle-plans-jdbc` | Catálogo JDBC de tenants, planos, limites, contratação e overrides; o cache fica no `CachingPlanProvider` do core. | core |
| `throttle-web-servlet` | `HandlerInterceptor` para MVC. | core, spring-webmvc |
| `throttle-web-reactive` | `WebFilter` para WebFlux. | core, spring-webflux |
| `throttle-spring-boot-autoconfigure` | Autoconfiguração e `@ConfigurationProperties`. | todos (opcionais) |
| `throttle-spring-boot-starter` | Apenas dependências. | autoconfigure |

Regras: dependências web e de store são `optional` no autoconfigure; cada bean usa `@ConditionalOnMissingBean` para o projeto poder substituí-lo; os adaptadores usam `@ConditionalOnWebApplication(type = SERVLET | REACTIVE)`.

## 4. Modelo de limites

Cada limite é identificado por `(tipo, escopo)` dentro de uma política.

| | IP | USER | TENANT |
|---|---|---|---|
| **RATE** (token bucket, ex.: `10/s`) | ✔ | ✔ | ✔ |
| **QUOTA** (acumulado no período, ex.: `5000/month`) | ✔ | ✔ | ✔ |
| **CONCURRENCY** (simultâneas, ex.: `20`) | ✔ | ✔ | ✔ |

Formato de valor: `<quantidade>/<unidade>` com unidades `s`, `m`, `h`, `d`, `month`. Rate aceita `burst` opcional. Concorrência é um inteiro.

Cota: período de calendário (mês) na zona configurada (`throttle.quota-zone`); contador reinicia na virada.

## 5. Planos, herança e override

### 5.1 Schema YAML

```yaml
throttle:
  plans:
    free:
      policies:
        emitir-nota:
          limits:
            - { type: RATE,        scope: TENANT, value: 1/s,         mode: BLOCK }
            - { type: QUOTA,       scope: TENANT, value: 100/month,   mode: BLOCK }
            - { type: CONCURRENCY, scope: TENANT, value: 2,           mode: BLOCK }
    basic:
      extends: free
      policies:
        emitir-nota:
          limits:
            - { type: RATE,  scope: TENANT, value: 5/s }
            - { type: QUOTA, scope: TENANT, value: 5000/month }
    pro:
      extends: basic
      policies: { ... }
    enterprise:
      extends: pro
      policies: { ... }
    custom:
      extends: enterprise
      soft-by-default: true   # limites herdados passam a ALLOW_AND_METER

  tenants:                    # usado apenas pelo PlanProvider YAML
    tenant-123:
      plan: custom
      overrides:
        emitir-nota:
          - { type: QUOTA, scope: TENANT, value: 200000/month, mode: ALLOW_AND_METER }
```

### 5.2 Regras de herança

- `extends` forma uma cadeia; ciclos são rejeitados na inicialização.
- Na mesclagem, um limite filho **substitui** o do pai com a mesma chave `(política, tipo, escopo)` e **herda** os demais.
- `custom` só muda o modo dos limites herdados; os valores do tenant vêm de `overrides`.

### 5.3 Precedência de valores (do mais forte ao mais fraco)

1. Override do tenant para a política
2. Plano do tenant (já com herança resolvida)
3. Default da anotação `@Throttled`
4. Default global em `throttle.defaults.*`

Sem plano resolvido, a anotação vale sozinha. Quando o tenant não pode ser resolvido, aplica-se `throttle.unresolved-tenant` (`deny`, `default-plan` ou `skip`).

## 6. Anotação

```java
@Target({ElementType.METHOD, ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
public @interface Throttled {
    String policy() default "";              // vazio em HTTP: MÉTODO /path/{}
    String rate() default "";                // "10/s"
    String quota() default "";               // "5000/month"
    int concurrency() default -1;            // -1 = não definido
    Scope[] scopes() default {Scope.TENANT}; // escopos dos atalhos acima
    Limit[] limits() default {};             // forma detalhada, escopo por limite
}

public @interface Limit {
    LimitType type();
    Scope scope();
    String value();
    Mode mode() default Mode.BLOCK;
}
```

Os atalhos `rate/quota/concurrency` valem para todos os `scopes` declarados. Para escopos diferentes por tipo, usar `limits`. A anotação em classe vale para todos os métodos; a do método tem precedência.

Em MVC/WebFlux, quando `policy` está vazia, a chave é derivada do verbo HTTP e do padrão da rota:
`POST /notas`, `GET /notas` e `GET /notas/{}` são chaves diferentes. O valor concreto de uma
variável não entra na chave. Uma anotação sem `policy` precisa corresponder a um único verbo e
path; para compartilhar uma cota entre endpoints, informe uma `policy` explícita nos métodos.
Em YAML, as chaves derivadas devem usar colchetes, por exemplo `"[POST /notas]":` e
`"[GET /notas/{}]":`, para que o binding preserve espaços, barras e chaves.

## 7. SPIs (pontos de extensão)

```java
public interface PlanProvider {
    CompletionStage<ResolvedPlan> resolve(TenantId tenant);   // leitura via cache, nunca bloqueante
}

public interface TenantResolver {
    CompletionStage<Optional<TenantId>> resolve(ThrottleRequest request);
}
public interface UserResolver {
    Optional<UserId> resolve(ThrottleRequest request);
}
public interface ClientIpResolver {
    String resolve(ThrottleRequest request);                   // X-Forwarded-For + proxies confiáveis
}

public interface LimitStore {
    CompletionStage<RateResult>  tryConsumeRate(LimitKey key, RateSpec spec, Mode mode, Ceiling ceiling);
    CompletionStage<QuotaResult> consumeQuota(LimitKey key, QuotaSpec spec, Mode mode, Ceiling ceiling, long units);
    CompletionStage<Optional<Permit>> acquire(LimitKey key, int max, Duration lease, Mode mode, Ceiling ceiling);
    CompletionStage<Void> release(Permit permit);
    CompletionStage<Void> compensateQuota(LimitKey key, long units);
}

public interface UsageRecorder {
    CompletionStage<Void> record(UsageEvent event);            // assíncrono, não bloqueia a requisição
}
```

`ThrottleRequest` é a abstração neutra (método, path, IP remoto, headers, claims do principal) que cada adaptador web preenche. Implementações padrão: `TenantResolver` e `UserResolver` por claim configurável (`throttle.identity.*`); um `TenantResolver` baseado em tabela `tenant_client` (client do provedor → tenant) pode ser fornecido como módulo opcional.

## 8. Fluxo de avaliação

### 8.1 Ordem

1. Resolver tenant, usuário e IP (conforme os escopos usados).
2. Resolver os limites efetivos da política (seção 5.3).
3. Avaliar, nesta ordem: **concorrência → rate → cota**.
4. Se qualquer limite `BLOCK` (ou o teto de segurança) rejeitar, liberar o que já foi adquirido (permits de concorrência) e responder 429.
5. Executar o handler.
6. Ao terminar (sucesso, erro ou cancelamento), liberar os permits de concorrência.

### 8.2 Adaptador servlet

- `HandlerInterceptor.preHandle` lê `@Throttled` do `HandlerMethod` (metadados em cache) e avalia chamando `.toCompletableFuture().join()`.
- `afterCompletion` libera os permits.
- Requisições assíncronas (`DeferredResult`, `Callable`): implementar `AsyncHandlerInterceptor`; marcar o request com atributo para **não reavaliar** no re-dispatch assíncrono, e liberar apenas em `afterCompletion` final.
- Registrar o interceptor após a autenticação para os escopos `USER`/`TENANT` estarem disponíveis.

### 8.3 Adaptador reativo

- `WebFilter` ordenado **depois** do filtro de autenticação do Spring Security.
- Resolve o handler com `RequestMappingHandlerMapping.getHandler(exchange)`, lê `@Throttled` (cache por `HandlerMethod`) e avalia sem bloquear.
- `chain.filter(exchange).doFinally(signal -> release(...))` para liberar permits em sucesso, erro e cancelamento.
- Nenhuma chamada bloqueante no event loop: `PlanProvider` só lê cache; recarga roda em `boundedElastic`.

### 8.4 API programática

```java
ThrottleService throttle;
throttle.check("emitir-nota", context);        // CompletionStage<Decision>
throttle.<T>guard("emitir-nota", context, () -> operacao());  // adquire, executa, libera
```

Serve para consumidores de fila e endpoints funcionais.

## 9. Armazenamento (Redis)

Chaves: `throttle:{tipo}:{politica}:{escopo}:{id}[:{periodo}]`, ex.: `throttle:quota:emitir-nota:TENANT:t123:2026-11`.

| Tipo | Implementação |
|---|---|
| RATE | Script Lua com dois baldes (principal e teto de segurança), usando o relógio do Redis (`TIME`); capacidade e refill vêm do spec resolvido. Bucket4j pode ser plugado depois como outro `LimitStore`. |
| QUOTA | Script Lua atômico: em `BLOCK`, incrementa só se estiver abaixo do limite; em `ALLOW_AND_METER`, sempre incrementa e devolve `excesso = max(0, novo - limite)` da chamada. TTL até o fim do período + margem. |
| CONCURRENCY | ZSET de leases (`score` = expiração): Lua remove expirados, compara `ZCARD` ao máximo e faz `ZADD`. `release` faz `ZREM`. Instância que cai não vaza vaga: o lease expira (`throttle.concurrency-lease`, default 60s). |

Mudança de valor de plano em tempo de execução vale a partir da próxima avaliação (o spec é lido a cada chamada, via cache de planos).

**Motor alternativo para o rate (Bucket4j).** Com `throttle.redis.rate-engine=bucket4j`, o rate passa pelo
`Bucket4jLimitStore`, um decorador que delega cota e concorrência ao store Lua. Dois cuidados de desenho:
(1) o balde distribuído do Bucket4j guarda a configuração do momento da criação, então a chave do balde inclui
`capacidade-reposição-período` e uma mudança de plano cria um balde novo; (2) o teto de segurança vira um segundo
balde só de excedente (capacidade e reposição = teto menos contratado), com uma ida ao Redis no caminho normal e
duas acima do contratado, sem atomicidade entre os dois baldes. O padrão continua sendo o script Lua.

## 10. Excedente e contabilização

### 10.1 Regras

- `ALLOW_AND_METER` deixa a requisição passar e registra o excedente.
- **Somente a cota (`QUOTA`) gera evento de uso cobrável.** Rate e concorrência em modo soft geram apenas métricas.
- **Teto de segurança:** para limites soft, o `Ceiling` bloqueia com 429 mesmo no `custom`. Evita que loop de cliente derrube o serviço e gere cobrança absurda. O multiplicador é **por tipo de limite** (`throttle.hard-ceiling.*`), porque cada tipo protege algo diferente:
  - `quota` (padrão 2.0): limita a exposição financeira sem bloquear picos legítimos do mês.
  - `rate` (padrão 2.0): protege o serviço de loops e bugs do cliente, tolerando rajadas curtas.
  - `concurrency` (padrão 1.5): consome recursos reais (threads, conexões, memória); deve respeitar a capacidade da instância.
- **Valor absoluto por tenant:** o override do tenant pode trocar o multiplicador por um teto absoluto (`ceiling: 300000` no limite) ou por outro multiplicador (`ceiling-multiplier: 1.2`). Um multiplicador baixo como 1.2 só se justifica quando é regra comercial explícita do contrato (tolerância de 20%), e então deve ser configurado no plano, não como padrão global.
- **Alerta preventivo:** ao passar de 80% do teto, a biblioteca emite métrica e log de aviso (seção 15), para o time comercial agir antes do bloqueio.
- A resposta segue 200 e inclui o header `X-Throttle-Overage: true` quando houve excedente.

### 10.2 Contrato do evento de uso

```json
{
  "eventId": "uuid",
  "eventType": "QUOTA_EXCEEDED",
  "tenantId": "t123",
  "clientId": "cliente-abc",
  "userId": "u456",
  "policy": "emitir-nota",
  "limitType": "QUOTA",
  "scope": "TENANT",
  "period": "2026-11",
  "contracted": 5000,
  "observed": 5001,
  "excessUnits": 1,
  "occurredAt": "2026-11-24T18:30:00Z",
  "correlationId": "trace-id",
  "compensates": null
}
```

- `eventType`: `QUOTA_EXCEEDED`, `COMPENSATION`, `DOCUMENT_PROCESSED` (seção 11).
- **Compensação:** quando habilitada (`throttle.usage.compensate-on-error`), uma requisição que falha após contabilizada decrementa a cota (`compensateQuota`) e emite um evento `COMPENSATION` com `compensates` apontando para o `eventId` original.
- O `UsageRecorder` é assíncrono; a implementação pode usar a biblioteca outbox para garantir entrega ao consumidor de billing.

## 11. Medição programática (documentos processados)

Recurso separado, **sem bloqueio**, para registrar consumo durante processamento (ex.: consumidores de tópicos/filas), só para medir e cobrar depois:

```java
usageMeter.record(UsageRecord.of(tenantId, "documentos-processados", 1).correlationId(id));
```

Emite `UsageEvent` com `eventType = DOCUMENT_PROCESSED`, pelo mesmo `UsageRecorder`. Não consulta limites.

## 12. Resposta HTTP

- 429 com `Retry-After` (segundos) e corpo `application/problem+json`:

```json
{ "type": "urn:throttle:limit-exceeded", "title": "Too Many Requests", "status": 429,
  "policy": "emitir-nota", "limitType": "RATE", "scope": "TENANT", "reason": "LIMIT" }
```

- `reason`: `LIMIT` ou `HARD_CEILING`.
- Headers informativos: `X-RateLimit-Limit`, `X-RateLimit-Remaining`, `X-RateLimit-Reset` (do limite mais restritivo avaliado) e `X-Quota-Remaining` quando houver cota.
- Falha do store com `fail-mode=closed`: 503.

## 13. Configuração (`throttle.*`)

```yaml
throttle:
  enabled: true
  store: redis                 # memory | redis
  fail-mode: open              # open | closed (quando o store está indisponível)
  quota-zone: America/Sao_Paulo
  unresolved-tenant: deny      # deny | default-plan | skip
  default-plan: free
  plan-cache-ttl: 60s
  concurrency-lease: 60s
  hard-ceiling:                # multiplicador do teto de segurança por tipo (seção 10.1)
    quota: 2.0
    rate: 2.0
    concurrency: 1.5
    warn-at: 0.8               # emite aviso ao atingir 80% do teto
  identity:
    tenant-claim: tenant_id
    user-claim: sub
  ip:
    header: X-Forwarded-For
    trusted-proxies: []
  usage:
    enabled: true
    compensate-on-error: false
  defaults: {}                 # defaults globais por política
  plans: {}                    # seção 5.1
```

## 14. Resiliência

- `fail-mode=open`: indisponibilidade do Redis libera a requisição, com log e métrica `throttle.store.errors`.
- `fail-mode=closed`: bloqueia com 503.
- Timeouts curtos e configuráveis nas chamadas ao store; falha de `UsageRecorder` nunca derruba a requisição (log + métrica + retry do recorder).

## 15. Observabilidade (Micrometer)

- `throttle.decisions{policy,limitType,scope,outcome}` — `allowed`, `blocked`, `soft_exceeded`, `ceiling_blocked`.
- `throttle.quota.excess{policy,scope}` — unidades excedentes.
- `throttle.concurrency.active{policy,scope}`.
- `throttle.ceiling.usage_ratio{policy,limitType,scope}` — proporção já usada do teto de segurança; ao cruzar `warn-at` (padrão 0.8) também gera log de aviso, uma vez por tenant/política/período.
- `throttle.store.errors`, `throttle.store.latency`.
- Log estruturado a cada bloqueio, com tenant, política e tipo de limite (sem dados sensíveis).

## 16. Estratégia de testes

- **Testes de contrato** do `LimitStore`, executados contra memory e Redis (Testcontainers).
- **Testes de contrato web** comuns: a mesma suíte roda contra o adaptador servlet e o reativo (anotação, precedência, 429, headers, liberação de concorrência em erro/cancelamento).
- Concorrência: N threads/requisições simultâneas disputando permits e cota; verificar que nunca se ultrapassa em `BLOCK`.
- Herança de planos: cadeia, ciclos, override, `custom`.
- Teto de segurança e compensação de excedente.

## 17. Fases e critérios de aceite

| Fase | Entrega | Critério de aceite |
|---|---|---|
| 1 | `core`, anotação, rate in-memory, adaptador servlet | Endpoint anotado devolve 429 ao exceder; precedência anotação > default global funciona. |
| 2 | Adaptador reativo, store Redis (rate, cota, concorrência) | Mesma suíte de contrato web passa em servlet e reativo; concorrência não vaza após cancelamento e queda de instância. |
| 3 | Planos com herança, `PlanProvider` YAML e JDBC, cache, override por tenant | Valor do plano sobrescreve a anotação; troca de plano reflete após TTL do cache; ciclos de herança rejeitados. |
| 4 | `ALLOW_AND_METER`, `UsageRecorder`, compensação, teto de segurança, `UsageMeter` | Tenant `custom` excede a cota, passa com 200, gera `QUOTA_EXCEEDED`; ao atingir o teto recebe 429 `HARD_CEILING`. |
| 5 | Métricas, documentação e exemplos | Painéis de métricas montáveis; README com exemplos MVC e WebFlux. |

## 18. Premissas e pontos em aberto

1. **Excedente só cobra cota.** Rate e concorrência em modo soft geram apenas métrica. Confirmar com o contrato.
2. **Claim do client no provedor de identidade próprio** ainda não definida; impacta o `TenantResolver` baseado em `tenant_client`.
3. **Multiplicadores do teto de segurança** por tipo (quota 2.0, rate 2.0, concurrency 1.5) são defaults provisórios. Revisar o de concorrência contra a capacidade real das instâncias e definir se algum plano terá multiplicador próprio (ex.: 1.2 como regra contratual).
4. Compensação de excedente em erro: decidir se habilitada por padrão (hoje `false`).
5. Granularidade do período da cota: hoje só mensal de calendário; definir se haverá outros períodos (dia, semana) em versões futuras.
