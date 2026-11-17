#!/bin/sh
# Runs once, when the bundled PostgreSQL initializes an empty data volume (docker-entrypoint-initdb.d).
# Creates the app role from DB_APP_USER / DB_APP_PASSWORD (see deploy/db/app-role.sql).
set -eu

if [ -z "${DB_APP_USER:-}" ] || [ "$DB_APP_USER" = "$POSTGRES_USER" ]; then
    echo "10-app-role: DB_APP_USER unset or equal to POSTGRES_USER, the app uses the owner role" >&2
    exit 0
fi

psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB" \
    -v app_user="$DB_APP_USER" -v app_password="$DB_APP_PASSWORD" \
    -f /docker-entrypoint-initdb.d/app-role.sql.include
