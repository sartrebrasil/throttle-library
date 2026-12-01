INSERT INTO throttle_tenant (id, name) VALUES
    ('acme', 'Acme'),
    ('beta', 'Beta'),
    ('globex', 'Globex'),
    ('umbrella', 'Umbrella');

INSERT INTO throttle_plan (id, code, version, name, extends_plan_id, soft_by_default) VALUES
    ('p-free', 'free', 1, 'Free', NULL, FALSE);
INSERT INTO throttle_plan (id, code, version, name, extends_plan_id, soft_by_default) VALUES
    ('p-basic', 'basic', 1, 'Basic', 'p-free', FALSE);
INSERT INTO throttle_plan (id, code, version, name, extends_plan_id, soft_by_default) VALUES
    ('p-enterprise', 'enterprise', 1, 'Enterprise', 'p-basic', FALSE);
INSERT INTO throttle_plan (id, code, version, name, extends_plan_id, soft_by_default) VALUES
    ('p-custom', 'custom', 1, 'Custom', 'p-enterprise', TRUE);

INSERT INTO throttle_plan_limit (id, plan_id, policy, limit_type, scope, limit_value, mode) VALUES
    ('l-free-rate', 'p-free', 'POST /notas', 'RATE', 'TENANT', '30/s', 'BLOCK'),
    ('l-free-quota', 'p-free', 'POST /notas', 'QUOTA', 'TENANT', '2/month', 'BLOCK'),
    ('l-free-conc', 'p-free', 'POST /notas', 'CONCURRENCY', 'TENANT', '2', 'BLOCK'),
    ('l-free-list', 'p-free', 'GET /notas', 'RATE', 'TENANT', '5/s', 'BLOCK'),
    ('l-free-get', 'p-free', 'GET /notas/{}', 'RATE', 'TENANT', '10/s', 'BLOCK');
INSERT INTO throttle_plan_limit (id, plan_id, policy, limit_type, scope, limit_value, mode, burst) VALUES
    ('l-free-list-ip', 'p-free', 'GET /notas', 'RATE', 'IP', '8/s', 'BLOCK', 12);

INSERT INTO throttle_plan_limit (id, plan_id, policy, limit_type, scope, limit_value, mode) VALUES
    ('l-basic-rate', 'p-basic', 'POST /notas', 'RATE', 'TENANT', '30/s', 'BLOCK'),
    ('l-basic-quota', 'p-basic', 'POST /notas', 'QUOTA', 'TENANT', '20/month', 'BLOCK');

INSERT INTO throttle_plan_limit (id, plan_id, policy, limit_type, scope, limit_value, mode) VALUES
    ('l-ent-rate', 'p-enterprise', 'POST /notas', 'RATE', 'TENANT', '100/s', 'BLOCK'),
    ('l-ent-quota', 'p-enterprise', 'POST /notas', 'QUOTA', 'TENANT', '1000/month', 'BLOCK'),
    ('l-ent-conc', 'p-enterprise', 'POST /notas', 'CONCURRENCY', 'TENANT', '20', 'BLOCK');

INSERT INTO throttle_tenant_plan (id, tenant_id, plan_id, valid_from) VALUES
    ('tp-acme', 'acme', 'p-free', CURRENT_TIMESTAMP),
    ('tp-beta', 'beta', 'p-basic', CURRENT_TIMESTAMP),
    ('tp-globex', 'globex', 'p-enterprise', CURRENT_TIMESTAMP),
    ('tp-umbrella', 'umbrella', 'p-custom', CURRENT_TIMESTAMP);

INSERT INTO throttle_tenant_limit_override (id, tenant_plan_id, plan_limit_id, limit_value, mode, ceiling, reason) VALUES
    ('o-umbrella', 'tp-umbrella', 'l-ent-quota', '2/month', 'ALLOW_AND_METER', 4, 'contrato custom');
