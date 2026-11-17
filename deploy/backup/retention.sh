#!/bin/sh
# shellcheck shell=busybox source-path=SCRIPTDIR
# Retention (ADR-0007 §2): keep the newest KEEP_DAILY daily, KEEP_MONTHLY monthly and KEEP_PRESTART pre-start dumps,
# each with its .sha256 and .expected. Manual dumps and unverified dumps older than 30 days are removed too.
. "$(dirname "$0")/lib.sh"

prune() {
    local pattern="$1" keep="$2"
    # File names sort by time (kind-YYYYMMDD-HHMMSS, monthly-YYYY-MM), newest first
    # shellcheck disable=SC2010 # the names are ours and contain no spaces or newlines
    ls -1 "$BACKUP_DIR" | grep -E "^$pattern\.dump$" | sort -r | tail -n "+$((keep + 1))" |
        while read -r old; do
            log "retention: removing $old"
            rm -f "$BACKUP_DIR/$old" "$BACKUP_DIR/$old.sha256" "$BACKUP_DIR/$old.expected"
        done
}

prune 'daily-[0-9]{8}-[0-9]{6}' "$KEEP_DAILY"
prune 'monthly-[0-9]{4}-[0-9]{2}' "$KEEP_MONTHLY"
prune 'prestart-[0-9]{8}-[0-9]{6}' "$KEEP_PRESTART"
prune 'manual-[0-9]{8}-[0-9]{6}' 10
find "$BACKUP_DIR" -maxdepth 1 -name '*.dump.unverified' -mtime +30 -exec rm -f {} \;
