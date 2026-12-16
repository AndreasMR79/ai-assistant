#!/usr/bin/env bash
#
# scripts/install-cli.sh — put the `dagrofa-ai` CLI on your PATH.
#
# Builds the daemon distribution (which contains the `dagrofa-ai` launcher
# + all JARs it depends on) and symlinks the launcher into a directory
# already on your PATH.
#
# Default install location is /usr/local/bin — override with --bin-dir
# if you keep user binaries somewhere else (e.g. ~/.local/bin).
#
# Usage:
#   ./scripts/install-cli.sh                    # install into /usr/local/bin
#   ./scripts/install-cli.sh --bin-dir ~/.local/bin
#   ./scripts/install-cli.sh --uninstall        # remove the symlink
#   ./scripts/install-cli.sh --no-build         # skip the gradle build (use the existing install dir)
#
# The symlink target is the gradle-built launcher inside the repo, so
# rebuilding the daemon also rebuilds what's behind the symlink.
# Distribution stays in `daemon/build/install/dagrofa-ai/`; uninstall only
# removes the symlink (re-run `:daemon:installDist` to rebuild it).

set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
BIN_DIR="/usr/local/bin"
DO_BUILD=1
UNINSTALL=0

while [[ $# -gt 0 ]]; do
    case "$1" in
        --bin-dir)
            BIN_DIR="$2"
            shift 2
            ;;
        --no-build)
            DO_BUILD=0
            shift
            ;;
        --uninstall)
            UNINSTALL=1
            shift
            ;;
        -h|--help)
            sed -n '2,/^set -euo/p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//;$d'
            exit 0
            ;;
        *)
            echo "unknown flag: $1" >&2
            exit 64
            ;;
    esac
done

TARGET="${BIN_DIR}/dagrofa-ai"

if [[ "${UNINSTALL}" -eq 1 ]]; then
    if [[ -L "${TARGET}" ]]; then
        rm "${TARGET}"
        echo "removed symlink at ${TARGET}"
    elif [[ -e "${TARGET}" ]]; then
        echo "refusing to remove ${TARGET} — it's a real file, not a symlink. inspect it manually." >&2
        exit 1
    else
        echo "nothing to remove at ${TARGET}"
    fi
    exit 0
fi

if [[ "${DO_BUILD}" -eq 1 ]]; then
    echo "→ building :daemon installDist"
    (cd "${REPO_ROOT}" && ./gradlew :daemon:installDist --quiet)
fi

LAUNCHER="${REPO_ROOT}/daemon/build/install/dagrofa-ai/bin/dagrofa-ai"
if [[ ! -x "${LAUNCHER}" ]]; then
    echo "expected launcher at ${LAUNCHER} but didn't find it." >&2
    echo "re-run without --no-build, or check the daemon build output." >&2
    exit 1
fi

# Install dir might need sudo (/usr/local/bin is root-owned on macOS); a
# user-owned bin dir (~/.local/bin, ~/bin) does not. Try without sudo
# first, fall back to sudo with a clear prompt.
mkdir -p "${BIN_DIR}" 2>/dev/null || sudo mkdir -p "${BIN_DIR}"

if [[ -L "${TARGET}" || -e "${TARGET}" ]]; then
    echo "→ replacing existing ${TARGET}"
    rm "${TARGET}" 2>/dev/null || sudo rm "${TARGET}"
fi

ln -s "${LAUNCHER}" "${TARGET}" 2>/dev/null || sudo ln -s "${LAUNCHER}" "${TARGET}"
echo "✓ symlinked ${TARGET} → ${LAUNCHER}"

# Sanity check.
if command -v dagrofa-ai >/dev/null 2>&1; then
    INSTALLED_AT="$(command -v dagrofa-ai)"
    echo "✓ \`dagrofa-ai\` resolves to ${INSTALLED_AT}"
    echo
    echo "try:  dagrofa-ai --help"
else
    echo
    echo "warn: ${BIN_DIR} isn't on your PATH yet. add this to your shell rc:"
    echo "      export PATH=\"${BIN_DIR}:\$PATH\""
fi
