#!/usr/bin/env bash
#
# o2-forward.sh — reach an environment's OpenObserve through the forward `scripts/ej.sh up` holds.
#
# Usage:
#   source scripts/o2-forward.sh; o2_forward <staging|production>   # sets O2_BASE and O2_CONTEXT
#   scripts/o2-forward.sh <staging|production>                       # prints the URL; reaches nothing
#
# Sourced by o2-query.sh and deploy/alerts/apply.sh. The forward is 5080 for staging and 25080 for
# production, the ports ej.sh uses. When nothing answers there, `o2_forward` starts its own
# `kubectl port-forward` through the context event-junkie-<environment>. The caller stops it with
# `o2_forward_stop` in its EXIT trap. The credential stays with each caller: the two read different
# Secret keys.

o2_port() {
    case "$1" in
        staging) echo 5080 ;;
        production) echo 25080 ;;
        *) return 1 ;;
    esac
}

# Sets O2_BASE, O2_CONTEXT and, when it starts a forward, O2_FORWARD to its pid.
o2_forward() {
    local port
    port="$(o2_port "$1")" || {
        echo "o2-forward: unknown environment '$1'" >&2
        return 2
    }
    O2_CONTEXT="event-junkie-$1"
    O2_BASE="http://127.0.0.1:$port"
    O2_FORWARD=""
    curl -s -o /dev/null --max-time 3 "$O2_BASE/healthz" && return 0
    kubectl --context "$O2_CONTEXT" -n observability port-forward svc/openobserve-openobserve-standalone "$port:5080" >/dev/null 2>&1 &
    O2_FORWARD=$!
    for _ in 1 2 3 4 5 6 7 8 9 10; do
        curl -s -o /dev/null --max-time 2 "$O2_BASE/healthz" && return 0
        sleep 1
    done
    return 0
}

o2_forward_stop() {
    [ -z "${O2_FORWARD:-}" ] || kill "$O2_FORWARD" 2>/dev/null || true
}

[ "${BASH_SOURCE[0]}" = "$0" ] || return 0

set -euo pipefail
case "${1:-}" in
    -h | --help)
        awk '/^# Usage:/ { p = 1 } p && !/^#./ { exit } p { sub(/^# ?/, ""); print }' "$0"
        exit 0
        ;;
esac
port="$(o2_port "${1:-}")" || {
    echo "o2-forward: expected staging or production, got '${1:-}'" >&2
    exit 2
}
echo "http://127.0.0.1:$port"
