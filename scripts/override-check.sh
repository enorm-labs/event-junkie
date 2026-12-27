#!/usr/bin/env bash
#
# override-check.sh — which dependency overrides are still needed, and which could go (#7532).
#
# Usage:
#   scripts/override-check.sh                  # Gradle and npm, one line per override
#   scripts/override-check.sh --gradle-only    # the Gradle half; extra -P<property>=<version> arguments reach Gradle
#   scripts/override-check.sh --npm-only       # the npm half, from the lockfiles alone
#
# Exit 0 when every override is needed, 1 when one is removable, 2 when a half could not run.
# Writes nothing. The Gradle half resolves the build, so it can reach the network.
#
# An override is needed while something it covers still asks for less than the pin. Gradle: the CVE overrides in
# gradle.properties, read with every override in place, by override-check.init.gradle.kts. npm: the `overrides`
# blocks of the two apps, read from their lockfiles by override-check-npm.mjs. `/update-dependencies` runs it.
# Lowering a pin on the command line, as in `--gradle-only -Pobjenesis.version=3.3`, shows the removable path.
#

set -euo pipefail

gradle=1
npm=1
case "${1:-}" in
    -h | --help)
        awk '/^# Usage:/ { p = 1 } p && !/^#./ { exit } p { sub(/^# ?/, ""); print }' "$0"
        exit 0
        ;;
    --gradle-only)
        npm=0
        shift
        ;;
    --npm-only)
        gradle=0
        shift
        ;;
esac

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$REPO_ROOT"

status=0
record() {
    # Keep the worst code: 2 over 1 over 0.
    if [ "$1" -gt "$status" ]; then status="$1"; fi
}

if [ "$gradle" -eq 1 ]; then
    eval "$(scripts/jdk-env.sh)"
    log="$(mktemp)"
    trap 'rm -f "$log"' EXIT
    if ./gradlew -q --no-configuration-cache -I scripts/override-check.init.gradle.kts overrideCheck "$@" >"$log" 2>&1; then
        grep -E '^(gradle |override-check:)' "$log" || true
        if ! grep -q '^gradle ' "$log"; then
            echo "override-check: the Gradle half printed no result" >&2
            record 2
        elif grep -qE '^gradle +[^ ]+ +removable' "$log"; then
            record 1
        fi
    else
        cat "$log" >&2
        echo "override-check: the Gradle half failed" >&2
        record 2
    fi
fi

if [ "$npm" -eq 1 ]; then
    rc=0
    node scripts/override-check-npm.mjs events-frontend events-admin || rc=$?
    record "$rc"
fi

exit "$status"
