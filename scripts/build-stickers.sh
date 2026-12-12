#!/usr/bin/env bash
#
# build-stickers.sh — regenerate the print-ready sticker files in docs/branding/stickers/.
#
# Usage:
#   scripts/build-stickers.sh                 # rewrite docs/branding/stickers/
#   scripts/build-stickers.sh --out <dir>     # write somewhere else, e.g. to compare against the committed files
#   scripts/build-stickers.sh --help
#
# Needs rsvg-convert (`brew install librsvg`, or `apt install librsvg2-bin`) and the frontend's node_modules, which hold
# the Geist font (`npm ci` in events-frontend/), and uv (`brew install uv`). The Python packages are PINNED, with their
# hashes, in tools/branding/uv.lock, for the reason outline-text.sh pins fontTools: this emits coordinates and colour
# values, and a version that writes them differently would silently change committed print files. Both scripts run from
# that one lockfile, so they cannot outline the same string differently.
set -euo pipefail

case "${1:-}" in
    -h | --help)
        awk '/^# Usage:/ { p = 1 } p && !/^#./ { exit } p { sub(/^# ?/, ""); print }' "$0"
        exit 0
        ;;
esac

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
command -v rsvg-convert >/dev/null || {
    echo "build-stickers: no rsvg-convert — brew install librsvg" >&2
    exit 1
}
command -v uv >/dev/null || {
    echo "build-stickers: no uv — brew install uv" >&2
    exit 1
}

exec uv run --quiet --frozen --project "${repo_root}/tools/branding" python "${repo_root}/scripts/build_stickers.py" "$@"
