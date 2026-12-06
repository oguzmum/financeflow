#!/bin/sh
# Monthly database dump on the Mac mini (ADR-0012). Runs on the host, not in a container.
#
#   backup.sh auto   launchd, daily: dumps only if the newest dump is older than 30 days (a sleeping or switched-off
#                    Mac catches up on the next run). Waits up to 5 minutes for the database (Docker Desktop starts
#                    at login); if it still isn't there, exits without touching the status (the app warns by age).
#   backup.sh now    always dumps (upgrade.sh, by hand). Fails if the database isn't running.
#
# Writes $BACKUP_DIR/financeflow-<time>.dump (pg_dump -Fc) with a .sha256 next to it, then status.json for the app's
# warning, then deletes all but the newest $BACKUP_KEEP dumps. A dump is only published after pg_restore could read
# its table of contents; there is no restore check (Q8), the manual restore is in the runbook.
#
# Settings: environment, else the .env next to compose.yaml (two directories up):
#   BACKUP_DIR    absolute path of the dump folder (required; outside iCloud Drive, C-4)
#   BACKUP_KEEP   how many dumps to keep (default 1, F3)
set -eu

PATH="/usr/local/bin:/opt/homebrew/bin:/Applications/Docker.app/Contents/Resources/bin:$PATH"
export PATH

MAX_AGE_DAYS=30
WAIT_FOR_DB_SECONDS=300

mode="${1:-}"
case "$mode" in
auto | now) ;;
*)
    echo "usage: backup.sh auto|now" >&2
    exit 2
    ;;
esac

project="$(cd "$(dirname "$0")/../.." && pwd)"
cd "$project"

log() { printf '%s %s\n' "$(date '+%Y-%m-%d %H:%M:%S')" "$*"; }

# Value of KEY from .env (last assignment wins, surrounding quotes removed); empty if absent
from_env_file() {
    [ -f .env ] || return 0
    sed -n "s/^[[:space:]]*$1=//p" .env | tail -n 1 | sed -e 's/^"\(.*\)"$/\1/' -e "s/^'\(.*\)'$/\1/"
}

BACKUP_DIR="${BACKUP_DIR:-$(from_env_file BACKUP_DIR)}"
BACKUP_KEEP="${BACKUP_KEEP:-$(from_env_file BACKUP_KEEP)}"
BACKUP_KEEP="${BACKUP_KEEP:-1}"

case "$BACKUP_DIR" in
/*) ;;
*)
    log "BACKUP_DIR must be an absolute path (in .env or the environment), got '$BACKUP_DIR'"
    exit 2
    ;;
esac
case "$BACKUP_KEEP" in
'' | *[!0-9]* | 0)
    log "BACKUP_KEEP must be a number >= 1, got '$BACKUP_KEEP'"
    exit 2
    ;;
esac

mkdir -p "$BACKUP_DIR"
chmod 700 "$BACKUP_DIR"

# JSON string literal: quotes and backslashes escaped, control characters dropped
json_string() {
    printf '"%s"' "$(printf '%s' "$1" | tr -d '\000-\037' | sed -e 's/\\/\\\\/g' -e 's/"/\\"/g')"
}

now_iso() { date -u '+%Y-%m-%dT%H:%M:%SZ'; }

# status.json for the app (BackupStatusReader). The last successful dump is carried over from the previous file when
# this run failed, so a failed run never hides an existing dump.
write_status() {
    ok="$1" message="$2" last_dump="$3"
    tmp="$BACKUP_DIR/.status.json.tmp"
    cat >"$tmp" <<EOF
{
  "version": 2,
  "lastRun": {
    "finishedAt": $(json_string "$(now_iso)"),
    "ok": $ok,
    "message": $(json_string "$message")
  },
  "lastDump": $last_dump
}
EOF
    chmod 644 "$tmp"
    mv -f "$tmp" "$BACKUP_DIR/status.json"
}

previous_dump_json() {
    if [ -f "$BACKUP_DIR/.last-dump.json" ]; then cat "$BACKUP_DIR/.last-dump.json"; else printf 'null'; fi
}

work=""
cleanup() { [ -z "$work" ] || rm -rf "$work"; }
trap cleanup EXIT INT TERM

fail() {
    log "FAILED: $*"
    write_status false "$*" "$(previous_dump_json)"
    exit 1
}

db_ready() {
    docker compose exec -T db sh -c 'pg_isready -q -U "$POSTGRES_USER" -d "$POSTGRES_DB"' >/dev/null 2>&1
}

if [ "$mode" = auto ]; then
    recent="$(find "$BACKUP_DIR" -maxdepth 1 -name 'financeflow-*.dump' -mtime "-$MAX_AGE_DAYS" | head -n 1)"
    if [ -n "$recent" ]; then
        log "newest dump is younger than $MAX_AGE_DAYS days ($(basename "$recent")), nothing to do"
        exit 0
    fi
    waited=0
    until db_ready; do
        if [ "$waited" -ge "$WAIT_FOR_DB_SECONDS" ]; then
            log "database not running after ${WAIT_FOR_DB_SECONDS}s, trying again on the next run"
            exit 0
        fi
        sleep 10
        waited=$((waited + 10))
    done
else
    db_ready || fail "Datenbank nicht erreichbar (läuft Docker Desktop, ist der Container db gestartet?)"
fi

name="financeflow-$(date '+%Y%m%d-%H%M%S').dump"
while [ -e "$BACKUP_DIR/$name" ]; do # two runs within one second: never overwrite a dump
    sleep 1
    name="financeflow-$(date '+%Y%m%d-%H%M%S').dump"
done
work="$(mktemp -d "$BACKUP_DIR/.dump.XXXXXX")"
log "dumping into $BACKUP_DIR/$name"

docker compose exec -T db sh -c 'pg_dump -Fc -U "$POSTGRES_USER" -d "$POSTGRES_DB"' \
    >"$work/$name" 2>"$work/dump.err" ||
    fail "pg_dump fehlgeschlagen: $(tail -n 3 "$work/dump.err")"
[ -s "$work/$name" ] || fail "pg_dump hat eine leere Datei geschrieben"

# Cheap plausibility check: the archive's table of contents is readable and contains the Flyway history
docker compose exec -T db pg_restore --list <"$work/$name" >"$work/toc" 2>"$work/toc.err" ||
    fail "Dump nicht lesbar: $(tail -n 3 "$work/toc.err")"
grep -q 'flyway_schema_history' "$work/toc" || fail "Dump enthält keine Flyway-Historie"

sha="$(shasum -a 256 "$work/$name" | cut -d ' ' -f 1)"
bytes="$(wc -c <"$work/$name" | tr -d ' ')"
printf '%s  %s\n' "$sha" "$name" >"$work/$name.sha256"
chmod 600 "$work/$name"
chmod 644 "$work/$name.sha256"

# Publish: checksum first, then the dump (rename within the folder is atomic)
mv -f "$work/$name.sha256" "$BACKUP_DIR/$name.sha256"
mv -f "$work/$name" "$BACKUP_DIR/$name"

dump_json="{\"file\": $(json_string "$name"), \"at\": $(json_string "$(now_iso)"), \"sizeBytes\": $bytes, \"sha256\": $(json_string "$sha")}"
printf '%s\n' "$dump_json" >"$BACKUP_DIR/.last-dump.json"
write_status true "Sicherung erstellt." "$dump_json"
log "done: $name ($bytes bytes, sha256 $sha)"

# Retention: keep the newest $BACKUP_KEEP dumps (names sort by time)
find "$BACKUP_DIR" -maxdepth 1 -name 'financeflow-*.dump' | sort -r | tail -n "+$((BACKUP_KEEP + 1))" |
    while IFS= read -r old; do
        log "removing old dump $(basename "$old")"
        rm -f "$old" "$old.sha256"
    done
