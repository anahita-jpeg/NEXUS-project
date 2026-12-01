#!/bin/sh
# First-start initialization for the PostgreSQL container (docker-compose.yml).
# Creates the same objects as scripts/setup-database.ps1 does on a native install:
#   role nexus_app (LOGIN only, no superuser/createdb/createrole), database nexus (PUBLIC revoked),
#   schema nexus owned by nexus_app, and nexus_app's search_path pointing at it.
# The password is passed as a psql variable (:'app_password'), so it is quoted safely and never interpolated into SQL.
# No `set` options here: a checkout from Windows is not executable, so the entrypoint SOURCES this file, and options
# would leak into its shell. The entrypoint already runs with `set -e`, and ON_ERROR_STOP makes psql fail on errors.

psql -v ON_ERROR_STOP=1 -v app_password="$NEXUS_DB_PASSWORD" --username "$POSTGRES_USER" --dbname postgres <<'SQL'
CREATE ROLE nexus_app WITH LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS
    CONNECTION LIMIT 20 PASSWORD :'app_password';
CREATE DATABASE nexus ENCODING 'UTF8' TEMPLATE template0;
REVOKE ALL ON DATABASE nexus FROM PUBLIC;
GRANT CONNECT, TEMPORARY ON DATABASE nexus TO nexus_app;
SQL

psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname nexus <<'SQL'
CREATE SCHEMA nexus AUTHORIZATION nexus_app;
REVOKE ALL ON SCHEMA public FROM PUBLIC;
ALTER ROLE nexus_app IN DATABASE nexus SET search_path = nexus;
SQL
