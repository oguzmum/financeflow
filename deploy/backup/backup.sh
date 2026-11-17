#!/bin/sh
# shellcheck shell=busybox source-path=SCRIPTDIR
# Takes one dump and proves it restorable (ADR-0007 §2, §3, §5).
#
#   backup.sh daily | prestart | manual
#
# 1. Opens a REPEATABLE READ transaction, exports its snapshot and records the expected values in it.
# 2. pg_dump --snapshot dumps exactly that snapshot, so values and dump can't disagree.
# 3. check.sh restores the dump into a throwaway PostgreSQL and compares.
# 4. Publishes <kind>-<time>.dump with .sha256 and .expected next to it, writes status.json, applies retention.
#
# Exit 0 only if the dump passed the check. The pre-start run relies on that: no verified dump, no app start.
. "$(dirname "$0")/lib.sh"

kind="${1:-manual}"
case "$kind" in
daily | prestart | manual) ;;
*)
    echo "usage: backup.sh daily|prestart|manual" >&2
    exit 2
    ;;
esac

stamp="$(date '+%Y%m%d-%H%M%S')"
name="$kind-$stamp.dump"
started="$(now_iso)"
work="$(mktemp -d /tmp/ff-backup.XXXXXX)"
psql_pid=""

cleanup() {
    exec 3>&- 2>/dev/null || true
    if [ -n "$psql_pid" ]; then kill "$psql_pid" 2>/dev/null || true; fi
    rm -rf "$work"
}
trap cleanup EXIT INT TERM

# Waits until file $1 contains a line equal to $2 (the snapshot session answers asynchronously)
wait_for_line() {
    i=0
    while ! grep -qx "$2" "$1" 2>/dev/null; do
        if [ -n "$psql_pid" ] && ! kill -0 "$psql_pid" 2>/dev/null; then return 1; fi
        i=$((i + 1))
        if [ "$i" -gt 600 ]; then return 1; fi
        sleep 0.1
    done
}

write_status() {
    local ok="$1" message="$2"
    verified_json="null"
    if [ -f "$BACKUP_DIR/.last-verified" ]; then
        # file|sha256|at|bytes
        IFS='|' read -r v_file v_sha v_at v_bytes <"$BACKUP_DIR/.last-verified"
        verified_json="{\"file\": $(json_string "$v_file"), \"sha256\": $(json_string "$v_sha"), \"at\": $(json_string "$v_at"), \"sizeBytes\": $v_bytes}"
    fi
    expected_json="{}"
    actual_json="{}"
    if [ -s "$work/expected" ]; then expected_json="{$(values_json "$work/expected")}"; fi
    if [ -s "$work/actual" ]; then actual_json="{$(values_json "$work/actual")}"; fi
    cat >"$work/status.json" <<EOF
{
  "version": 1,
  "lastRun": {
    "kind": $(json_string "$kind"),
    "file": $(json_string "$name"),
    "startedAt": $(json_string "$started"),
    "finishedAt": $(json_string "$(now_iso)"),
    "ok": $ok,
    "message": $(json_string "$message"),
    "expected": $expected_json,
    "actual": $actual_json
  },
  "lastVerified": $verified_json
}
EOF
    publish "$work/status.json" status.json 644
}

fail() {
    log "FAILED ($kind): $*"
    write_status false "$*"
    exit 1
}

log "starting $kind dump of $PGDATABASE on $PGHOST"
pg_isready -q -t 30 || fail "Datenbank nicht erreichbar"

# --- 1. snapshot session ------------------------------------------------------------------------------------------
mkfifo "$work/in"
psql -X -A -t -q -v ON_ERROR_STOP=1 <"$work/in" >"$work/session" 2>"$work/session.err" &
psql_pid=$!
exec 3>"$work/in"
printf '%s\n' \
    "BEGIN ISOLATION LEVEL REPEATABLE READ, READ ONLY;" \
    "SELECT 'snapshot:' || pg_export_snapshot();" \
    "\\o $work/expected" \
    "\\i $SCRIPTS/expected-values.sql" \
    "\\o" \
    "SELECT 'expected-ready';" >&3
wait_for_line "$work/session" "expected-ready" ||
    fail "Snapshot fehlgeschlagen: $(cat "$work/session.err")"
snapshot="$(sed -n 's/^snapshot://p' "$work/session")"

# --- 2. dump exactly that snapshot ----------------------------------------------------------------------------------
pg_dump -Fc --snapshot="$snapshot" -f "$work/$name" 2>"$work/dump.err" ||
    fail "pg_dump fehlgeschlagen: $(cat "$work/dump.err")"
printf 'COMMIT;\n' >&3
exec 3>&-
wait "$psql_pid" || true
psql_pid=""

# --- 3. restore check -----------------------------------------------------------------------------------------------
if ! "$SCRIPTS/check.sh" "$work/$name" "$work/expected" "$work/actual" 2>"$work/check.err"; then
    cat "$work/check.err" >&2
    # Keep the unverified dump for inspection, but never as a candidate for the Mac copy
    publish "$work/$name" "$name.unverified" 640
    fail "Restore-Prüfung fehlgeschlagen: $(tail -n 3 "$work/check.err")"
fi

# --- 4. publish -----------------------------------------------------------------------------------------------------
sha="$(sha256sum "$work/$name" | cut -d' ' -f1)"
bytes="$(wc -c <"$work/$name" | tr -d ' ')"
printf '%s  %s\n' "$sha" "$name" >"$work/$name.sha256"
cp "$work/expected" "$work/$name.expected"
publish "$work/$name.expected" "$name.expected" 640
publish "$work/$name.sha256" "$name.sha256" 640
publish "$work/$name" "$name" 640
printf '%s|%s|%s|%s\n' "$name" "$sha" "$(now_iso)" "$bytes" >"$work/last-verified"
publish "$work/last-verified" .last-verified 644

# Monthly copy (ADR-0007 §2): the first verified daily dump of a month, as a hard link
if [ "$kind" = daily ]; then
    month="monthly-$(date '+%Y-%m').dump"
    if [ ! -e "$BACKUP_DIR/$month" ]; then
        for ext in "" .expected; do
            ln "$BACKUP_DIR/$name$ext" "$BACKUP_DIR/$month$ext" 2>/dev/null ||
                cp -p "$BACKUP_DIR/$name$ext" "$BACKUP_DIR/$month$ext"
        done
        # The checksum file names the dump, so the monthly one gets its own
        printf '%s  %s\n' "$sha" "$month" >"$work/month.sha256"
        publish "$work/month.sha256" "$month.sha256" 640
    fi
fi

write_status true "Sicherung erstellt und geprüft."
"$SCRIPTS/retention.sh"
log "done: $name ($bytes bytes, verified)"
