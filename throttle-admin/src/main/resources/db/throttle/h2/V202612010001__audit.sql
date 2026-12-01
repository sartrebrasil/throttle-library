-- Quem mudou o quê no cadastro, escrito na mesma transação da mudança.
-- No PostgreSQL um gatilho recusa UPDATE e DELETE; o H2 (demo e testes) não tem esse gatilho.
CREATE TABLE throttle_audit (
    id           VARCHAR(36)              PRIMARY KEY,
    occurred_at  TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    actor        VARCHAR(200)             NOT NULL,
    action       VARCHAR(60)              NOT NULL,
    entity_type  VARCHAR(40)              NOT NULL,
    entity_id    VARCHAR(100)             NOT NULL,
    tenant_id    VARCHAR(100),
    details      VARCHAR(2000)
);

CREATE INDEX idx_throttle_audit_entity ON throttle_audit (entity_type, entity_id, occurred_at DESC);
CREATE INDEX idx_throttle_audit_tenant ON throttle_audit (tenant_id, occurred_at DESC);
