-- TEST-008: benchmark accounts, for the isolated perf database only (run.sh pipes this into the perf postgres).
-- Expects the psql variables customer_count, customer_password and admin_password (set by run.sh on stdin,
-- never stored in a file). Each password is hashed once with bcrypt (cost 10, as Spring Security's default)
-- in the {bcrypt} format the application reads. pgcrypto is installed only for the hashing and dropped again.
\set ON_ERROR_STOP on
SET search_path = flashforge, public;

CREATE EXTENSION IF NOT EXISTS pgcrypto WITH SCHEMA public;

INSERT INTO users (id, email, password_hash, display_name, role)
SELECT gen_random_uuid(),
       format('perf-customer-%s@flashforge.local', lpad(i::text, 5, '0')),
       h.password_hash,
       format('Perf Customer %s', i),
       'CUSTOMER'
  FROM generate_series(1, :customer_count) AS i
 CROSS JOIN (SELECT '{bcrypt}' || public.crypt(:'customer_password', public.gen_salt('bf', 10)) AS password_hash) h;

INSERT INTO users (id, email, password_hash, display_name, role)
VALUES (gen_random_uuid(), 'perf-admin@flashforge.local',
        '{bcrypt}' || public.crypt(:'admin_password', public.gen_salt('bf', 10)), 'Perf Admin', 'ADMIN');

DROP EXTENSION pgcrypto;

SELECT role, count(*) AS accounts FROM users GROUP BY role ORDER BY role;
