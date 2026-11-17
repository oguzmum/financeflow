#!/bin/sh
# shellcheck shell=busybox source-path=SCRIPTDIR
# Restores a dump into the LIVE database (runbook: docs/operations/runbook.md › Restore).
#
#   restore.sh <dump file> [--replace]
#
# - Verifies the .sha256 next to the dump, if there is one.
# - Refuses a database that already has tables, unless --replace: then the public schema is dropped first.
#   Stop the app before (docker compose stop app), so nothing writes meanwhile.
# - Afterwards compares the restored database with the .expected values taken when the dump was made.
. "$(dirname "$0")/lib.sh"

dump="${1:-}"
mode="${2:-}"
if [ -z "$dump" ] || [ ! -f "$dump" ]; then
    echo "usage: restore.sh <dump file> [--replace]   (file not found: ${dump:-none})" >&2
    exit 2
fi

if [ -f "$dump.sha256" ]; then
    want="$(cut -d' ' -f1 "$dump.sha256")"
    have="$(sha256sum "$dump" | cut -d' ' -f1)"
    [ "$want" = "$have" ] || {
        log "checksum mismatch: $dump is damaged"
        exit 1
    }
    log "checksum ok"
else
    log "no $dump.sha256 next to the dump: checksum not verified"
fi

pg_isready -q -t 30 || {
    log "database $PGDATABASE on $PGHOST not reachable"
    exit 1
}
tables="$(psql -X -A -t -c "SELECT count(*) FROM information_schema.tables WHERE table_schema = 'public'")"
if [ "$tables" != 0 ]; then
    if [ "$mode" != --replace ]; then
        log "database $PGDATABASE already has $tables tables. Re-run with --replace to drop them first."
        exit 1
    fi
    log "dropping schema public of $PGDATABASE (--replace)"
    psql -X -q -v ON_ERROR_STOP=1 -c "DROP SCHEMA public CASCADE; CREATE SCHEMA public;"
fi

log "restoring $dump"
# --no-owner: everything belongs to the restoring owner role (POSTGRES_USER), whatever it was called before.
# Grants to the app role and default privileges are restored as dumped (same role names from .env).
pg_restore -d "$PGDATABASE" --no-owner --exit-on-error "$dump"

if [ -f "$dump.expected" ]; then
    psql -X -A -t -q -v ON_ERROR_STOP=1 -f "$SCRIPTS/expected-values.sql" >/tmp/restored-values
    if diff -u "$dump.expected" /tmp/restored-values >&2; then
        log "restored database matches the values recorded with the dump:"
        sed 's/^/  /' /tmp/restored-values >&2
    else
        log "restored database differs from the values recorded with the dump (see diff above)"
        exit 1
    fi
else
    log "no $dump.expected next to the dump: contents not compared"
fi
log "restore done. Start the app: docker compose up -d"
