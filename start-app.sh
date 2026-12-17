#!/usr/bin/env bash
# Starts FinanceFlow locally for development against the PostgreSQL that already runs on this machine
# (localhost:5434), then the Spring Boot app and the Vite dev server. No database is started or stopped here.
#
#   ./start-app.sh          start app and Vite, open http://localhost:5173; Ctrl-C stops both
#
# Credentials come from the .env of the running instance (FINANCEFLOW_ENV, default below). Override host/port with
# DB_HOST / DB_PORT. Note: on start Flyway applies this checkout's migrations to that database.
# The app log goes to target/dev-app.log.
set -euo pipefail

cd "$(dirname "$0")"

ENV_FILE=${FINANCEFLOW_ENV:-/Volumes/adamantium/selfhost/financeflow/.env}
DB_HOST=${DB_HOST:-localhost}
DB_PORT=${DB_PORT:-5434}
APP_LOG=target/dev-app.log
APP_URL=http://localhost:8080/api/system/info

if [[ ! -r "$ENV_FILE" ]]; then
    echo "Keine Zugangsdaten gefunden: $ENV_FILE (Pfad mit FINANCEFLOW_ENV setzen)." >&2
    exit 1
fi
# Read only the database variables, without exporting everything else from that file
env_value() { sed -n "s/^$1=//p" "$ENV_FILE" | tail -n 1 | sed -E 's/^"(.*)"$/\1/; s/^'"'"'(.*)'"'"'$/\1/'; }
POSTGRES_DB=$(env_value POSTGRES_DB)
export DB_URL="jdbc:postgresql://$DB_HOST:$DB_PORT/$POSTGRES_DB"
export DB_APP_USER DB_APP_PASSWORD DB_OWNER_USER DB_OWNER_PASSWORD
DB_APP_USER=$(env_value DB_APP_USER)
DB_APP_PASSWORD=$(env_value DB_APP_PASSWORD)
DB_OWNER_USER=$(env_value POSTGRES_USER)
DB_OWNER_PASSWORD=$(env_value POSTGRES_PASSWORD)
for v in POSTGRES_DB DB_APP_USER DB_APP_PASSWORD DB_OWNER_USER DB_OWNER_PASSWORD; do
    if [[ -z "${!v}" ]]; then
        echo "$v fehlt in $ENV_FILE." >&2
        exit 1
    fi
done

if ! (exec 3<>"/dev/tcp/$DB_HOST/$DB_PORT") 2>/dev/null; then
    echo "Keine Datenbank auf $DB_HOST:$DB_PORT erreichbar. Läuft der Container?" >&2
    exit 1
fi
if curl -sf "$APP_URL" >/dev/null 2>&1; then
    echo "Auf Port 8080 läuft schon eine App. Bitte erst beenden." >&2
    exit 1
fi
echo "==> Datenbank: $DB_HOST:$DB_PORT/$POSTGRES_DB"

if ! command -v npm >/dev/null 2>&1; then
    echo "npm nicht gefunden. Bitte Node.js installieren (z. B. brew install node)." >&2
    exit 1
fi

APP_PID=""
cleanup() {
    if [[ -n "$APP_PID" ]] && kill -0 "$APP_PID" 2>/dev/null; then
        echo
        echo "==> App stoppen"
        kill "$APP_PID" 2>/dev/null || true
        wait "$APP_PID" 2>/dev/null || true
    fi
}
trap cleanup EXIT

echo "==> App starten (Log: $APP_LOG)"
mkdir -p target
# Vite serves the frontend, so Maven skips the npm build. jOOQ codegen (throwaway database, slow) runs only when
# there are no generated classes yet or a migration is newer than them.
FLAGS=(-Dskip.npm=true -Dskip.installnodenpm=true)
if [[ -d target/generated-sources/jooq ]] \
    && [[ -z "$(find src/main/resources/db/migration -newer target/generated-sources/jooq -type f)" ]]; then
    FLAGS+=(-Djooq.codegen.skip=true)
fi
./mvnw -q spring-boot:run "${FLAGS[@]}" >"$APP_LOG" 2>&1 &
APP_PID=$!

printf "    warte auf http://localhost:8080 "
until curl -sf "$APP_URL" >/dev/null 2>&1; do
    if ! kill -0 "$APP_PID" 2>/dev/null; then
        echo
        echo "App ist nicht gestartet. Letzte Zeilen aus $APP_LOG:" >&2
        tail -n 30 "$APP_LOG" >&2
        exit 1
    fi
    printf "."
    sleep 2
done
echo " ok"

echo "==> Frontend starten"
cd frontend
if [[ ! -d node_modules ]]; then
    npm install
fi
echo "    App: http://localhost:5173  (Ctrl-C beendet App und Frontend)"
npm run dev -- --open
