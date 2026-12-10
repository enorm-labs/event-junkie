#!/usr/bin/env bash
#
# Apply this directory's per-stream OpenObserve settings, or check the cluster against them (#2393).
#
# A stream's retention is an API setting, not a Kubernetes object, so Flux cannot reconcile it.
# `streams.json` is the source of truth; this pushes it. OpenObserve creates a stream on its first
# row, so a stream that does not exist yet is refused, not created: apply again after the collector
# has written to it.
#
# It reaches OpenObserve through the forward `scripts/ej.sh up` holds (5080 staging, 25080 production),
# or starts one through the kube context when none answers (`scripts/o2-forward.sh`), and runs
# `apply_streams.py` here. No mode opens SSH (#6288), as ../alerts/apply.sh.
#
# Usage:
#   deploy/streams/apply.sh [--env staging|production]           # set every stream in streams.json
#   deploy/streams/apply.sh [--env staging|production] --check   # compare the cluster's settings, change nothing
#
# `--env` defaults to staging. A retention above 14 days is a privacy claim: only a stream that holds
# no personal data may have one, and docs/LEGAL.md §7.5 names each. The `o2` bucket's 90-day
# lifecycle rule (infra/bootstrap/storage.tf) is the ceiling: a longer retention loses files under
# the index.
set -euo pipefail

case "${1:-}" in
    -h | --help)
        awk '/^# Usage:/ { p = 1 } p && !/^#./ { exit } p { sub(/^# ?/, ""); print }' "$0"
        exit 0
        ;;
esac

# `EJ_NODE` selected the cluster before #6288. A caller that still sets it may mean production, and
# the default here is staging: refuse rather than write to the wrong cluster (#880).
if [ -n "${EJ_NODE:-}" ]; then
    echo "apply.sh: EJ_NODE no longer selects the cluster; unset it and pass --env staging or --env production" >&2
    exit 2
fi

readonly ORG="${EJ_O2_ORG:-default}"

environment=staging
mode=apply
while [ $# -gt 0 ]; do
    case "$1" in
        --check) mode=check ;;
        --env)
            environment="${2:-}"
            shift
            ;;
        --env=*) environment="${1#--env=}" ;;
        *)
            echo "unknown argument: $1" >&2
            exit 2
            ;;
    esac
    shift
done

cd "$(dirname "$0")"
# shellcheck source=scripts/o2-forward.sh
source ../../scripts/o2-forward.sh
o2_port "$environment" >/dev/null || {
    echo "apply.sh: --env takes staging or production, got '$environment'" >&2
    exit 2
}

trap 'o2_forward_stop' EXIT
o2_forward "$environment"
echo "cluster: $O2_CONTEXT ($O2_BASE)"

# The flux-system copy of the Secret holds O2_BASIC_AUTH_HEADER; ../alerts/apply.sh says why.
# Read into a variable, never printed or written.
AUTH="$(kubectl --context "$O2_CONTEXT" -n flux-system get secret openobserve-credentials \
    -o jsonpath='{.data.O2_BASIC_AUTH_HEADER}' | base64 -d)" || AUTH=""
if [ -z "$AUTH" ]; then
    echo "apply.sh: could not read flux-system/openobserve-credentials through $O2_CONTEXT" >&2
    exit 1
fi

python3 apply_streams.py "$AUTH" "$O2_BASE" "$ORG" streams.json "$mode"
