CREATE EXTENSION IF NOT EXISTS pgcrypto;

INSERT INTO users (id, email, password_hash, first_name, last_name, status, email_verified_at)
SELECT
    ('e51f0000-0001-4000-8000-' || lpad(to_hex(i), 12, '0'))::uuid,
    format('bench-%s@bench.invalid', lpad(i::text, 2, '0')),
    crypt(:'bench_password', gen_salt('bf', 12)),
    'Bench',
    lpad(i::text, 2, '0'),
    'ACTIVE',
    now()
FROM generate_series(1, 25) AS i
ON CONFLICT (lower(email::text)) DO UPDATE SET
    password_hash = EXCLUDED.password_hash,
    status = 'ACTIVE',
    email_verified_at = COALESCE(users.email_verified_at, EXCLUDED.email_verified_at);

INSERT INTO users (id, email, password_hash, first_name, last_name, status, email_verified_at)
VALUES (
    'e51f0000-0001-4000-8000-000000000099'::uuid,
    'bench-admin@bench.invalid',
    crypt(:'bench_password', gen_salt('bf', 12)),
    'Bench',
    'Admin',
    'ACTIVE',
    now()
)
ON CONFLICT (lower(email::text)) DO UPDATE SET
    password_hash = EXCLUDED.password_hash,
    status = 'ACTIVE',
    email_verified_at = COALESCE(users.email_verified_at, EXCLUDED.email_verified_at);

INSERT INTO user_roles (user_id, role_id)
SELECT id, 1
FROM users
WHERE email LIKE 'bench-%@bench.invalid'
  AND email <> 'bench-admin@bench.invalid'
ON CONFLICT DO NOTHING;

INSERT INTO user_roles (user_id, role_id)
SELECT u.id, r.id
FROM users u
JOIN roles r ON r.code = 'SYSTEM_ADMIN'
WHERE lower(u.email) = 'bench-admin@bench.invalid'
ON CONFLICT DO NOTHING;
