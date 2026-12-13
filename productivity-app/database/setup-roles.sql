-- Run once per PostgreSQL cluster as a superuser (or a role with CREATEROLE).
-- The migration role owns the schema; the API role does not, so RLS applies to it.
-- Replace the passwords, or better, use your provider's IAM/secret manager.
--   psql "$ADMIN_URL" -v api_password="'...'" -f database/setup-roles.sql
CREATE ROLE app_api LOGIN NOSUPERUSER NOBYPASSRLS NOCREATEDB NOCREATEROLE PASSWORD :api_password;
