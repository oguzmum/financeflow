-- App role (c4-container.md: Flyway migrates with the owner role, the app reads and writes with its own role).
-- The app role may read and change rows, but can't change the schema, drop tables or touch other databases.
--
-- Run once as the owner role (the one Flyway uses, POSTGRES_USER), in the FinanceFlow database:
--   psql -v app_user=financeflow_app -v app_password='…' -f app-role.sql
-- The bundled PostgreSQL does this on first start (deploy/db/init/10-app-role.sh). For an external PostgreSQL, run it
-- by hand. Safe to re-run: it updates the password and re-applies the grants.

SELECT format('CREATE ROLE %I LOGIN', :'app_user')
WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = :'app_user')
\gexec

SELECT format('ALTER ROLE %I WITH LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE PASSWORD %L', :'app_user', :'app_password')
\gexec

SELECT format('GRANT CONNECT ON DATABASE %I TO %I', current_database(), :'app_user')
\gexec
SELECT format('GRANT USAGE ON SCHEMA public TO %I', :'app_user')
\gexec

-- Tables and sequences that exist already (re-run after a migration, or restore into an existing database)
SELECT format('GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO %I', :'app_user')
\gexec
SELECT format('GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO %I', :'app_user')
\gexec
SELECT format('GRANT EXECUTE ON ALL FUNCTIONS IN SCHEMA public TO %I', :'app_user')
\gexec

-- Everything Flyway creates later as the owner role
SELECT format('ALTER DEFAULT PRIVILEGES FOR ROLE %I IN SCHEMA public GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO %I',
              current_user, :'app_user')
\gexec
SELECT format('ALTER DEFAULT PRIVILEGES FOR ROLE %I IN SCHEMA public GRANT USAGE, SELECT ON SEQUENCES TO %I',
              current_user, :'app_user')
\gexec

-- Since PostgreSQL 15 nobody but the owner may create objects in public; keep it that way explicitly
REVOKE CREATE ON SCHEMA public FROM PUBLIC;
