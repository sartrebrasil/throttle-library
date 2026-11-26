INSERT INTO throttle_tenant_plan (tenant_id, plan) VALUES
    ('acme', 'free'),
    ('beta', 'basic'),
    ('globex', 'enterprise'),
    ('umbrella', 'custom');

INSERT INTO throttle_tenant_override
    (tenant_id, policy, limit_type, scope, limit_value, mode, ceiling)
VALUES
    ('umbrella', 'emitir-nota', 'QUOTA', 'TENANT', '2/month', 'ALLOW_AND_METER', 4);
