#!/usr/bin/env bash
#
# run-and-test-stack.sh — start the local Dagrofa AI stack, smoke-test it, tear it down.
#
# Brings up the full local pipeline described in external/engram-mcp/RUN_LOCAL.md:
#
#     curl  ->  Ktor server (:8080)  ->  engram-http bridge (:8787)  ->  SQLite + ONNX
#
# It builds engram-http if no binary is found, starts both processes, waits for
# each to become healthy, runs a battery of checks against the Ktor /engram/*
# routes (and a couple straight at the bridge to localise failures), prints a
# PASS/FAIL summary, then stops everything it started.
#
# This is a LOCAL-ONLY test. Phase 5/6 work runs entirely on this machine; the
# VPS deploy in deploy/DEPLOY.md is a separate, later track. Run it on the Mac:
#
#     ./scripts/run-and-test-stack.sh
#
# Options (env vars):
#   DAGROFA_AI_TOKEN    if set, the Ktor server runs with bearer auth and the
#                    script authenticates with it (and verifies a tokenless
#                    request is rejected). Unset = open server, fine locally.
#   NO_BUILD=1       skip the cargo build step (fail fast if no binary exists).
#   KEEP=1           keep the temp DB + log files instead of deleting them.
#   ENGRAM_PORT      bridge port (default 8787).
#   KTOR_PORT        Ktor port (default 8080 — must match shared/Constants.kt).
#
# Exit code: 0 if every check passed, 1 otherwise.

set -u -o pipefail

# --- paths -------------------------------------------------------------------
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO="$(dirname "$SCRIPT_DIR")"
ENGRAM_DIR="$REPO/external/engram-mcp"

ENGRAM_PORT="${ENGRAM_PORT:-8787}"
KTOR_PORT="${KTOR_PORT:-8080}"
ENGRAM_URL="http://127.0.0.1:$ENGRAM_PORT"
KTOR_URL="http://127.0.0.1:$KTOR_PORT"
PROJECT="AIAssistant"
BRANCH="dagrofa-ai-smoketest"   # explicit branch: the workspace is not a git repo,
                             # and handoff_create hard-errors without a branch.

TOKEN="${DAGROFA_AI_TOKEN:-}"
TMP_PREFIX="${TMPDIR:-/tmp}/dagrofa-ai-smoketest-$$"
ENGRAM_DB="$TMP_PREFIX.db"
ENGRAM_LOG="$TMP_PREFIX-engram-http.log"
KTOR_LOG="$TMP_PREFIX-ktor.log"

ENGRAM_PID=""
KTOR_PID=""

# --- pretty output -----------------------------------------------------------
if [[ -t 1 ]]; then
  RED=$'\033[31m'; GRN=$'\033[32m'; YEL=$'\033[33m'; BLU=$'\033[36m'; DIM=$'\033[2m'; RST=$'\033[0m'
else
  RED=""; GRN=""; YEL=""; BLU=""; DIM=""; RST=""
fi
PASS_COUNT=0
FAIL_COUNT=0

info()  { echo "${BLU}==>${RST} $*"; }
warn()  { echo "${YEL}warn:${RST} $*" >&2; }
die()   { echo "${RED}error:${RST} $*" >&2; exit 1; }
pass()  { PASS_COUNT=$((PASS_COUNT + 1)); echo "  ${GRN}PASS${RST} $*"; }
fail()  { FAIL_COUNT=$((FAIL_COUNT + 1)); echo "  ${RED}FAIL${RST} $1"; [[ -n "${2:-}" ]] && echo "       ${DIM}$2${RST}"; }

# --- cleanup -----------------------------------------------------------------
cleanup() {
  local code=$?
  trap - EXIT INT TERM   # disarm so this runs exactly once
  echo
  info "Shutting down..."
  # Kill the Ktor app: gradlew forks the server into its own JVM, so target the
  # process holding the port rather than the gradlew wrapper PID.
  local ktor_jvm
  ktor_jvm="$(lsof -ti "tcp:$KTOR_PORT" -sTCP:LISTEN 2>/dev/null || true)"
  [[ -n "$ktor_jvm" ]] && kill $ktor_jvm 2>/dev/null || true
  [[ -n "$KTOR_PID" ]] && kill "$KTOR_PID" 2>/dev/null || true
  # engram-http was started directly, so its PID is the real process.
  [[ -n "$ENGRAM_PID" ]] && kill "$ENGRAM_PID" 2>/dev/null || true
  sleep 1
  [[ -n "$ENGRAM_PID" ]] && kill -9 "$ENGRAM_PID" 2>/dev/null || true

  if [[ "${KEEP:-0}" == "1" ]]; then
    echo "  ${DIM}kept: $ENGRAM_DB${RST}"
    echo "  ${DIM}kept: $ENGRAM_LOG${RST}"
    echo "  ${DIM}kept: $KTOR_LOG${RST}"
  else
    rm -f "$ENGRAM_DB" "$ENGRAM_LOG" "$KTOR_LOG"
  fi
  exit "$code"
}
trap cleanup EXIT INT TERM

# --- helpers -----------------------------------------------------------------

# wait_for_url URL TIMEOUT_SECS LABEL — poll until URL answers (any HTTP code).
wait_for_url() {
  local url="$1" timeout="$2" label="$3" waited=0
  while (( waited < timeout )); do
    if curl -s -o /dev/null -m 3 "$url" 2>/dev/null; then
      info "$label is up (after ${waited}s)"
      return 0
    fi
    sleep 2; waited=$((waited + 2))
  done
  return 1
}

port_in_use() { lsof -ti "tcp:$1" -sTCP:LISTEN >/dev/null 2>&1; }

# api NAME METHOD PATH EXPECT_SUBSTRING [JSON_BODY] — check a Ktor /engram route.
api() {
  local name="$1" method="$2" path="$3" expect="$4" data="${5:-}"
  local args=(-s -m 30 -X "$method" -w $'\n%{http_code}'
              -H "X-Engram-Project: $PROJECT")
  [[ -n "$TOKEN" ]] && args+=(-H "Authorization: Bearer $TOKEN")
  if [[ -n "$data" ]]; then
    args+=(-H 'Content-Type: application/json' --data "$data")
  fi
  args+=("$KTOR_URL$path")

  local out code body
  out="$(curl "${args[@]}" 2>/dev/null)" || { fail "$name" "curl failed"; return; }
  code="${out##*$'\n'}"
  body="${out%$'\n'*}"
  # Match whitespace-insensitively so the check survives both compact and
  # pretty-printed JSON (e.g. '"ok":true' vs '"ok": true').
  if [[ "$code" == "200" && "${body//[[:space:]]/}" == *"${expect//[[:space:]]/}"* ]]; then
    pass "$name ${DIM}(HTTP $code)${RST}"
  else
    fail "$name" "HTTP $code — expected substring '$expect' — body: $(printf '%s' "$body" | head -c 220)"
  fi
}

# direct NAME PATH EXPECT_SUBSTRING — check engram-http straight, no Ktor/auth.
direct() {
  local name="$1" path="$2" expect="$3"
  local out code body
  out="$(curl -s -m 20 -w $'\n%{http_code}' "$ENGRAM_URL$path" 2>/dev/null)" \
    || { fail "$name" "curl failed"; return; }
  code="${out##*$'\n'}"
  body="${out%$'\n'*}"
  if [[ "$code" == "200" && "${body//[[:space:]]/}" == *"${expect//[[:space:]]/}"* ]]; then
    pass "$name ${DIM}(HTTP $code)${RST}"
  else
    fail "$name" "HTTP $code — body: $(printf '%s' "$body" | head -c 220)"
  fi
}

# =============================================================================
# 0. Pre-flight
# =============================================================================
info "Dagrofa AI local stack — run & test"
echo "  repo:        $REPO"
echo "  engram-http: $ENGRAM_URL"
echo "  ktor:        $KTOR_URL"
echo "  auth:        $( [[ -n "$TOKEN" ]] && echo "bearer token (DAGROFA_AI_TOKEN set)" || echo "open (no token)" )"
echo

command -v curl >/dev/null || die "curl not found"
command -v lsof >/dev/null || die "lsof not found"
[[ -d "$ENGRAM_DIR" ]] || die "engram-mcp not found at $ENGRAM_DIR"
[[ -x "$REPO/gradlew" ]] || die "gradlew not found/executable at $REPO/gradlew"

if port_in_use "$ENGRAM_PORT"; then
  die "port $ENGRAM_PORT already in use — stop the existing engram-http first"
fi
if port_in_use "$KTOR_PORT"; then
  die "port $KTOR_PORT already in use — stop the existing server first"
fi

# =============================================================================
# 1. Locate or build the engram-http binary
# =============================================================================
ENGRAM_BIN=""
for candidate in \
  "$ENGRAM_DIR/target/aarch64-apple-darwin/release/engram-http" \
  "$ENGRAM_DIR/target/release/engram-http" \
  "$ENGRAM_DIR/target/x86_64-apple-darwin/release/engram-http"
do
  [[ -x "$candidate" ]] && { ENGRAM_BIN="$candidate"; break; }
done

if [[ -z "$ENGRAM_BIN" ]]; then
  if [[ "${NO_BUILD:-0}" == "1" ]]; then
    die "no engram-http binary found and NO_BUILD=1 set. Build it with:
       cd $ENGRAM_DIR && cargo build --release --target aarch64-apple-darwin --bin engram-http"
  fi
  command -v cargo >/dev/null || die "cargo not found — install Rust (see external/engram-mcp/RUN_LOCAL.md)"

  # On Apple Silicon, the rustup here is Rosetta'd x86_64 — build for the native
  # aarch64 target so the binary runs natively (see memory: rust toolchain note).
  build_target=""
  if [[ "$(uname -s)" == "Darwin" && "$(uname -m)" == "arm64" ]]; then
    build_target="aarch64-apple-darwin"
    rustup target add "$build_target" >/dev/null 2>&1 || true
  fi

  info "Building engram-http (first build downloads the ONNX model — 5-10 min)..."
  if [[ -n "$build_target" ]]; then
    ( cd "$ENGRAM_DIR" && cargo build --release --target "$build_target" --bin engram-http ) \
      || die "cargo build failed"
    ENGRAM_BIN="$ENGRAM_DIR/target/$build_target/release/engram-http"
  else
    ( cd "$ENGRAM_DIR" && cargo build --release --bin engram-http ) || die "cargo build failed"
    ENGRAM_BIN="$ENGRAM_DIR/target/release/engram-http"
  fi
  [[ -x "$ENGRAM_BIN" ]] || die "build reported success but $ENGRAM_BIN is missing"
fi
info "engram-http binary: $ENGRAM_BIN"

# =============================================================================
# 2. Start engram-http
# =============================================================================
info "Starting engram-http on $ENGRAM_URL (fresh DB: $ENGRAM_DB)..."
ENGRAM_DB="$ENGRAM_DB" \
ENGRAM_PROJECT="$PROJECT" \
ENGRAM_BIND="127.0.0.1:$ENGRAM_PORT" \
  "$ENGRAM_BIN" >"$ENGRAM_LOG" 2>&1 &
ENGRAM_PID=$!

# First start can be slow: it loads the ONNX embedding model.
if ! wait_for_url "$ENGRAM_URL/health" 120 "engram-http"; then
  echo "${DIM}--- last 30 lines of engram-http log ---${RST}"
  tail -n 30 "$ENGRAM_LOG" 2>/dev/null
  die "engram-http did not become healthy within 120s"
fi
kill -0 "$ENGRAM_PID" 2>/dev/null || die "engram-http exited early — see $ENGRAM_LOG"

# =============================================================================
# 3. Start the Ktor server
# =============================================================================
info "Starting Ktor server on $KTOR_URL (./gradlew :server:run)..."
(
  cd "$REPO" || exit 1
  export ENGRAM_HTTP_URL="$ENGRAM_URL"
  export DAGROFA_AI_SERVER_PORT="$KTOR_PORT"
  [[ -n "$TOKEN" ]] && export DAGROFA_AI_TOKEN="$TOKEN"
  ./gradlew --console=plain :server:run
) >"$KTOR_LOG" 2>&1 &
KTOR_PID=$!

# Gradle may need to compile first — give it room.
if ! wait_for_url "$KTOR_URL/" 240 "Ktor server"; then
  echo "${DIM}--- last 40 lines of Ktor log ---${RST}"
  tail -n 40 "$KTOR_LOG" 2>/dev/null
  die "Ktor server did not become reachable within 240s"
fi

# =============================================================================
# 4. Tests
# =============================================================================
echo
info "Running checks..."

echo "${BLU}-- engram-http (direct, bypassing Ktor) --${RST}"
direct "bridge /health"          "/health"  '"ok":true'
direct "bridge /tools"           "/tools"   'memory_store'

echo "${BLU}-- Ktor /engram/* proxy --${RST}"
api "GET  /engram/health"        GET  "/engram/health"          '"ok":true'
api "GET  /engram/tools"         GET  "/engram/tools"           'memory_store'

STAMP="$(date '+%Y-%m-%d %H:%M:%S')"
api "POST /engram/memory"        POST "/engram/memory"          '"id"' \
    "{\"content\":\"Smoke test memory written by run-and-test-stack.sh at $STAMP\",\"type\":\"debug\",\"tags\":[\"smoketest\"],\"importance\":0.3}"

api "GET  /engram/memory/query"  GET  "/engram/memory/query?q=smoke%20test&limit=5"  '"count"'
api "GET  /engram/memory/context" GET "/engram/memory/context?q=smoke%20test&limit=3" '"count"'
api "GET  /engram/memory/stats"  GET  "/engram/memory/stats"    '"memory_count"'

api "POST /engram/handoff"       POST "/engram/handoff"         '"id"' \
    "{\"sections\":{\"summary\":\"Smoke test handoff at $STAMP\",\"decisions\":[],\"todos\":[],\"blockers\":[],\"mental_model\":\"automated check\",\"next_steps\":[\"none — automated check\"]},\"branch\":\"$BRANCH\",\"importance\":0.3}"

api "GET  /engram/handoff/resume" GET "/engram/handoff/resume?branch=$BRANCH"        '"branch"'
api "GET  /engram/handoff/search" GET "/engram/handoff/search?q=smoke&branch=$BRANCH" '"matches"'

# Auth gate — only meaningful when a token is configured.
if [[ -n "$TOKEN" ]]; then
  echo "${BLU}-- auth gate --${RST}"
  code="$(curl -s -o /dev/null -m 15 -w '%{http_code}' "$KTOR_URL/engram/health" 2>/dev/null)"
  if [[ "$code" == "401" ]]; then
    pass "tokenless request rejected ${DIM}(HTTP 401)${RST}"
  else
    fail "tokenless request rejected" "expected HTTP 401, got $code"
  fi
fi

# =============================================================================
# 5. Summary
# =============================================================================
echo
TOTAL=$((PASS_COUNT + FAIL_COUNT))
if (( FAIL_COUNT == 0 )); then
  info "${GRN}All $TOTAL checks passed.${RST}"
  RESULT=0
else
  info "${RED}$FAIL_COUNT of $TOTAL checks failed.${RST}  Logs: $KTOR_LOG / $ENGRAM_LOG"
  KEEP=1   # preserve logs so the failure can be inspected
  RESULT=1
fi
exit "$RESULT"
