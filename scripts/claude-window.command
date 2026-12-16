#!/usr/bin/env bash

set -euo pipefail

usage() {
    cat <<'USAGE'
scripts/claude-window.command — open a new Terminal window running `claude`
supervised by cadence, so the session shows up in the cockpit as a live
agent instead of an unsupervised stray process.

The window runs:
    dagrofa-ai run --kind=agent --project=<slug> -- claude [args...]

Double-click in Finder (uses the repo root as the working directory), or
run from a shell in the project you want to work in.

Usage:
  ./scripts/claude-window.command                      # cwd, project auto-detected
  ./scripts/claude-window.command --dir ~/code/foo     # somewhere else
  ./scripts/claude-window.command --project ai-assistant
  ./scripts/claude-window.command --name "claude · refactor"
  ./scripts/claude-window.command -- --model opus      # extra args for claude

Flags:
  --dir PATH        working directory for the session (default: cwd)
  --project SLUG    cockpit project slug (default: resolved from the server,
                    falling back to a slug derived from the git root)
  --name NAME       display name in the cockpit (default: the executable)
  --kind KIND       agent | process (default: agent)
  --command CMD     command to supervise instead of `claude`
  --no-build        never run gradle, even when the CLI is missing
  --dry-run         print the command that would run, open no window
  -h, --help        this help

Project slugs must match what the server knows, or the cockpit row shows a
raw id instead of the project name. When the server is reachable this script
asks it directly (`GET /v1/projects`) and picks the project whose path
contains the working directory, so the slug is always the real one.
USAGE
}

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SERVER_URL="${DAGROFA_AI_SERVER:-http://127.0.0.1:8080}"
SERVER_TOKEN="${DAGROFA_AI_TOKEN:-}"
DAEMON_SOCKET="${HOME}/.cadence/daemon.sock"

WORKDIR=""
PROJECT=""
NAME=""
KIND="agent"
COMMAND="claude"
DO_BUILD=1
DRY_RUN=0
EXTRA_ARGS=()

while [[ $# -gt 0 ]]; do
    case "$1" in
        --dir)      WORKDIR="$2"; shift 2 ;;
        --project)  PROJECT="$2"; shift 2 ;;
        --name)     NAME="$2"; shift 2 ;;
        --kind)     KIND="$2"; shift 2 ;;
        --command)  COMMAND="$2"; shift 2 ;;
        --no-build) DO_BUILD=0; shift ;;
        --dry-run)  DRY_RUN=1; shift ;;
        -h|--help)
            usage
            exit 0
            ;;
        --)         shift; EXTRA_ARGS=("$@"); break ;;
        *)
            echo "unknown flag: $1 (try --help)" >&2
            exit 64
            ;;
    esac
done

if [[ "$KIND" != "agent" && "$KIND" != "process" ]]; then
    echo "--kind must be 'agent' or 'process', got '${KIND}'" >&2
    exit 64
fi

if ! command -v osascript >/dev/null 2>&1; then
    echo "this script opens a Terminal.app window and only works on macOS." >&2
    echo "elsewhere, run it yourself:" >&2
    echo "  dagrofa-ai run --kind=${KIND} --project=<slug> -- ${COMMAND}" >&2
    exit 1
fi

if [[ -z "$WORKDIR" ]]; then
    if [[ "$PWD" == "$HOME" ]]; then
        WORKDIR="$REPO_ROOT"
    else
        WORKDIR="$PWD"
    fi
fi
if [[ ! -d "$WORKDIR" ]]; then
    echo "no such directory: ${WORKDIR}" >&2
    exit 66
fi
WORKDIR="$(cd "$WORKDIR" && pwd -P)"

shell_quote() {
    local escaped=${1//\'/"'\\''"}
    printf "'%s'" "$escaped"
}

applescript_quote() { printf '%s' "$1" | sed -e 's/\\/\\\\/g' -e 's/"/\\"/g'; }

slugify() {
    printf '%s' "$1" \
        | tr '[:upper:]' '[:lower:]' \
        | sed -e 's/[^a-z0-9_-]/-/g' -e 's/-\{2,\}/-/g' -e 's/^-*//' -e 's/-*$//'
}

git_root_slug() {
    local root
    root="$(cd "$WORKDIR" && git rev-parse --show-toplevel 2>/dev/null || true)"
    slugify "$(basename "${root:-$WORKDIR}")"
}

server_project_slug() {
    python3 - "$WORKDIR" "$SERVER_URL" "$SERVER_TOKEN" <<'PY'
import json, os, sys, urllib.error, urllib.request

workdir, base, token = sys.argv[1], sys.argv[2], sys.argv[3]
request = urllib.request.Request(base.rstrip("/") + "/v1/projects")
if token:
    request.add_header("Authorization", "Bearer " + token)
try:
    with urllib.request.urlopen(request, timeout=3) as response:
        payload = json.load(response)
except Exception:
    sys.exit(3)

workdir = os.path.realpath(workdir)
best = None
for project in payload.get("projects", []):
    slug, path = project.get("id"), project.get("path")
    if not slug or not path:
        continue
    path = os.path.realpath(os.path.expanduser(path))
    if workdir == path or workdir.startswith(path.rstrip("/") + "/"):
        if best is None or len(path) > len(best[1]):
            best = (slug, path)

if best:
    print(best[0])
    sys.exit(0)

known = sorted(str(p["id"]) for p in payload.get("projects", []) if p.get("id"))
print("\n".join(known), file=sys.stderr)
sys.exit(4)
PY
}

resolve_project() {
    if [[ -n "$PROJECT" ]]; then
        echo "project     ${PROJECT} (from --project)"
        return
    fi
    local slug known status
    set +e
    known="$(server_project_slug 2>/tmp/cadence-known-slugs.$$)"
    status=$?
    set -e
    case "$status" in
        0)
            PROJECT="$known"
            echo "project     ${PROJECT} (matched ${WORKDIR} against the server)"
            ;;
        3)
            PROJECT="$(git_root_slug)"
            echo "project     ${PROJECT} (derived — server at ${SERVER_URL} not reachable)"
            ;;
        *)
            PROJECT="$(git_root_slug)"
            echo "project     ${PROJECT} (derived — no server project owns ${WORKDIR})"
            if [[ -s "/tmp/cadence-known-slugs.$$" ]]; then
                echo "            server knows: $(tr '\n' ' ' < "/tmp/cadence-known-slugs.$$")"
            fi
            ;;
    esac
    rm -f "/tmp/cadence-known-slugs.$$"
    if [[ -z "$PROJECT" ]]; then
        echo "could not derive a project slug from ${WORKDIR} — pass --project" >&2
        exit 65
    fi
}

resolve_cli() {
    if command -v dagrofa-ai >/dev/null 2>&1; then
        command -v dagrofa-ai
        return
    fi
    local launcher="${REPO_ROOT}/daemon/build/install/dagrofa-ai/bin/dagrofa-ai"
    if [[ ! -x "$launcher" && "$DO_BUILD" -eq 1 ]]; then
        echo "→ dagrofa-ai not on PATH, building :daemon:installDist" >&2
        (cd "$REPO_ROOT" && ./gradlew :daemon:installDist --quiet) >&2
    fi
    if [[ -x "$launcher" ]]; then
        echo "$launcher"
        return
    fi
    echo ""
}

CLI="$(resolve_cli)"
if [[ -z "$CLI" ]]; then
    echo "no dagrofa-ai CLI found." >&2
    echo "install it once with:  ./scripts/install-cli.sh" >&2
    exit 69
fi

resolve_project

if [[ ! -S "$DAEMON_SOCKET" ]]; then
    echo "warning     no daemon on ${DAEMON_SOCKET} — the session still runs, but"
    echo "            it won't appear in \`dagrofa-ai list\` or the cockpit."
    echo "            start one with: ./gradlew :daemon:run --args=daemon"
fi

INNER="cd $(shell_quote "$WORKDIR") && $(shell_quote "$CLI") run --kind=$(shell_quote "$KIND") --project=$(shell_quote "$PROJECT")"
if [[ -n "$NAME" ]]; then
    INNER+=" --name=$(shell_quote "$NAME")"
fi
INNER+=" -- $(shell_quote "$COMMAND")"
for arg in ${EXTRA_ARGS+"${EXTRA_ARGS[@]}"}; do
    INNER+=" $(shell_quote "$arg")"
done

TITLE="cadence · ${COMMAND} · ${PROJECT}"

echo "cli         ${CLI}"
echo "dir         ${WORKDIR}"
echo "command     ${COMMAND}${EXTRA_ARGS+ ${EXTRA_ARGS[*]}}"
echo "window      ${TITLE}"

if [[ "$DRY_RUN" -eq 1 ]]; then
    echo
    echo "dry run — would open a Terminal window running:"
    echo "  ${INNER}"
    exit 0
fi

/usr/bin/osascript \
    -e 'tell application "Terminal"' \
    -e 'activate' \
    -e "set newWindow to do script \"$(applescript_quote "$INNER")\"" \
    -e "set custom title of newWindow to \"$(applescript_quote "$TITLE")\"" \
    -e 'end tell' >/dev/null

echo
echo "opened a Terminal window running ${COMMAND} as a supervised ${KIND}."
