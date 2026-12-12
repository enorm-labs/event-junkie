#!/usr/bin/env bash
#
# outline-text.sh — set a string in a font and print it as an SVG path.
#
# Usage:
#   scripts/outline-text.sh --font <file> --text <string> --size <n> --baseline <n> [...]
#   scripts/outline-text.sh --help
#
# The brand artwork in docs/branding/ carries outlined glyphs rather than <text>, and this produces
# them; scripts/outline_text.py has why that is not optional. fontTools is PINNED, with its hash, in
# tools/branding/uv.lock, because this emits coordinates and a version that rounds or converts curves
# differently would silently redraw artwork already committed and reviewed — the failure mode
# format-markdown.sh's oxfmt pin guards. Dependabot proposes the bump; merge it only after re-rendering
# every SVG. brotli comes along because reading a .woff2 needs it, and the self-hosted faces ship as
# woff2 inside node_modules.
#
# Needs uv (`brew install uv`, in the Brewfile). The network is reached only on first run, to fill uv's cache.
set -euo pipefail

case "${1:-}" in
    -h | --help)
        awk '/^# Usage:/ { p = 1 } p && !/^#./ { exit } p { sub(/^# ?/, ""); print }' "$0"
        exit 0
        ;;
esac

command -v uv >/dev/null || {
    echo "outline-text: no uv — brew install uv" >&2
    exit 1
}

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
exec uv run --quiet --frozen --project "${repo_root}/tools/branding" python "${repo_root}/scripts/outline_text.py" "$@"
