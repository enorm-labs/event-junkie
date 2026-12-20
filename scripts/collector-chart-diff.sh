#!/usr/bin/env bash
#
# collector-chart-diff.sh — what an `openobserve-collector` chart bump changes in our two collectors, and whether they still start.
#
# Usage:
#   scripts/collector-chart-diff.sh                  # old: origin/main's pin, new: the working tree's pin
#   scripts/collector-chart-diff.sh <old> <new>      # two chart versions, e.g. 0.9.2 0.10.0
#
# Requires: helm, yq, git, docker. Reaches charts.openobserve.ai and ghcr.io, writes only a temporary
# directory, and needs no cluster.
#
# **Why a render, and not the changelog.** Helm merges maps and replaces lists. A receiver or a
# pipeline the chart adds to its values arrives in our collectors with no change in this repository,
# and a change to a list we restate in `deploy/clusters/base/collector.yaml` is lost without an error.
# Only a render with our values shows either. #6162 added a `k8s_cluster` pipeline that way.
#
# For each release, `o2c` (the gateway) and `o2c-agent`, it renders the old chart with origin/main's
# values and the new chart with the working tree's values, and prints the diff. Then it runs
# `otelcol-contrib validate` on the new config, in the image the new chart renders. **A config the
# collector refuses stops both clusters' logs and metrics in one reconcile**, because the pins are in
# `base/`. The exit code is that of the render and the validation, and `validate-chart.yml` gates on it.
# The diff is for the reviewer to read.
#
# **Not covered**: the `postRenderers` patches in the HelmReleases, which `helm template` does not
# apply. The scrape-config patch carries its own `test` op, which fails the reconcile instead.
#
# The validation runs outside a cluster, so the container gets what the config checks for: a
# service-account token and a CA in PEM form (throwaway values), `/hostfs` and `/var/lib/otelcol`
# as empty directories, and the two environment variables the config reads.

set -euo pipefail

case "${1:-}" in
    -h | --help)
        awk '/^# Usage:/ { p = 1 } p && !/^#./ { exit } p { sub(/^# ?/, ""); print }' "$0"
        exit 0
        ;;
esac

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
readonly FILE=deploy/clusters/base/collector.yaml
readonly CHART=openobserve-collector
readonly CHART_REPO=https://charts.openobserve.ai

for tool in helm yq git docker openssl; do
    command -v "$tool" >/dev/null || {
        printf 'collector-chart-diff.sh: %s is required but not on PATH\n' "$tool" >&2
        exit 1
    }
done

# Under the checkout: Colima shares only $HOME with Docker, and macOS mktemp puts a bare -d under /var/folders.
mkdir -p "$REPO_ROOT/build/tmp"
WORK="$(mktemp -d "$REPO_ROOT/build/tmp/collector-chart-diff.XXXXXX")"
trap 'rm -rf "$WORK"' EXIT

git -C "$REPO_ROOT" show "origin/main:$FILE" >"$WORK/old-file.yaml"
cp "$REPO_ROOT/$FILE" "$WORK/new-file.yaml"

pin() {
    yq 'select(.kind == "HelmRelease" and .spec.releaseName == "o2c") | .spec.chart.spec.version' "$1"
}

OLD="${1:-$(pin "$WORK/old-file.yaml")}"
NEW="${2:-$(pin "$WORK/new-file.yaml")}"
printf '%s: %s -> %s\n' "$CHART" "$OLD" "$NEW"

for v in "$OLD" "$NEW"; do
    [[ -d "$WORK/chart-$v" ]] && continue
    mkdir -p "$WORK/chart-$v"
    helm pull "$CHART" --repo "$CHART_REPO" --version "$v" --untar --untardir "$WORK/chart-$v" >/dev/null
done

# What the container needs to pass validation outside a cluster.
mkdir -p "$WORK/sa"
printf 'validate\n' >"$WORK/sa/token"
openssl req -x509 -newkey ec -pkeyopt ec_paramgen_curve:P-256 -nodes -subj /CN=validate -days 1 \
    -keyout /dev/null -out "$WORK/sa/ca.crt" 2>/dev/null

render() { # <release> <version> <file> <out>
    yq "select(.kind == \"HelmRelease\" and .spec.releaseName == \"$1\") | .spec.values" "$3" >"$WORK/values-$1-$2.yaml"
    # The chart label changes on every bump and would make every diff non-empty.
    helm template "$1" "$WORK/chart-$2/$CHART" -f "$WORK/values-$1-$2.yaml" | grep -v -E '^[[:space:]]*helm\.sh/chart:' >"$4"
}

status=0
for release in o2c o2c-agent; do
    render "$release" "$OLD" "$WORK/old-file.yaml" "$WORK/$release-old.yaml"
    render "$release" "$NEW" "$WORK/new-file.yaml" "$WORK/$release-new.yaml"

    printf '\n===== %s: rendered diff, chart label left out\n' "$release"
    if diff -u "$WORK/$release-old.yaml" "$WORK/$release-new.yaml" >"$WORK/$release.diff"; then
        printf '(no change)\n'
    else
        tail -n +3 "$WORK/$release.diff"
    fi

    yq 'select(.kind == "OpenTelemetryCollector") | .spec.config' "$WORK/$release-new.yaml" >"$WORK/$release-config.yaml"
    image="$(yq 'select(.kind == "OpenTelemetryCollector") | .spec.image' "$WORK/$release-new.yaml")"

    printf '\n===== %s: otelcol validate (%s)\n' "$release" "$image"
    if docker run --rm -e K8S_NODE_NAME=validate -e OO_AUTH=validate \
        --tmpfs /hostfs --tmpfs /var/lib/otelcol \
        -v "$WORK/sa:/var/run/secrets/kubernetes.io/serviceaccount:ro" \
        -v "$WORK/$release-config.yaml:/config.yaml:ro" \
        "$image" validate --config=/config.yaml; then
        printf 'valid\n'
    else
        printf 'INVALID: the %s collector would refuse to start on chart %s\n' "$release" "$NEW"
        status=1
    fi
done

exit "$status"
