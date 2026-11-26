-- Esquema de referência (ANSI). Adapte tipos ao seu banco e aplique com Flyway/Liquibase.
-- O catálogo de planos (free, basic, pro, enterprise, custom) continua em throttle.plans.* (YAML);
-- aqui ficam só o plano contratado por tenant e os overrides de contrato.

CREATE TABLE throttle_tenant_plan (
    tenant_id  VARCHAR(100) NOT NULL PRIMARY KEY,
    plan       VARCHAR(50)  NOT NULL,
    updated_at TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE throttle_tenant_override (
    tenant_id          VARCHAR(100)     NOT NULL,
    policy             VARCHAR(100)     NOT NULL,
    limit_type         VARCHAR(20)      NOT NULL,  -- RATE | QUOTA | CONCURRENCY
    scope              VARCHAR(20)      NOT NULL,  -- IP | USER | TENANT
    limit_value        VARCHAR(50)      NOT NULL,  -- 10/s | 200000/month | 20
    mode               VARCHAR(20)      NOT NULL DEFAULT 'BLOCK',  -- BLOCK | ALLOW_AND_METER
    burst              BIGINT,
    ceiling_multiplier DOUBLE PRECISION,
    ceiling            BIGINT,
    PRIMARY KEY (tenant_id, policy, limit_type, scope)
);
