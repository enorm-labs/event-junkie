#!/usr/bin/env bash
#
# api-schema-parity.sh — an app's committed API types, against the OpenAPI document of the service it calls.
#
# Usage:
#   ./gradlew :events-bff:test --tests '*OpenApiDocumentTest'        # writes the BFF's document; run it first
#   scripts/api-schema-parity.sh check            # exits 1 if events-frontend's schema.d.ts is stale; leaves it untouched
#   scripts/api-schema-parity.sh                  # regenerates events-frontend's schema.d.ts in place, for committing
#   ./gradlew :events-importer:test --tests '*OpenApiDocumentTest'   # writes the importer's document
#   scripts/api-schema-parity.sh importer check   # the same for events-admin's schema.d.ts (#5730)
#   scripts/api-schema-parity.sh importer         # regenerates events-admin's schema.d.ts
#
# The target is `bff` (the default: events-frontend against the BFF) or `importer` (events-admin
# against the importer's /api/admin). Reaches the npm registry for the pinned openapi-typescript.
# Writes only the target's schema.d.ts, and only without `check`. Needs Node, and no running service.
#
# Each `schema.d.ts` is generated and committed (#370). A backend change that skips the regeneration
# type-checks against an API that no longer exists and fails in the browser. `OpenApiDocumentTest`
# boots the service in the test suite and writes its document, so this reads a file, not a server.
# The generator version is the one the app's `npm run generate:api` pins in its package.json, read
# from there, so the two can never disagree. The output is the generator's raw text, never formatted
# (events-frontend/AGENTS.md § API Communication), so a plain diff is exact.

set -euo pipefail

case "${1:-}" in
    -h | --help)
        awk '/^# Usage:/ { p = 1 } p && !/^#./ { exit } p { sub(/^# ?/, ""); print }' "$0"
        exit 0
        ;;
esac

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$REPO_ROOT"

TARGET=bff
case "${1:-}" in
    bff | importer)
        TARGET="$1"
        shift
        ;;
esac

case "$TARGET" in
    bff)
        APP=events-frontend
        SERVICE=events-bff
        NAME=BFF
        ;;
    importer)
        APP=events-admin
        SERVICE=events-importer
        NAME=importer
        ;;
esac

SCHEMA="$APP/src/api/schema.d.ts"
DOCUMENT="$SERVICE/build/openapi/api-docs.json"
WRITE="./gradlew :$SERVICE:test --tests '*OpenApiDocumentTest'"
REGENERATE="$WRITE && scripts/api-schema-parity.sh $TARGET"
MODE="${1:-fix}"

case "$MODE" in
    check | fix) ;;
    *)
        printf 'api-schema-parity.sh: unknown mode %s — expected [bff|importer] then "check" or nothing\n' "$MODE" >&2
        exit 2
        ;;
esac

[[ -f "$DOCUMENT" ]] || {
    printf 'api-schema-parity.sh: no OpenAPI document at %s.\n' "$DOCUMENT" >&2
    printf 'Write it first: %s\n' "$WRITE" >&2
    exit 1
}

VERSION="$(node -p "(require('./$APP/package.json').scripts['generate:api'].match(/openapi-typescript@(\d+\.\d+\.\d+)/) || [])[1] || ''")"
[[ -n "$VERSION" ]] || {
    printf 'api-schema-parity.sh: no exact openapi-typescript@X.Y.Z in the generate:api script of %s/package.json\n' "$APP" >&2
    exit 1
}

if [[ "$MODE" == "fix" ]]; then
    npx -y "openapi-typescript@$VERSION" "$DOCUMENT" -o "$SCHEMA"
    exit 0
fi

GENERATED="$(mktemp)"
trap 'rm -f "$GENERATED"' EXIT

# A generator failure is not a staleness result; unguarded, it would read as one.
if ! npx -y "openapi-typescript@$VERSION" "$DOCUMENT" -o "$GENERATED" >/dev/null; then
    printf 'api-schema-parity.sh: openapi-typescript@%s failed. This is not a staleness result.\n' "$VERSION" >&2
    exit 1
fi

if diff -u --label "$SCHEMA (committed)" --label "$SCHEMA (from the $NAME)" "$SCHEMA" "$GENERATED"; then
    printf '%s matches the %s OpenAPI document (openapi-typescript@%s).\n' "$SCHEMA" "$NAME" "$VERSION"
    exit 0
fi

MESSAGE="$SCHEMA does not match the $NAME's API. Regenerate and commit it: $REGENERATE"
if [[ "${GITHUB_ACTIONS:-}" == "true" ]]; then
    printf '::error file=%s::%s\n' "$SCHEMA" "$MESSAGE"
fi
printf '\n%s\n' "$MESSAGE" >&2
exit 1
