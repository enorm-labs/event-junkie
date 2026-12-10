#!/usr/bin/env bash
#
# Import (or re-import) this directory's OpenObserve dashboards, and check their panels return data.
#
# OpenObserve dashboards are API objects, not Kubernetes ones, so Flux cannot reconcile them and
# this is the seam where GitOps stops. The JSON next to this script is the source of truth; this is
# what pushes it. Re-running replaces rather than duplicates — see import_dashboard.py for why that
# is matched on title.
#
# It reaches OpenObserve through the forward `scripts/ej.sh up` holds (5080 staging, 25080 production),
# or starts one through the kube context when none answers (`scripts/o2-forward.sh`). There is no
# ingress route to OpenObserve, deliberately. The Python helpers run here, against that port, and no
# mode opens SSH (#6288), as ../alerts/apply.sh.
#
# Usage:
#   ./apply.sh [--env staging|production]               # import every *.json here
#   ./apply.sh [--env staging|production] --check       # validate every panel query returns data, change nothing
#   ./apply.sh [--env staging|production] --diff        # compare the cluster's copies to these files, change nothing
#   ./apply.sh [--env staging|production] other.json    # just one of them, for iterating
#
# `--env` defaults to staging.
#
# Three checks, three questions, and no two of them substitute for each other. `--check` asks
# whether the panels in THIS FILE would return data, `--diff` asks whether the cluster is running
# this file at all, and `lint_dashboard.py` — which runs unconditionally, below — asks whether
# OpenObserve can DRAW what the other two are validating. The alerts directory grew the first pair
# for the same reason; see ../alerts/diff_alerts.py and #702. The third is #969, where every query
# returned data and five panels still rendered nothing.
set -euo pipefail

case "${1:-}" in
    -h | --help)
        awk '/^# Usage:/ { p = 1 } p && !/^#./ { exit } p { sub(/^# ?/, ""); print }' "$0"
        exit 0
        ;;
esac

# `EJ_NODE` selected the cluster before #6288. Both environments run an OpenObserve and the default
# is staging, so a caller that still sets it may mean production: refuse rather than write to the
# wrong cluster (#880).
if [ -n "${EJ_NODE:-}" ]; then
    echo "apply.sh: EJ_NODE no longer selects the cluster; unset it and pass --env staging or --env production" >&2
    exit 2
fi

readonly ORG="${EJ_O2_ORG:-default}"

environment=staging
check_only=false
diff_only=false
named=""
while [ $# -gt 0 ]; do
    case "$1" in
        --check) check_only=true ;;
        --diff) diff_only=true ;;
        --env)
            environment="${2:-}"
            shift
            ;;
        --env=*) environment="${1#--env=}" ;;
        *.json) named="$1" ;;
        *)
            echo "unknown argument: $1" >&2
            exit 2
            ;;
    esac
    shift
done

if $check_only && $diff_only; then
    echo "--check and --diff answer different questions; run them one at a time" >&2
    exit 2
fi

cd "$(dirname "$0")"
# shellcheck source=scripts/o2-forward.sh
source ../../scripts/o2-forward.sh
o2_port "$environment" >/dev/null || {
    echo "apply.sh: --env takes staging or production, got '$environment'" >&2
    exit 2
}

# **Every dashboard in this directory, unless one is named.** With a second dashboard the file that
# is not named is the one that drifts, which is the failure `--diff` exists to catch reintroduced by
# having somewhere for it to hide. Naming one is still supported, for iterating on it.
files=()
if [ -n "$named" ]; then
    files=("$named")
else
    for f in *.json; do files+=("$f"); done
fi

for file in "${files[@]}"; do
    [ -f "$file" ] || {
        echo "no such dashboard file: $file" >&2
        exit 2
    }
done

# Static, offline, and BEFORE the network — it runs for `--check` and `--diff` too, so there is no
# invocation that reaches a cluster without it, and every file is linted before any of them is
# pushed. This is the check `--check` is not: it validates what OpenObserve will DRAW, where
# `--check` validates what the queries RETURN. #969 was five panels typed `stat` whose queries all
# returned data, on a grid a quarter of the right width; `--check` was green for both. It also reads
# the JSON, so a parse error surfaces here.
for file in "${files[@]}"; do
    python3 lint_dashboard.py "$file" || exit $?
done

trap 'o2_forward_stop' EXIT
o2_forward "$environment"
echo "cluster: $O2_CONTEXT ($O2_BASE)"

# The header lives in the flux-system copy of openobserve-credentials, NOT the observability one,
# which holds only the four keys the chart itself reads. Reaching for the observability copy
# produces a flat 401 that reads like a wrong password. Read into a variable, never printed or written.
AUTH="$(kubectl --context "$O2_CONTEXT" -n flux-system get secret openobserve-credentials \
    -o jsonpath='{.data.O2_BASIC_AUTH_HEADER}' | base64 -d)" || AUTH=""
if [ -z "$AUTH" ]; then
    echo "apply.sh: could not read flux-system/openobserve-credentials through $O2_CONTEXT" >&2
    exit 1
fi

status=0
for file in "${files[@]}"; do
    echo
    echo "dashboard: $(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["title"])' "$file")  (from $file)"
    if $diff_only; then
        python3 diff_dashboard.py "$AUTH" "$O2_BASE" "$ORG" "$file" || status=1
    elif $check_only; then
        # check_panels.py takes no org: it queries Prometheus endpoints, which are org-scoped in the
        # URL the script builds for itself.
        python3 check_panels.py "$AUTH" "$O2_BASE" "$file" || status=1
    else
        python3 import_dashboard.py "$AUTH" "$O2_BASE" "$ORG" "$file" || status=1
    fi
done

if ! $check_only && ! $diff_only; then
    cat <<EOF

With \`scripts/ej.sh up $environment\` running:
  $O2_BASE/web/dashboards
EOF
fi

exit $status
