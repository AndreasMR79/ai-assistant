#!/usr/bin/env bash
#
# server.sh — reliable start for `./gradlew :server:run`.
#
# Wraps the gradle invocation with a port-collision guard. Without `--force`
# the script bails when something is already on the port so you can pick the
# response (kill it, override the port, or open a new shell tab). With
# `--force` it kills the holder first and starts.
#
# Usage:
#
#   scripts/server.sh                       # safe — bails on port collision
#   scripts/server.sh --force               # evict whatever is on the port
#   scripts/server.sh --port 8081           # use a different port
#   scripts/server.sh --port 8081 --force
#
# Env vars passed through to :server:run:
#   DAGROFA_AI_DB_URL, DAGROFA_AI_DB_USER, DAGROFA_AI_DB_PASSWORD, DAGROFA_AI_TOKEN
#
# Exit status mirrors gradle's: zero on clean run, non-zero on failure.

set -euo pipefail

PORT="${DAGROFA_AI_SERVER_PORT:-8080}"
FORCE=0

while [[ $# -gt 0 ]]; do
    case "$1" in
        --force|-f) FORCE=1; shift ;;
        --port|-p)  PORT="${2:?--port requires a value}"; shift 2 ;;
        --help|-h)
            sed -n '2,/^$/p' "$0" | sed 's/^# \{0,1\}//'
            exit 0 ;;
        *) echo "unknown flag: $1 (try --help)" >&2; exit 2 ;;
    esac
done

# `lsof -ti TCP:PORT -sTCP:LISTEN` prints just PIDs holding the port.
# It returns nothing (exit 1) when the port is free — that's fine, we handle it.
holders="$(lsof -ti "TCP:$PORT" -sTCP:LISTEN 2>/dev/null || true)"

if [[ -n "$holders" ]]; then
    echo "Port $PORT is held by PID(s): $holders"
    echo "----- holders -----"
    lsof -nP -iTCP:"$PORT" -sTCP:LISTEN
    echo "-------------------"

    if [[ "$FORCE" -eq 1 ]]; then
        echo "→ --force: evicting"
        # shellcheck disable=SC2086
        kill -9 $holders 2>/dev/null || true
        # tiny wait for the OS to release the socket
        sleep 0.3
    else
        cat <<MSG >&2

Port $PORT is already in use. Choose one:
  1. Re-run with --force to kill the holder:
       scripts/server.sh --force
  2. Use a different port:
       scripts/server.sh --port 8081
  3. Kill the holder yourself, then re-run:
       kill -9 $holders
       scripts/server.sh
MSG
        exit 1
    fi
fi

echo "Starting Dagrofa AI server on port ${PORT}..."
DAGROFA_AI_SERVER_PORT="$PORT" exec ./gradlew :server:run
