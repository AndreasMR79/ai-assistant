#!/usr/bin/env bash

set -uo pipefail

REPO="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
RUN_DIR="${HOME}/.dagrofa-ai/run"
LOG_DIR="${HOME}/.dagrofa-ai/logs"
ENGRAM_BIN="${ENGRAM_BIN:-${REPO}/external/engram-mcp/target/aarch64-apple-darwin/release/engram-http}"
ENGRAM_DB="${ENGRAM_DB:-${HOME}/.local/share/engram/memories.db}"
ENGRAM_PROJECT="${ENGRAM_PROJECT:-dagrofa-core}"
SERVER_PORT="${DAGROFA_AI_SERVER_PORT:-8080}"

mkdir -p "$RUN_DIR" "$LOG_DIR"

pid_file() { echo "${RUN_DIR}/$1.pid"; }

is_up() {
    local pid
    pid="$(cat "$(pid_file "$1")" 2>/dev/null)" || return 1
    [[ -n "$pid" ]] && kill -0 "$pid" 2>/dev/null
}

spawn() {
    local name="$1"; shift
    if is_up "$name"; then
        echo "$name already running (pid $(cat "$(pid_file "$name")"))"
        return 0
    fi
    nohup "$@" >"${LOG_DIR}/${name}.log" 2>&1 &
    local pid=$!
    disown "$pid" 2>/dev/null || true
    echo "$pid" >"$(pid_file "$name")"
    echo "$name started (pid $pid), log ${LOG_DIR}/${name}.log"
}

wait_http() {
    local url="$1" name="$2" tries="${3:-60}"
    for _ in $(seq 1 "$tries"); do
        if curl -fs -m 2 -o /dev/null "$url" 2>/dev/null; then
            echo "  $name ready"
            return 0
        fi
        sleep 1
    done
    echo "  $name did NOT become ready — see ${LOG_DIR}/${name}.log" >&2
    return 1
}

start_engram() {
    if [[ ! -x "$ENGRAM_BIN" ]]; then
        echo "engram-http binary not found at $ENGRAM_BIN — skipping" >&2
        return 0
    fi
    ENGRAM_DB="$ENGRAM_DB" ENGRAM_PROJECT="$ENGRAM_PROJECT" ENGRAM_BIND=127.0.0.1:8787 \
        spawn engram "$ENGRAM_BIN"
    wait_http "http://127.0.0.1:8787/health" engram 30
}

start_cockpit() {
    local bundle="${REPO}/desktop/build/compose/binaries/main/app/dk.mustache.dagrofa.core.app"
    if pgrep -f "dagrofa[.]core[.]app/Contents/MacOS|dagrofa[.]core[.]MainKt" >/dev/null 2>&1; then
        echo "cockpit already running"
        return 0
    fi
    echo "building cockpit app bundle..."
    (cd "$REPO" && ./gradlew :desktop:createDistributable --console=plain -q) || return 1
    open -a "$bundle"
    echo "cockpit launched from $bundle"
}

start_server() {
    local launcher="${REPO}/server/build/install/server/bin/server"
    if [[ ! -x "$launcher" ]]; then
        echo "building server distribution..."
        (cd "$REPO" && ./gradlew :server:installDist --console=plain -q) || return 1
    fi
    spawn server "$launcher"
    wait_http "http://localhost:${SERVER_PORT}/v1/cockpit" server 90
}

stop_one() {
    local name="$1" pid
    pid="$(cat "$(pid_file "$name")" 2>/dev/null)" || true
    if [[ -n "${pid:-}" ]] && kill -0 "$pid" 2>/dev/null; then
        kill "$pid" 2>/dev/null
        for _ in $(seq 1 20); do
            kill -0 "$pid" 2>/dev/null || break
            sleep 0.2
        done
        kill -9 "$pid" 2>/dev/null || true
        echo "$name stopped (pid $pid)"
    else
        echo "$name not running"
    fi
    rm -f "$(pid_file "$name")"
}

status_one() {
    local name="$1" pid
    pid="$(cat "$(pid_file "$name")" 2>/dev/null)" || true
    if [[ -n "${pid:-}" ]] && kill -0 "$pid" 2>/dev/null; then
        printf "  %-8s up   (pid %s)\n" "$name" "$pid"
    else
        printf "  %-8s DOWN\n" "$name"
    fi
}

case "${1:-start}" in
    start)
        start_engram
        start_server
        start_cockpit
        ;;
    stop)
        stop_one server
        stop_one engram
        ;;
    restart)
        stop_one server
        stop_one engram
        start_engram
        start_server
        start_cockpit
        ;;
    status)
        echo "dagrofa-ai dev stack:"
        status_one engram
        status_one server
        printf "  %-8s " cockpit
        pgrep -f "dagrofa[.]core[.]app/Contents/MacOS|dagrofa[.]core[.]MainKt" >/dev/null 2>&1 \
            && echo "up   (pid $(pgrep -f 'dagrofa[.]core[.]app/Contents/MacOS|dagrofa[.]core[.]MainKt' | head -1))" \
            || echo "DOWN"
        printf "  %-8s " postgres
        docker ps --filter "name=dagrofa-ai-postgres" --format "{{.Status}}" 2>/dev/null | grep -q . \
            && docker ps --filter "name=dagrofa-ai-postgres" --format "{{.Status}}" \
            || echo "DOWN"
        ;;
    *)
        echo "usage: $0 {start|stop|restart|status}" >&2
        exit 2
        ;;
esac
