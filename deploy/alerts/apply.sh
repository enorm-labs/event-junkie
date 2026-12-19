#!/usr/bin/env bash
#
# Push the #271 alert rules and their e-mail route (#877) into OpenObserve, or check that they can fire at all.
#
# Alerts are API objects, not Kubernetes ones, so Flux cannot reconcile them —
# the same seam `../dashboards/apply.sh` sits on, with the same consequence:
# nothing in the cluster notices if somebody edits a rule in the UI, and nothing
# restores these after a node rebuild unless this is run. CLUSTER_BOOTSTRAP.md is
# what has to remember.
#
# It reaches OpenObserve through the forward `scripts/ej.sh up` holds (5080 staging, 25080 production),
# or starts one through the kube context when none answers (`scripts/o2-forward.sh`). The Python
# helpers run here, against that port. Nothing goes to the node and no mode opens SSH (#6265).
#
# Usage:
#   ./apply.sh [--env staging|production]             # create or update each rule in alerts.json that differs
#   ./apply.sh [--env staging|production] --check     # evaluate each rule's query, change nothing
#   ./apply.sh [--env staging|production] --diff      # compare the cluster's rules to alerts.json, change nothing
#
# `--env` defaults to staging. `--check` is the one to run after editing `gen_alerts.py`, and it answers a
# question the UI does not: whether the query returns anything at all. A rule
# whose PromQL matches no series never fires and looks exactly like health.
#
# `--diff` answers a DIFFERENT question, and the two are easy to confuse: whether
# what is running is what this repository says. `--check` evaluates the generated
# file's queries, so it stays green while the cluster runs something else entirely
# — which is precisely what happened for 26 hours after `ej-site-down` was fixed
# (#702). Run it after a deploy, and whenever an alert's behaviour surprises you.
set -euo pipefail

case "${1:-}" in
    -h | --help)
        awk '/^# Usage:/ { p = 1 } p && !/^#./ { exit } p { sub(/^# ?/, ""); print }' "$0"
        exit 0
        ;;
esac

# `EJ_NODE` selected the cluster before #6265. A caller that still sets it may mean production, and
# the default here is staging: refuse rather than write to the wrong cluster (#880).
if [ -n "${EJ_NODE:-}" ]; then
    echo "apply.sh: EJ_NODE no longer selects the cluster; unset it and pass --env staging or --env production" >&2
    exit 2
fi

readonly ORG="${EJ_O2_ORG:-default}"

environment=staging
check_only=false
diff_only=false
while [ $# -gt 0 ]; do
    case "$1" in
        --check) check_only=true ;;
        --diff) diff_only=true ;;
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

WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"; o2_forward_stop' EXIT

# Generated, never hand-edited — the same rule the dashboards keep. Regenerating
# here means `--check` can never validate a file that differs from the generator.
# The committed `alerts.json` holds production's rules; the cluster gets its own
# environment's, which differ only in a rule's `staging_threshold` (#6951).
python3 gen_alerts.py >alerts.json
RULES="$WORK/alerts.json"
python3 gen_alerts.py --env "$environment" >"$RULES"
echo "rules: $(python3 -c 'import json,sys;print(len(json.load(open(sys.argv[1]))))' "$RULES") (from gen_alerts.py --env $environment)"

o2_forward "$environment"
echo "cluster: $O2_CONTEXT ($O2_BASE)"

# The credentials live in the flux-system copy of the Secret, NOT the observability
# one. This header is the exact value the `record-only` destination stores, so
# `--diff` compares like with like. Reaching for the wrong copy produces a flat 401
# that reads like a wrong password. Read into a variable, never printed or written.
AUTH="$(kubectl --context "$O2_CONTEXT" -n flux-system get secret openobserve-credentials \
    -o jsonpath='{.data.O2_BASIC_AUTH_HEADER}' | base64 -d)" || AUTH=""
if [ -z "$AUTH" ]; then
    echo "apply.sh: could not read flux-system/openobserve-credentials through $O2_CONTEXT" >&2
    exit 1
fi

# `alert_objects.py` holds the template and destination both scripts import, because two
# copies of the same expected object is the bug this whole check exists to catch.
if $diff_only; then
    python3 diff_alerts.py "$AUTH" "$O2_BASE" "$ORG" "$RULES" "$environment"
    exit 0
fi

if $check_only; then
    python3 gen_alerts.py --failure-only >"$WORK/failure-only.txt"
    python3 check_alerts.py "$AUTH" "$O2_BASE" "$RULES" "$WORK/failure-only.txt"
    exit 0
fi

# The apply reuses `diff_alerts.py`'s comparison to skip a rule that already matches,
# because a PUT restarts the rule's silence window (#3445).
python3 apply_alerts.py "$AUTH" "$O2_BASE" "$ORG" "$RULES" "$environment"

cat <<EOF

Each firing mails alerts@event-junkie.de and lands as a row in the \`alert_history\` stream.
With \`scripts/ej.sh up $environment\` running:
  $O2_BASE/web/alerts        — the rules
  $O2_BASE/web/logs          — stream \`alert_history\`, one row per firing
EOF
