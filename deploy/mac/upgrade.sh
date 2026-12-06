#!/bin/sh
# Upgrade on the Mac mini (ADR-0012 §3, F2): dump, pull the images of FINANCEFLOW_VERSION, restart.
# Run `git pull` first if compose.yaml or the scripts changed. Stops before touching anything if the dump fails.
set -eu

PATH="/usr/local/bin:/opt/homebrew/bin:/Applications/Docker.app/Contents/Resources/bin:$PATH"
export PATH

here="$(cd "$(dirname "$0")" && pwd)"
cd "$here/../.."

"$here/backup.sh" now
docker compose pull
docker compose up -d --remove-orphans
docker compose ps
echo "Check the migrations: docker compose logs app | grep -i flyway"
