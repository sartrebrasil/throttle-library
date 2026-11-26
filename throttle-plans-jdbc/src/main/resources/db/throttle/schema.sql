-- Cadastro de tenants, planos versionados, limites, contratação e customização.
-- O catálogo deixa de viver no YAML quando throttle.tenant-source=jdbc.
-- Script do H2 (demo e testes). PostgreSQL usa schema-postgres.sql:
-- o índice parcial de contratação aberta não existe no H2.

CREATE TABLE tenant (
    id          VARCHAR(100) PRIMARY KEY,
    name        VARCHAR(200) NOT NULL,
    status      VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE',
    created_at  TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT ck_tenant_status CHECK (status IN ('ACTIVE', 'SUSPENDED'))
);

CREATE TABLE plan (
    id               VARCHAR(36)  PRIMARY KEY,
    code             VARCHAR(60)  NOT NULL,
    version          INT          NOT NULL,
    name             VARCHAR(200) NOT NULL,
    status           VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE',
    extends_plan_id  VARCHAR(36),
    soft_by_default  BOOLEAN      NOT NULL DEFAULT FALSE,
    created_at       TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_plan_code_version UNIQUE (code, version),
    CONSTRAINT ck_plan_status CHECK (status IN ('ACTIVE', 'DEPRECATED')),
    CONSTRAINT fk_plan_extends FOREIGN KEY (extends_plan_id) REFERENCES plan (id)
);

CREATE TABLE plan_limit (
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
    CONSTRAINT fk_plan_limit_plan FOREIGN KEY (plan_id) REFERENCES plan (id),
    CONSTRAINT uq_plan_limit UNIQUE (plan_id, policy, limit_type, scope),
    CONSTRAINT ck_plan_limit_type CHECK (limit_type IN ('RATE', 'QUOTA', 'CONCURRENCY')),
    CONSTRAINT ck_plan_limit_scope CHECK (scope IN ('IP', 'USER', 'TENANT')),
    CONSTRAINT ck_plan_limit_mode CHECK (mode IN ('BLOCK', 'ALLOW_AND_METER'))
);

-- Um tenant tem no máximo uma contratação aberta (valid_to nulo).
-- Trocar de plano fecha a linha atual. Os overrides pendurados nela não seguem.
CREATE TABLE tenant_plan (
    id          VARCHAR(36)  PRIMARY KEY,
    tenant_id   VARCHAR(100) NOT NULL,
    plan_id     VARCHAR(36)  NOT NULL,
    valid_from  TIMESTAMP    NOT NULL,
    valid_to    TIMESTAMP,
    created_at  TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_tenant_plan_tenant FOREIGN KEY (tenant_id) REFERENCES tenant (id),
    CONSTRAINT fk_tenant_plan_plan FOREIGN KEY (plan_id) REFERENCES plan (id),
    CONSTRAINT ck_tenant_plan_range CHECK (valid_to IS NULL OR valid_to > valid_from),
    open_tenant VARCHAR(100) GENERATED ALWAYS AS (CASE WHEN valid_to IS NULL THEN tenant_id ELSE NULL END),
    CONSTRAINT uq_tenant_open_plan UNIQUE (open_tenant)
);

-- Coluna nula significa "mantém o valor do limite efetivo do plano" (já com herança).
CREATE TABLE tenant_limit_override (
    id                  VARCHAR(36) PRIMARY KEY,
    tenant_plan_id      VARCHAR(36) NOT NULL,
    plan_limit_id       VARCHAR(36) NOT NULL,
    limit_value         VARCHAR(50),
    mode                VARCHAR(20),
    burst               BIGINT,
    ceiling_multiplier  DOUBLE PRECISION,
    ceiling             BIGINT,
    reason              VARCHAR(300),
    CONSTRAINT fk_override_tenant_plan FOREIGN KEY (tenant_plan_id) REFERENCES tenant_plan (id),
    CONSTRAINT fk_override_plan_limit FOREIGN KEY (plan_limit_id) REFERENCES plan_limit (id),
    CONSTRAINT uq_tenant_limit_override UNIQUE (tenant_plan_id, plan_limit_id),
    CONSTRAINT ck_override_mode CHECK (mode IS NULL OR mode IN ('BLOCK', 'ALLOW_AND_METER'))
);
