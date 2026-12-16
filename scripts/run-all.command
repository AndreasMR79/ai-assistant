#!/usr/bin/env bash
#
# run-all.command — launch the whole local stack in separate Terminal windows.
#
# Double-click in Finder, or run from a shell. Postgres and the engram bridge
# are brought up first: the Ktor server only mounts the /v1/* tree when the
# event log is reachable at startup, so starting it before Postgres leaves the
# cockpit with a 404 and a "server not reachable" card. Server and daemon then
# open in their own Terminal windows so logs stay separate and you can Ctrl+C
# any one of them without killing the others. The desktop app is launched from
# its packaged bundle instead: a bundle carries its own copy of the jars, so a
# later ./gradlew run cannot replace the classpath under the running app.

set -u -o pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO="$(dirname "$SCRIPT_DIR")"

ENGRAM_DB="${ENGRAM_DB:-${HOME}/.local/share/engram/memories.db}"
ENGRAM_PROJECT="${ENGRAM_PROJECT:-dagrofa-core}"
ENGRAM_PORT="${ENGRAM_PORT:-8787}"
PG_CONTAINER="${PG_CONTAINER:-dagrofa-ai-postgres}"
SERVER_URL="${DAGROFA_AI_SERVER:-http://127.0.0.1:8080}"
SERVER_READY_TIMEOUT="${SERVER_READY_TIMEOUT:-180}"

launch() {
    local title="$1" cmd="$2"
    /usr/bin/osascript \
        -e "tell application \"Terminal\"" \
        -e "activate" \
        -e "set newWindow to do script \"cd '${REPO}' && ${cmd}\"" \
        -e "set custom title of newWindow to \"${title}\"" \
        -e "end tell" >/dev/null
}

resolve_engram_bin() {
    if [[ -n "${ENGRAM_BIN:-}" ]]; then
        echo "$ENGRAM_BIN"
        return
    fi
    local candidate
    for candidate in \
        "${REPO}/external/engram-mcp/target/aarch64-apple-darwin/release/engram-http" \
        "${REPO}/external/engram-mcp/target/release/engram-http" \
        "${HOME}/cmp_projekter/AIAssistant/external/engram-mcp/target/aarch64-apple-darwin/release/engram-http"
    do
        if [[ -x "$candidate" ]]; then
            echo "$candidate"
            return
        fi
    done
    echo ""
}

start_docker() {
    if docker info >/dev/null 2>&1; then
        echo "docker      up"
        return 0
    fi
    if [[ ! -d /Applications/Docker.app ]]; then
        echo "docker      NOT INSTALLED — Postgres will not start, /v1/* stays unmounted" >&2
        return 1
    fi
    echo "docker      starting Docker Desktop..."
    open -a Docker
    local i
    for i in $(seq 1 60); do
        if docker info >/dev/null 2>&1; then
            echo "docker      up"
            return 0
        fi
        sleep 2
    done
    echo "docker      did not come up within 120s" >&2
    return 1
}

start_postgres() {
    if ! (cd "$REPO" && docker compose up -d); then
        echo "postgres    docker compose failed" >&2
        return 1
    fi
    local i
    for i in $(seq 1 60); do
        if docker exec "$PG_CONTAINER" pg_isready -U dagrofa-ai -d dagrofa-ai >/dev/null 2>&1; then
            echo "postgres    ready"
            return 0
        fi
        sleep 1
    done
    echo "postgres    not ready within 60s" >&2
    return 1
}

start_engram() {
    if lsof -ti "TCP:${ENGRAM_PORT}" -sTCP:LISTEN >/dev/null 2>&1; then
        echo "engram      already on :${ENGRAM_PORT}"
        return 0
    fi
    local bin
    bin="$(resolve_engram_bin)"
    if [[ -z "$bin" ]]; then
        echo "engram      binary not found — /engram/* unavailable (see external/engram-mcp/RUN_LOCAL.md)" >&2
        return 1
    fi
    launch "dagrofa engram" "ENGRAM_DB='${ENGRAM_DB}' ENGRAM_PROJECT='${ENGRAM_PROJECT}' ENGRAM_BIND=127.0.0.1:${ENGRAM_PORT} '${bin}'"
    local i
    for i in $(seq 1 30); do
        if curl -fs -m 2 -o /dev/null "http://127.0.0.1:${ENGRAM_PORT}/health"; then
            echo "engram      ready on :${ENGRAM_PORT}"
            return 0
        fi
        sleep 1
    done
    echo "engram      no /health answer within 30s" >&2
    return 1
}

warn_if_stack_jvm_running() {
    local pids
    pids="$(pgrep -f "${REPO}/(shared|daemon|desktop)/build" 2>/dev/null | tr '\n' ' ')"
    [[ -z "${pids// /}" ]] && return 0
    echo "stack       WARNING: these JVMs already hold this repo's build output:" >&2
    local pid
    for pid in $pids; do
        echo "              pid ${pid}  $(ps -o command= -p "$pid" 2>/dev/null | sed 's/.* \([A-Za-z0-9_.]*Kt\).*/\1/;s/^\(.\{72\}\).*/\1/')" >&2
    done
    echo "            The rebuild below replaces those jars underneath them. Quit" >&2
    echo "            them first, or expect NoClassDefFoundError on the next" >&2
    echo "            screen or command that loads a fresh class." >&2
}

start_desktop() {
    local bundle="${REPO}/desktop/build/compose/binaries/main/app/dk.mustache.dagrofa.core.app"
    local pids
    pids="$(pgrep -f "dagrofa[.]core[.]app/Contents/MacOS" 2>/dev/null | tr '\n' ' ')"
    if [[ -n "${pids// /}" ]]; then
        kill $pids 2>/dev/null
        local i
        for i in $(seq 1 10); do
            pgrep -f "dagrofa[.]core[.]app/Contents/MacOS" >/dev/null 2>&1 || break
            sleep 1
        done
    fi
    if ! (cd "$REPO" && ./gradlew :desktop:createDistributable --console=plain -q); then
        echo "desktop     :desktop:createDistributable failed" >&2
        return 1
    fi
    if [[ ! -d "$bundle" ]]; then
        echo "desktop     expected an app bundle at ${bundle}" >&2
        return 1
    fi
    if ! open -a "$bundle"; then
        echo "desktop     could not open ${bundle}" >&2
        return 1
    fi
    echo "desktop     launched from ${bundle#${REPO}/}"
    return 0
}

build_cli() {
    if ! (cd "$REPO" && ./gradlew :daemon:installDist --quiet); then
        echo "cli         :daemon:installDist failed — independent terminals keep the old binary" >&2
        return 1
    fi
    local launcher="${REPO}/daemon/build/install/dagrofa-ai/bin/dagrofa-ai"
    if [[ ! -x "$launcher" ]]; then
        echo "cli         expected a launcher at ${launcher}" >&2
        return 1
    fi
    local on_path target
    on_path="$(command -v dagrofa-ai 2>/dev/null || true)"
    if [[ -z "$on_path" ]]; then
        echo "cli         rebuilt (not on PATH — run ./scripts/install-cli.sh once)"
        return 0
    fi
    target="$(readlink "$on_path" 2>/dev/null || true)"
    if [[ -z "$target" ]]; then
        echo "cli         rebuilt, but ${on_path} is a copy, not a symlink to it —" >&2
        echo "            it stays stale. re-run ./scripts/install-cli.sh" >&2
        return 0
    fi
    if [[ "$target" != "$launcher" ]]; then
        echo "cli         rebuilt, but the PATH copy points elsewhere:" >&2
        echo "            ${on_path} -> ${target}" >&2
        echo "            re-run ./scripts/install-cli.sh" >&2
        return 0
    fi
    echo "cli         rebuilt (${on_path})"
    return 0
}

pg_ok=0
engram_ok=0
cli_ok=0
server_ok=0
desktop_ok=0

wait_for_server() {
    local i status
    for i in $(seq 1 "$SERVER_READY_TIMEOUT"); do
        status="$(curl -s -o /dev/null -w '%{http_code}' -m 2 "${SERVER_URL}/v1/projects" 2>/dev/null || echo 000)"
        case "$status" in
            200|401|403)
                echo "server      ready on ${SERVER_URL} (/v1 mounted)"
                return 0
                ;;
            404)
                echo "server      answering but /v1 is NOT mounted." >&2
                echo "            The event log failed to initialise, so every cockpit" >&2
                echo "            screen will show 'server not reachable'. Look in the" >&2
                echo "            'dagrofa server' window for the cause. The usual one is" >&2
                echo "            a migration file edited after it was applied:" >&2
                echo "              ./gradlew :server:repairDb" >&2
                return 1
                ;;
        esac
        sleep 1
    done
    echo "server      no answer on ${SERVER_URL} within ${SERVER_READY_TIMEOUT}s." >&2
    echo "            Check the 'dagrofa server' window — it may still be building," >&2
    echo "            or it failed to start. Re-run once it settles." >&2
    return 1
}

warn_if_stack_jvm_running
start_docker && start_postgres && pg_ok=1
start_engram && engram_ok=1
build_cli && cli_ok=1

if [[ "$pg_ok" -eq 0 ]]; then
    echo
    echo "WARNING: Postgres is down, so :server will skip /v1/* (cockpit shows"
    echo "         'server not reachable'). Fix Postgres, then restart the server"
    echo "         window with ./scripts/server.sh --force."
    echo
fi

launch "dagrofa server"  "./scripts/server.sh --force"
launch "dagrofa daemon"  "./gradlew :daemon:run --args=daemon"
start_desktop && desktop_ok=1

wait_for_server && server_ok=1

echo
echo "postgres=$pg_ok engram=$engram_ok cli=$cli_ok server=$server_ok desktop=$desktop_ok"
if [[ "$server_ok" -eq 1 ]]; then
    echo "stack is up — server and daemon are in their own Terminal windows, the"
    echo "desktop app runs from its bundle. Its log is the only place its output"
    echo "lands: tail -f ~/.cadence/logs/cadence.log"
    exit 0
fi
echo "the stack is NOT usable. Fix the server, then re-run this script." >&2
exit 1
