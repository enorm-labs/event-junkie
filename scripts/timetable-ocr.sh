#!/usr/bin/env bash
#
# timetable-ocr.sh — the text of a running-order image, read on this Mac, e-mail addresses and phone numbers masked.
#
# Usage:
#   scripts/timetable-ocr.sh <image>
#   scripts/timetable-ocr.sh <image> | scripts/timetable-parse.py
#   scripts/timetable-ocr.sh --help
#
# /set-times reads a visitor's screenshot through this, so the image never reaches the model (#4628).
# macOS only: it runs scripts/timetable_ocr.swift, which uses the Vision framework and masks before it
# prints. Vision beat Tesseract on the first flyer (#6293). Reaches no network and writes nothing.
set -euo pipefail

case "${1:-}" in
    -h | --help)
        awk '/^# Usage:/ { p = 1 } p && !/^#./ { exit } p { sub(/^# ?/, ""); print }' "$0"
        exit 0
        ;;
esac

[[ $# -eq 1 ]] || {
    echo "timetable-ocr: expected one image path; see --help" >&2
    exit 2
}
[[ "$(uname -s)" == Darwin ]] || {
    echo "timetable-ocr: needs macOS, for the Vision framework" >&2
    exit 1
}
command -v swift >/dev/null || {
    echo "timetable-ocr: swift not found; install the Xcode Command Line Tools: xcode-select --install" >&2
    exit 1
}
[[ -f "$1" ]] || {
    echo "timetable-ocr: no file at $1" >&2
    exit 1
}

exec swift "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/timetable_ocr.swift" "$1"
