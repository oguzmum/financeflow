#!/bin/sh
# shellcheck shell=busybox source-path=SCRIPTDIR
# Shared settings and helpers of the backup sidecar (ADR-0007). Sourced by the other scripts.
# Everything comes from the environment (C-1); see compose.yaml and .env.example.

set -eu

: "${BACKUP_DIR:=/backups}"
: "${KEEP_DAILY:=30}"
: "${KEEP_MONTHLY:=12}"
: "${KEEP_PRESTART:=5}"
# Owner of the files written to BACKUP_DIR on the host (numeric). Empty = leave them to root.
: "${BACKUP_UID:=}"
: "${BACKUP_GID:=}"

# libpq reads these; the dump runs as the owner role, which can read everything
export PGHOST="${PGHOST:-db}"
export PGPORT="${PGPORT:-5432}"
export PGDATABASE="${PGDATABASE:-${POSTGRES_DB:-financeflow}}"
export PGUSER="${PGUSER:-${POSTGRES_USER:-postgres}}"
export PGPASSWORD="${PGPASSWORD:-${POSTGRES_PASSWORD:-}}"
export PGCONNECT_TIMEOUT="${PGCONNECT_TIMEOUT:-10}"

# shellcheck disable=SC2034 # used by the scripts that source this file
SCRIPTS="$(dirname "$0")"

log() {
    printf '%s backup: %s\n' "$(date '+%Y-%m-%d %H:%M:%S')" "$*" >&2
}

# Local time with offset, e.g. 2026-11-17T02:30:00+01:00 (busybox date has no %:z)
now_iso() {
    date '+%Y-%m-%dT%H:%M:%S%z' | sed 's/\([+-][0-9][0-9]\)\([0-9][0-9]\)$/\1:\2/'
}

# Escapes a string for a JSON value (backslash, quote, control characters as spaces)
json_string() {
    printf '"%s"' "$(printf '%s' "$1" | tr '\n\r\t' '   ' | sed 's/\\/\\\\/g; s/"/\\"/g')"
}

# "name|value" lines -> JSON object body
values_json() {
    sed 's/"/\\"/g; s/^\([^|]*\)|\(.*\)$/"\1": "\2"/' "$1" | paste -sd, - | sed 's/,/, /g'
}

# Puts a file into BACKUP_DIR atomically (copy to a temp name, then rename) with the given mode
# (busybox ash has `local`; the callers use the same variable names)
publish() {
    local src="$1" target="$2" mode="$3"
    cp "$src" "$BACKUP_DIR/.$target.tmp"
    chmod "$mode" "$BACKUP_DIR/.$target.tmp"
    if [ -n "$BACKUP_UID" ]; then
        chown "$BACKUP_UID:${BACKUP_GID:-$BACKUP_UID}" "$BACKUP_DIR/.$target.tmp"
    fi
    mv -f "$BACKUP_DIR/.$target.tmp" "$BACKUP_DIR/$target"
}

# Starts a throwaway PostgreSQL in "$1" (a fresh directory) listening only on a socket in it. Same major version as
# the live server, since it is the same image. Small settings: it lives for a few seconds and holds a few MB.
throwaway_start() {
    local dir="$1"
    mkdir -p "$dir/data" "$dir/sock"
    chown -R postgres:postgres "$dir"
    # Small settings already for initdb: it would otherwise probe up to 128 MB of shared memory (container limit)
    gosu postgres initdb -D "$dir/data" -U check --auth=trust -E UTF8 \
        --set shared_buffers=16MB --set max_connections=5 --set dynamic_shared_memory_type=mmap >/dev/null
    gosu postgres pg_ctl -D "$dir/data" -w -l "$dir/log" -o \
        "-c listen_addresses= -k $dir/sock -c fsync=off \
         -c synchronous_commit=off -c full_page_writes=off -c max_wal_size=64MB -c work_mem=4MB" start >/dev/null
}

throwaway_stop() {
    local dir="$1"
    if [ -f "$dir/data/postmaster.pid" ]; then
        gosu postgres pg_ctl -D "$dir/data" -m immediate stop >/dev/null 2>&1 || true
    fi
    rm -rf "$dir"
}
