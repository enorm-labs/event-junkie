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

cd "$(dirname "$0")"
# shellcheck source=scripts/o2-forward.sh
source ../../scripts/o2-forward.sh
o2_apply_refuse_node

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

o2_apply_check_env "$environment"

WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"; o2_forward_stop' EXIT

# Generated, never hand-edited — the same rule the dashboards keep. Regenerating
# here means `--check` can never validate a file that differs from the generator.
# The committed `alerts.json` holds production's rules; the cluster gets its own
# environment's, which differ only in a rule's `staging_threshold` and `staging_promql` (#6951, #7434).
python3 gen_alerts.py >alerts.json
RULES="$WORK/alerts.json"
python3 gen_alerts.py --env "$environment" >"$RULES"
echo "rules: $(python3 -c 'import json,sys;print(len(json.load(open(sys.argv[1]))))' "$RULES") (from gen_alerts.py --env $environment)"

# The `record-only` destination stores this exact header, so `--diff` compares like with like.
o2_apply_connect "$environment"

# The healthchecks.io ping URL (#7929). It is a credential: never printed, and in the environment because
# an argument shows in `ps`. Empty when the cluster has no such Secret, and the helpers say so.
EJ_HEARTBEAT_URL="$(kubectl --context "$O2_CONTEXT" -n observability get secret openobserve-heartbeat \
    --ignore-not-found -o jsonpath='{.data.HEARTBEAT_URL}' | base64 -d)"
export EJ_HEARTBEAT_URL

# `alert_objects.py` holds the template and destination both scripts import, because two
# copies of the same expected object is the bug this whole check exists to catch.
if $diff_only; then
    python3 diff_alerts.py "$O2_AUTH" "$O2_BASE" "$ORG" "$RULES" "$environment"
    exit 0
fi

if $check_only; then
    python3 gen_alerts.py --failure-only >"$WORK/failure-only.txt"
    python3 check_alerts.py "$O2_AUTH" "$O2_BASE" "$RULES" "$WORK/failure-only.txt"
    exit 0
fi

# The apply reuses `diff_alerts.py`'s comparison to skip a rule that already matches,
# because a PUT restarts the rule's silence window (#3445).
python3 apply_alerts.py "$O2_AUTH" "$O2_BASE" "$ORG" "$RULES" "$environment"

cat <<EOF

Each firing but the heartbeat's mails alerts@event-junkie.de and lands as a row in the \`alert_history\` stream.
With \`scripts/ej.sh up $environment\` running:
  $O2_BASE/web/alerts        — the rules
  $O2_BASE/web/logs          — stream \`alert_history\`, one row per firing
EOF
