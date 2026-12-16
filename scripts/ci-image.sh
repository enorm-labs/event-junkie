#!/usr/bin/env bash
#
# ci-image.sh — pull the first image reference that answers, and print it.
#
# Usage:
#   scripts/ci-image.sh <ref> [<ref>…]             # prints the first ref that pulls; exits 1 when none does
#   scripts/ci-image.sh --as <name> <ref> [<ref>…]  # the same, then tags it as <name>
#
# Pulls through the local Docker daemon. Writes nothing but the image.
#
# A workflow lints with a pinned image, and an anonymous pull from Docker Hub fails when Docker Hub
# refuses GitHub's runners, and then every PR goes red (#6737). So each `docker run`
# names a GHCR source first and Docker Hub after it. `mirror-ci-images.yml` fills the GHCR copies.
# A fallback is a `::warning::`, so a copy that is missing shows on the run without failing it.
#
# `--as` is for an image the code names itself, such as Testcontainers' `postgres:<tag>` (#6739):
# Testcontainers and compose use an image that is already present, so the tag stands in for a pull.

set -euo pipefail

case "${1:-}" in
    -h | --help | '')
        awk '/^# Usage:/ { p = 1 } p && !/^#./ { exit } p { sub(/^# ?/, ""); print }' "$0"
        [ -n "${1:-}" ]
        exit
        ;;
esac

as=''
if [ "$1" = --as ]; then
    as="${2:?--as needs a name}"
    shift 2
fi
if [ "$#" -eq 0 ]; then
    echo 'ci-image.sh: no image reference' >&2
    exit 1
fi

failed=()
for ref in "$@"; do
    if err="$(docker pull --quiet "$ref" 2>&1 >/dev/null)"; then
        if [ "${#failed[@]}" -gt 0 ]; then
            echo "::warning::pulled ${ref}; did not pull ${failed[*]}" >&2
        fi
        if [ -n "$as" ] && [ "$as" != "$ref" ]; then
            docker tag "$ref" "$as"
        fi
        printf '%s\n' "$ref"
        exit 0
    fi
    failed+=("$ref")
    printf 'ci-image.sh: %s: %s\n' "$ref" "$err" >&2
done

echo "::error::no image pulled: ${failed[*]}" >&2
exit 1
