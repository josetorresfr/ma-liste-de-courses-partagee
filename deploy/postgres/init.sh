#!/bin/sh
# First start only: one database and one account each for the application and Keycloak.
set -eu
psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d postgres \
  -v app_password="$APP_DB_PASSWORD" -v kc_password="$KEYCLOAK_DB_PASSWORD" <<'SQL'
CREATE ROLE listecourses LOGIN PASSWORD :'app_password';
CREATE ROLE keycloak LOGIN PASSWORD :'kc_password';
CREATE DATABASE listecourses OWNER listecourses;
CREATE DATABASE keycloak OWNER keycloak;
REVOKE CONNECT ON DATABASE listecourses FROM PUBLIC;
REVOKE CONNECT ON DATABASE keycloak FROM PUBLIC;
SQL
