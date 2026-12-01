-- Cadastro de tenants, planos versionados, limites, contratação e customização.
-- H2 (demo e testes). Flyway: classpath:db/throttle/{vendor}.
-- PostgreSQL usa db/throttle/postgresql/V202611270001__tenants_plans_and_limits.sql:
-- os índices parciais (versão ACTIVE única por código e contratação aberta única)
-- são expressos aqui com colunas geradas equivalentes.

CREATE TABLE throttle_tenant (
    id          VARCHAR(100)             PRIMARY KEY,
    name        VARCHAR(200)             NOT NULL,
    status      VARCHAR(20)              NOT NULL DEFAULT 'ACTIVE',
    created_at  TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT ck_throttle_tenant_status CHECK (status IN ('ACTIVE', 'SUSPENDED'))
);

CREATE TABLE throttle_plan (
    id               VARCHAR(36)              PRIMARY KEY,
    code             VARCHAR(60)              NOT NULL,
    version          INT                      NOT NULL,
    name             VARCHAR(200)             NOT NULL,
    status           VARCHAR(20)              NOT NULL DEFAULT 'ACTIVE',
    extends_plan_id  VARCHAR(36),
    soft_by_default  BOOLEAN                  NOT NULL DEFAULT FALSE,
    created_at       TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_throttle_plan_code_version UNIQUE (code, version),
    CONSTRAINT ck_throttle_plan_version CHECK (version >= 1),
    CONSTRAINT ck_throttle_plan_status CHECK (status IN ('ACTIVE', 'DEPRECATED')),
    CONSTRAINT ck_throttle_plan_self_extends CHECK (extends_plan_id IS NULL OR extends_plan_id <> id),
    CONSTRAINT fk_throttle_plan_extends FOREIGN KEY (extends_plan_id) REFERENCES throttle_plan (id),
    active_code      VARCHAR(60) GENERATED ALWAYS AS (CASE WHEN status = 'ACTIVE' THEN code ELSE NULL END),
    CONSTRAINT uq_throttle_plan_active_code UNIQUE (active_code)
);

CREATE INDEX idx_throttle_plan_extends ON throttle_plan (extends_plan_id);

CREATE TABLE throttle_plan_limit (
    id                  VARCHAR(36)  PRIMARY KEY,
    plan_id             VARCHAR(36)  NOT NULL,
    policy              VARCHAR(100) NOT NULL,
    limit_type          VARCHAR(20)  NOT NULL,
    scope               VARCHAR(20)  NOT NULL,
    limit_value         VARCHAR(50)  NOT NULL,
    mode                VARCHAR(20)  NOT NULL DEFAULT 'BLOCK',
    burst               BIGINT,
    ceiling_multiplier  DOUBLE PRECISION,
    ceiling             BIGINT,
    CONSTRAINT fk_throttle_plan_limit_plan FOREIGN KEY (plan_id) REFERENCES throttle_plan (id),
    CONSTRAINT uq_throttle_plan_limit UNIQUE (plan_id, policy, limit_type, scope),
    CONSTRAINT ck_throttle_plan_limit_type CHECK (limit_type IN ('RATE', 'QUOTA', 'CONCURRENCY')),
    CONSTRAINT ck_throttle_plan_limit_scope CHECK (scope IN ('IP', 'USER', 'TENANT')),
    CONSTRAINT ck_throttle_plan_limit_mode CHECK (mode IN ('BLOCK', 'ALLOW_AND_METER'))
);

-- Um tenant tem no máximo uma contratação aberta (valid_to nulo).
-- Trocar de plano fecha a linha atual. Os overrides pendurados nela não seguem.
CREATE TABLE throttle_tenant_plan (
    id          VARCHAR(36)              PRIMARY KEY,
    tenant_id   VARCHAR(100)             NOT NULL,
    plan_id     VARCHAR(36)              NOT NULL,
    valid_from  TIMESTAMP WITH TIME ZONE NOT NULL,
    valid_to    TIMESTAMP WITH TIME ZONE,
    created_at  TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_throttle_tenant_plan_tenant FOREIGN KEY (tenant_id) REFERENCES throttle_tenant (id),
    CONSTRAINT fk_throttle_tenant_plan_plan FOREIGN KEY (plan_id) REFERENCES throttle_plan (id),
    CONSTRAINT ck_throttle_tenant_plan_range CHECK (valid_to IS NULL OR valid_to > valid_from),
    open_tenant VARCHAR(100) GENERATED ALWAYS AS (CASE WHEN valid_to IS NULL THEN tenant_id ELSE NULL END),
    CONSTRAINT uq_throttle_tenant_open_plan UNIQUE (open_tenant)
);

CREATE INDEX idx_throttle_tenant_plan_tenant_from ON throttle_tenant_plan (tenant_id, valid_from);
CREATE INDEX idx_throttle_tenant_plan_plan ON throttle_tenant_plan (plan_id);

-- Coluna nula significa "mantém o valor do limite efetivo do plano" (já com herança).
CREATE TABLE throttle_tenant_limit_override (
    id                  VARCHAR(36) PRIMARY KEY,
    tenant_plan_id      VARCHAR(36) NOT NULL,
    plan_limit_id       VARCHAR(36) NOT NULL,
    limit_value         VARCHAR(50),
    mode                VARCHAR(20),
    burst               BIGINT,
    ceiling_multiplier  DOUBLE PRECISION,
    ceiling             BIGINT,
    reason              VARCHAR(300),
    CONSTRAINT fk_throttle_override_tenant_plan FOREIGN KEY (tenant_plan_id) REFERENCES throttle_tenant_plan (id),
    CONSTRAINT fk_throttle_override_plan_limit FOREIGN KEY (plan_limit_id) REFERENCES throttle_plan_limit (id),
    CONSTRAINT uq_throttle_tenant_limit_override UNIQUE (tenant_plan_id, plan_limit_id),
    CONSTRAINT ck_throttle_override_mode CHECK (mode IS NULL OR mode IN ('BLOCK', 'ALLOW_AND_METER'))
);

CREATE INDEX idx_throttle_override_plan_limit ON throttle_tenant_limit_override (plan_limit_id);
