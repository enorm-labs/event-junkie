#!/usr/bin/env bash
#
# guard-bash-test.sh — assert which commands guard-bash.sh refuses, asks about and lets through.
#
# Feeds fabricated PreToolUse JSON to the hook. A rule must match its command in any position of a command line and in
# the forms a permission rule misses, and never a command that only quotes the words (#5140, #6600).
#
# Usage: scripts/guard-bash-test.sh — reaches no network, writes nothing.

set -euo pipefail

case "${1:-}" in
    -h | --help)
        awk '/^# Usage:/ { p = 1 } p && !/^#./ { exit } p { sub(/^# ?/, ""); print }' "$0"
        exit 0
        ;;
esac

HOOK="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/guard-bash.sh"
FAILED=0

verdict() {
    local status=0 out
    out="$(python3 -c 'import json, sys; print(json.dumps({"tool_name": "Bash", "tool_input": {"command": sys.argv[1]}}))' "$1" |
        "$HOOK" 2>/dev/null)" || status=$?
    if [ "$status" -eq 2 ]; then
        echo refused
    elif [[ "$out" == *'"permissionDecision": "ask"'* ]]; then
        echo asked
    else
        echo allowed
    fi
}

expect() {
    local want="$1" command="$2" got
    got="$(verdict "$command")"
    if [ "$got" != "$want" ]; then
        echo "FAIL: expected $want, got $got: $command"
        FAILED=1
    fi
}

expect refused './gradlew --stop'
expect refused 'gradle --stop'
expect refused 'cd ../event-junkie-5140 && ./gradlew --stop'
expect refused './gradlew --stop; ./gradlew build'
expect refused '/Users/someone/repo/gradlew -q --stop'
expect allowed './gradlew build detektMain detektTest -PwarningsAsErrors'
expect allowed './gradlew --no-daemon :events-importer:detekt'
expect allowed "git commit -m 'never run gradlew --stop'"
expect allowed 'grep -n "gradlew --stop" docs/ops/TROUBLESHOOTING.md'
expect allowed 'echo --stop'

expect asked 'tofu apply'
expect asked 'tofu -chdir=infra/environments/staging apply -auto-approve'
expect asked 'cd infra && tofu apply plan.out'
expect asked 'tofu -chdir=infra/bootstrap plan'
expect asked 'tofu destroy -target=hcloud_server.x'
expect asked 'tofu import hcloud_server.x 1'
expect allowed 'tofu -chdir=infra/bootstrap init -backend=false'
expect allowed 'tofu -chdir=infra/bootstrap validate'
expect allowed 'tofu fmt -recursive -check -diff infra'
expect allowed "git commit -m 'never run tofu apply'"

expect asked 'infra/apply.sh staging'
expect asked 'bash infra/apply.sh staging --allow-replace'
expect asked 'cd infra && ./apply.sh staging'
expect allowed 'cat infra/apply.sh'

expect asked 'helm upgrade --install ej deploy/charts/event-junkie'
expect asked 'helm --kube-context k3d-event-junkie install ej ./chart'
expect asked 'helm uninstall ej'
expect asked 'helm rollback ej 3'
expect asked 'helm test ej'
expect asked 'rtk helm upgrade ej ./chart'
expect asked 'env KUBECONFIG=/tmp/k tofu -chdir=infra/bootstrap apply'
expect allowed 'helm template ej deploy/charts/event-junkie'
expect allowed 'helm lint deploy/charts/event-junkie'
expect allowed 'helm unittest deploy/charts/event-junkie'

for script in cluster-secrets cutover node-reboot rebuild-node rotate-o2-root o2-ingestion-token; do
    expect asked "scripts/$script.sh"
    expect asked "./scripts/$script.sh --help"
    expect asked "bash scripts/$script.sh staging"
    expect asked "/Users/someone/repo/scripts/$script.sh production"
    expect allowed "scripts/$script-test.sh"
    expect allowed "shellcheck scripts/$script.sh"
done

echo '{"tool_name": "Bash"' | "$HOOK" || {
    echo "FAIL: unreadable JSON must be allowed"
    FAILED=1
}

[ "$FAILED" -eq 0 ] && echo "guard-bash: all cases pass"
exit "$FAILED"
