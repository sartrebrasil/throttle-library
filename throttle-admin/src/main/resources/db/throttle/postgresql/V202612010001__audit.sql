-- Quem mudou o quê no cadastro. Só inclusão: o gatilho recusa UPDATE e DELETE.
-- Escrita na mesma transação da mudança, então não existe mudança sem registro (nem o contrário).
CREATE TABLE throttle_audit (
    id           VARCHAR(36)              PRIMARY KEY,
    occurred_at  TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    actor        VARCHAR(200)             NOT NULL,
    action       VARCHAR(60)              NOT NULL,
    entity_type  VARCHAR(40)              NOT NULL,
    entity_id    VARCHAR(100)             NOT NULL,
    tenant_id    VARCHAR(100),
    details      TEXT
);

CREATE INDEX idx_throttle_audit_entity ON throttle_audit (entity_type, entity_id, occurred_at DESC);
CREATE INDEX idx_throttle_audit_tenant ON throttle_audit (tenant_id, occurred_at DESC) WHERE tenant_id IS NOT NULL;

CREATE FUNCTION throttle_audit_immutable() RETURNS trigger AS $$
BEGIN
    RAISE EXCEPTION 'throttle_audit é somente de inclusão';
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER throttle_audit_no_change BEFORE UPDATE OR DELETE ON throttle_audit
    FOR EACH ROW EXECUTE FUNCTION throttle_audit_immutable();
