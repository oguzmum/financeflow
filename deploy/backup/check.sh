#!/bin/sh
# shellcheck shell=busybox source-path=SCRIPTDIR
# Restore check (ADR-0007 §3, S-7.2): restores a dump into a throwaway PostgreSQL inside this container, recomputes
# the expected values and compares them. The live database is never touched.
#
#   check.sh <dump> <expected-values file> <actual-values output file>
#
# Exit 0 = the dump restores and matches. Anything else = the dump can't be trusted.
. "$(dirname "$0")/lib.sh"

dump="$1" expected="$2" actual="$3"
work="$(mktemp -d /tmp/ff-check.XXXXXX)"
trap 'throwaway_stop "$work"' EXIT INT TERM

throwaway_start "$work"
createdb -h "$work/sock" -U check financeflow
# --no-owner/--no-privileges: the throwaway instance has none of the live roles; contents are what is checked
pg_restore -h "$work/sock" -U check -d financeflow --no-owner --no-privileges --exit-on-error "$dump"
psql -h "$work/sock" -U check -d financeflow -X -A -t -q -v ON_ERROR_STOP=1 \
    -f "$SCRIPTS/expected-values.sql" >"$actual"

if ! diff -u "$expected" "$actual" >"$work/diff"; then
    log "restore check: values differ"
    cat "$work/diff" >&2
    exit 1
fi
