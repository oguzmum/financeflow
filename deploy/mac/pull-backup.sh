#!/bin/sh
# MacBook side of the off-machine copy (ADR-0007 §4). Run by launchd (local.financeflow.backup-pull.plist).
#
# 1. Reads the server's status.json and picks the newest dump that passed the restore check.
# 2. Downloads it unless it is already here, verifies its SHA-256.
# 3. Atomically replaces the previous copy: the Mac keeps only this one dump (+ .sha256, .expected).
# 4. Writes the last-offsite-copy marker on the server, so the app knows the copy's age.
#
# Settings (environment, or ~/.config/financeflow/backup-pull.env):
#   FF_SSH_HOST   ssh destination, ideally a Host alias in ~/.ssh/config using the restricted key (required)
#   FF_DEST       where the copy lives (default ~/FinanceFlow-Backup; keep it out of iCloud Drive, C-4)
#
# Exit 0 also when the server is not reachable (away from home): launchd tries again later, and the app warns after
# 3 days without a copy.
set -eu

config="$HOME/.config/financeflow/backup-pull.env"
# shellcheck disable=SC1090 # user config, optional
[ -f "$config" ] && . "$config"
: "${FF_SSH_HOST:?set FF_SSH_HOST (see $config)}"
: "${FF_DEST:=$HOME/FinanceFlow-Backup}"

log() { printf '%s %s\n' "$(date '+%Y-%m-%d %H:%M:%S')" "$*"; }

fail() {
    log "FAILED: $*"
    osascript -e "display notification \"$*\" with title \"FinanceFlow-Sicherung\"" >/dev/null 2>&1 || true
    exit 1
}

remote() {
    ssh -o BatchMode=yes -o ConnectTimeout=10 "$FF_SSH_HOST" "$@"
}

mkdir -p "$FF_DEST"
chmod 700 "$FF_DEST"
work="$(mktemp -d "$FF_DEST/.pull.XXXXXX")"
trap 'rm -rf "$work"' EXIT INT TERM

if ! remote status >"$work/status.json" 2>"$work/ssh.err"; then
    if grep -qiE 'timed out|could not resolve|no route|connection refused|network is unreachable' "$work/ssh.err"; then
        log "server not reachable, trying again later"
        exit 0
    fi
    fail "Status nicht lesbar: $(head -n 1 "$work/ssh.err")"
fi

# plutil reads JSON on macOS; no extra tools needed
field() { plutil -extract "$1" raw -o - "$work/status.json" 2>/dev/null; }
file="$(field lastVerified.file)" || fail "Noch keine geprüfte Sicherung auf dem Server"
sha="$(field lastVerified.sha256)" || fail "status.json ohne Prüfsumme"

current="$(cat "$FF_DEST/financeflow-latest.name" 2>/dev/null || true)"
if [ "$current" = "$file" ]; then
    log "already have $file"
else
    log "fetching $file"
    remote fetch "$file" >"$work/dump" || fail "Download von $file fehlgeschlagen"
    remote fetch "$file.expected" >"$work/expected" || fail "Download von $file.expected fehlgeschlagen"
    have="$(shasum -a 256 "$work/dump" | cut -d' ' -f1)"
    [ "$have" = "$sha" ] || fail "Prüfsumme von $file stimmt nicht"
    printf '%s  %s\n' "$sha" financeflow-latest.dump >"$work/sha256"
    printf '%s\n' "$file" >"$work/name"
    chmod 600 "$work/dump" "$work/expected" "$work/sha256" "$work/name"
    # The dump goes last: until it is renamed, the previous dump with its files stays usable
    mv -f "$work/expected" "$FF_DEST/financeflow-latest.dump.expected"
    mv -f "$work/sha256" "$FF_DEST/financeflow-latest.dump.sha256"
    mv -f "$work/dump" "$FF_DEST/financeflow-latest.dump"
    mv -f "$work/name" "$FF_DEST/financeflow-latest.name"
    log "stored $file as $FF_DEST/financeflow-latest.dump"
fi

remote mark "$(date -u '+%Y-%m-%dT%H:%M:%SZ')" "$file" || fail "Markierung auf dem Server nicht geschrieben"
log "marked $file on the server"
