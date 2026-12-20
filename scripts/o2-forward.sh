#!/usr/bin/env bash
#
# o2-forward.sh — reach an environment's OpenObserve through the forward `scripts/ej.sh up` holds.
#
# Usage:
#   source scripts/o2-forward.sh; o2_forward <staging|production>   # sets O2_BASE and O2_CONTEXT
#   source scripts/o2-forward.sh; o2_apply_connect <staging|production>   # also sets O2_AUTH
#   scripts/o2-forward.sh <staging|production>                       # prints the URL; reaches nothing
#
# Sourced by o2-query.sh and each deploy/*/apply.sh. The forward is 5080 for staging and 25080 for
# production, the ports ej.sh uses. When nothing answers there, `o2_forward` starts its own
# `kubectl port-forward` through the context event-junkie-<environment>. The caller stops it with
# `o2_forward_stop` in its EXIT trap. The `o2_apply_*` functions are for the apply.sh scripts only:
# o2-query.sh reads a different Secret.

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

# A caller that still sets `EJ_NODE` to select the cluster may mean production, and the default is
# staging: refuse rather than write to the wrong cluster (#880).
o2_apply_refuse_node() {
    [ -n "${EJ_NODE:-}" ] || return 0
    echo "apply.sh: EJ_NODE no longer selects the cluster; unset it and pass --env staging or --env production" >&2
    exit 2
}

o2_apply_check_env() {
    o2_port "$1" >/dev/null && return 0
    echo "apply.sh: --env takes staging or production, got '$1'" >&2
    exit 2
}

# Opens the forward and sets O2_AUTH, which is never printed or written. The header is in the
# flux-system copy of the Secret. The observability copy gives a 401 that reads like a wrong password.
o2_apply_connect() {
    o2_forward "$1"
    echo "cluster: $O2_CONTEXT ($O2_BASE)"
    O2_AUTH="$(kubectl --context "$O2_CONTEXT" -n flux-system get secret openobserve-credentials \
        -o jsonpath='{.data.O2_BASIC_AUTH_HEADER}' | base64 -d)" || O2_AUTH=""
    [ -z "$O2_AUTH" ] || return 0
    echo "apply.sh: could not read flux-system/openobserve-credentials through $O2_CONTEXT" >&2
    exit 1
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
