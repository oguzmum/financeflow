#!/bin/sh
# shellcheck shell=busybox source-path=SCRIPTDIR
# Backup sidecar entrypoint (ADR-0007).
#
#   schedule (default)   nightly daily dump at BACKUP_TIME (local time, TZ), runs until stopped
#   prestart             one dump + check before the app starts; exit code gates the app (compose)
#   now                  one manual dump + check
#   restore <file> [--replace]
#   check <dump>         restore check of an existing dump against its .expected file
. "$(dirname "$0")/lib.sh"

: "${BACKUP_TIME:=02:30}"

case "${1:-schedule}" in
schedule)
    case "$BACKUP_TIME" in
    [0-2][0-9]:[0-5][0-9]) ;;
    *)
        log "BACKUP_TIME must be HH:MM, got '$BACKUP_TIME'"
        exit 2
        ;;
    esac
    log "scheduler: daily dump at $BACKUP_TIME ($(date '+%Z')), files in $BACKUP_DIR"
    while true; do
        today="$(date '+%Y%m%d')"
        # Catch-up included: a container (re)started after BACKUP_TIME still takes today's dump once
        # HHMM as numbers: 0230 -> 230 (base 10 in [ -ge ])
        if [ "$(date '+%H%M')" -ge "$(echo "$BACKUP_TIME" | tr -d :)" ]; then
            if ! ls "$BACKUP_DIR"/daily-"$today"-*.dump >/dev/null 2>&1 &&
                [ "$(cat /tmp/last-attempt 2>/dev/null)" != "$today" ]; then
                echo "$today" >/tmp/last-attempt
                "$SCRIPTS/backup.sh" daily || log "daily dump failed; the app shows a warning"
            fi
        fi
        sleep 30
    done
    ;;
prestart)
    exec "$SCRIPTS/backup.sh" prestart
    ;;
now)
    exec "$SCRIPTS/backup.sh" manual
    ;;
restore)
    shift
    exec "$SCRIPTS/restore.sh" "$@"
    ;;
check)
    dump="${2:?usage: check <dump>}"
    exec "$SCRIPTS/check.sh" "$dump" "$dump.expected" /tmp/check-values
    ;;
*)
    exec "$@"
    ;;
esac
