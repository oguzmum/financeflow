#!/usr/bin/env bash
# Starts FinanceFlow locally for development: PostgreSQL (Docker), the Spring Boot app and the Vite dev server.
#
#   ./start-app.sh          start everything, open http://localhost:5173; Ctrl-C stops app and Vite
#   ./start-app.sh --stop   also stop the dev database (its data stays in the Docker volume)
#
# The app log goes to target/dev-app.log. The database keeps its data between runs (volume dev-db-data).
set -euo pipefail

cd "$(dirname "$0")"

COMPOSE=(docker compose -f docker-compose.dev.yml)
APP_LOG=target/dev-app.log
APP_URL=http://localhost:8080/api/system/info

if [[ "${1:-}" == "--stop" ]]; then
    "${COMPOSE[@]}" stop
    exit 0
fi

if ! docker info >/dev/null 2>&1; then
    echo "Docker läuft nicht. Bitte Docker Desktop starten." >&2
    exit 1
fi
if curl -sf "$APP_URL" >/dev/null 2>&1; then
    echo "Auf Port 8080 läuft schon eine App. Bitte erst beenden." >&2
    exit 1
fi

echo "==> Datenbank starten"
"${COMPOSE[@]}" up -d
until "${COMPOSE[@]}" exec -T db pg_isready -q -U financeflow -d financeflow; do sleep 1; done

APP_PID=""
cleanup() {
    if [[ -n "$APP_PID" ]] && kill -0 "$APP_PID" 2>/dev/null; then
        echo
        echo "==> App stoppen"
        kill "$APP_PID" 2>/dev/null || true
        wait "$APP_PID" 2>/dev/null || true
    fi
    echo "Datenbank läuft weiter. Stoppen mit: ./start-app.sh --stop"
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
