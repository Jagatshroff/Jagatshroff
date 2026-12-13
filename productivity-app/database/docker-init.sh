#!/bin/sh
# Runs once, when the local Docker database volume is first created.
# Creates the non-owner API role so row-level security applies to the API.
set -eu
psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB" \
  -v api_password="'$APP_API_PASSWORD'" -f /docker-entrypoint-initdb.d/setup-roles.sql.in
