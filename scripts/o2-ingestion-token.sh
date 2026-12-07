#!/usr/bin/env bash
#
# o2-ingestion-token.sh — give one cluster's collectors an OpenObserve ingestion token, end to end (#5484).
#
# Usage:
#   scripts/o2-ingestion-token.sh <staging|production>             keep a token that still holds, else create one; switch, check
#   scripts/o2-ingestion-token.sh <staging|production> --rotate    a new token; switch, check, then disable the old one
#   scripts/o2-ingestion-token.sh <staging|production> --dry-run   only the checks that change nothing
#
# An ingestion token (`o2oi_…`) may use the OTLP ingest routes and nothing else: no search, no user or
# stream administration (#5326). The collectors send it as `Basic <name>:<token>`. OpenObserve
# generates the value, so nothing can pre-seed it: a rebuild runs this after OpenObserve is up.
#
# OpenObserve 1.1.2 offers no DELETE and no rotate route for a token, only create, list and
# enable/disable. So a rotation creates a token under a new name, `collectors-<UTC minute>`, and
# disables the old one once the collectors run on the new one.
#
# The Keychain item <context>-o2-ingestion-token holds `<name>:<token>`. Without --rotate, a
# token the item names that OpenObserve lists, enabled, with that value, is kept. Otherwise a new one
# is created: this is also the rebuild case, where the new OpenObserve lists no such token.
#
# Then `cluster-secrets.sh` writes both `openobserve-collector-auth` copies, the collector pods are
# replaced, and the run requires new Ready pods, no Unauthorized in their logs and new rows in
# "default". The root login it uses comes from the Keychain and must answer 200 first.
#
# No token reaches an argument list but one: `security add-generic-password -w`, as in
# cluster-secrets.sh. curl reads the root header from a file in a 0700 temp dir.
#
# Every OpenObserve call, the row count included, goes through one forward. Without one on 5080
# (staging) or 25080 (production), the script starts it. EJ_KUBE_CONTEXT names another context, and
# then EJ_O2_PORT must name a free port: the script starts its own forward there and refuses a port that
# answers, so a forward to the running cluster cannot take a rebuild's token (rebuild-node.sh --next).
# EJ_CLUSTER_SECRETS replaces the script it calls, and EJ_SETTLE_SECONDS (60) and EJ_POLL_SECONDS (3)
# the waits, for o2-ingestion-token-test.sh.
#
# Requires: the WireGuard tunnel, kubectl, jq, curl, base64, security (macOS).

set -euo pipefail

case "${1:-}" in
    -h | --help)
        awk '/^# Usage:/ { p = 1 } p && !/^#./ { exit } p { sub(/^# ?/, ""); print }' "$0"
        exit 0
        ;;
esac

die() {
    echo "o2-ingestion-token: $*" >&2
    exit 1
}

ENV="${1:-}"
case "$ENV" in
    staging) PORT=5080 ;;
    production) PORT=25080 ;;
    *) die "expected staging or production, got '${ENV}'" ;;
esac
MODE=ensure
case "${2:-}" in
    "") ;;
    --rotate) MODE=rotate ;;
    --dry-run) MODE=dry-run ;;
    *) die "unknown argument '$2'" ;;
esac
[ $# -le 2 ] || die "too many arguments"

for tool in kubectl jq curl base64 security; do
    command -v "$tool" >/dev/null || die "needs $tool"
done

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
CLUSTER_SECRETS="${EJ_CLUSTER_SECRETS:-$REPO_ROOT/scripts/cluster-secrets.sh}"
SETTLE="${EJ_SETTLE_SECONDS:-60}"
POLL="${EJ_POLL_SECONDS:-3}"
CTX="${EJ_KUBE_CONTEXT:-event-junkie-$ENV}"
OWN_FORWARD=""
if [ -n "${EJ_O2_PORT:-}" ]; then
    PORT="$EJ_O2_PORT"
    OWN_FORWARD=1
elif [ "$CTX" != "event-junkie-$ENV" ]; then
    die "EJ_KUBE_CONTEXT=$CTX needs EJ_O2_PORT, a free port for a forward of its own"
fi
EMAIL=hello@event-junkie.de
ROOT_ITEM="event-junkie-$ENV-o2-root-password"
# Per context, so the second pair of rebuild-node.sh --next never overwrites the running cluster's copy.
ITEM="$CTX-o2-ingestion-token"
BASE="http://localhost:$PORT"
API="$BASE/api/default/ingestion-tokens"
COLLECTORS="app.kubernetes.io/managed-by=opentelemetry-operator"

k() { kubectl --context "$CTX" --request-timeout=20s "$@"; }

umask 077
WORK="$(mktemp -d)"
FORWARD=""
# The only Secrets this script writes, so a Keychain without the other items can still run it.
ONLY="observability/openobserve-collector-auth observability-agent/openobserve-collector-auth"
# What a stop leaves behind, set as the run passes each point of no return.
STAGE=""
cleanup() {
    local code=$?
    [ -z "$FORWARD" ] || kill "$FORWARD" 2>/dev/null || true
    rm -rf "$WORK"
    [ "$code" -ne 0 ] || return 0
    case "$STAGE" in
        keychain)
            echo "o2-ingestion-token: the Keychain holds the new token; the cluster may not. Finish with:" >&2
            echo "  export EJ_KUBE_CONTEXT=$CTX EJ_ONLY_SECRETS='$ONLY'" >&2
            echo "  scripts/cluster-secrets.sh $ENV && scripts/cluster-secrets.sh $ENV --check" >&2
            echo "  kubectl --context $CTX -n observability delete pod -l $COLLECTORS" >&2
            echo "  kubectl --context $CTX -n observability-agent delete pod -l $COLLECTORS" >&2
            ;;
        switched)
            echo "o2-ingestion-token: the collectors run on the new token; a check after the switch failed." >&2
            echo "o2-ingestion-token: docs/ops/SECRETS.md § openobserve-collector-auth has the checks." >&2
            ;;
    esac
}
trap cleanup EXIT

if curl -s -o /dev/null --max-time 3 "$BASE/healthz"; then
    [ -z "$OWN_FORWARD" ] || die "port $PORT answers already, so a forward to $CTX cannot be told from it; nothing has changed"
else
    # kubectl itself, not the k function: a backgrounded function is a subshell, and `kill $FORWARD` would leave its kubectl running.
    kubectl --context "$CTX" -n observability port-forward svc/openobserve-openobserve-standalone "$PORT:5080" >/dev/null 2>&1 &
    FORWARD=$!
    for _ in 1 2 3 4 5 6 7 8 9 10; do
        curl -s -o /dev/null --max-time 2 "$BASE/healthz" && break
        sleep 1
    done
fi

PW="$(security find-generic-password -s "$ROOT_ITEM" -w 2>/dev/null | tr -d '\n')" || die "no Keychain item $ROOT_ITEM"
[ -n "$PW" ] || die "the Keychain item $ROOT_ITEM is empty"
printf 'Authorization: Basic %s\n' "$(printf '%s:%s' "$EMAIL" "$PW" | base64 | tr -d '\n')" >"$WORK/root"
unset PW
code="$(curl -s -o /dev/null -w '%{http_code}' --max-time 10 -H "@$WORK/root" "$BASE/api/default/streams" || true)"
[ "$code" = 200 ] || die "the root password answers $code on $BASE, not 200. Either the forward on $PORT reaches the other cluster, or $ROOT_ITEM is stale; nothing has changed"
echo "o2-ingestion-token: the root password logs in on $CTX"

code="$(curl -s -o "$WORK/list" -w '%{http_code}' --max-time 10 -H "@$WORK/root" "$API" || true)"
[ "$code" = 200 ] || die "listing the ingestion tokens answers $code, not 200; nothing has changed"

# The Keychain credential's name, and whether OpenObserve lists it, enabled, with that value.
OLD_NAME=""
KEEP=""
if CRED="$(security find-generic-password -s "$ITEM" -w 2>/dev/null | tr -d '\n')" && [ -n "$CRED" ]; then
    OLD_NAME="${CRED%%:*}"
    if CRED="$CRED" jq -e '.data[] | select(.enabled and (.name + ":" + .token) == env.CRED)' "$WORK/list" >/dev/null; then
        KEEP=1
    fi
fi
unset CRED
case "$OLD_NAME/$KEEP" in
    /) echo "o2-ingestion-token: the Keychain holds no token for $ENV" ;;
    */1) echo "o2-ingestion-token: the Keychain token $OLD_NAME is enabled on $CTX" ;;
    *) echo "o2-ingestion-token: the Keychain token $OLD_NAME is not an enabled token on $CTX" ;;
esac

if [ "$MODE" = dry-run ]; then
    echo "o2-ingestion-token: dry run, nothing changed"
    exit 0
fi

if [ "$MODE" = ensure ] && [ -n "$KEEP" ]; then
    echo "o2-ingestion-token: keeping $OLD_NAME"
else
    NAME="collectors-$(date -u +%Y%m%d%H%M)"
    jq -e --arg n "$NAME" '.data[] | select(.name == $n)' "$WORK/list" >/dev/null &&
        die "a token named $NAME exists already; run again in a minute"
    code="$(jq -n --arg n "$NAME" '{name: $n, description: "OTel collectors, ingestion only (#5484)"}' |
        curl -s -o "$WORK/created" -w '%{http_code}' --max-time 20 -X POST -H "@$WORK/root" \
            -H 'Content-Type: application/json' --data @- "$API" || true)"
    [ "$code" = 200 ] || die "creating $NAME answers $code, not 200; nothing has changed"
    TOKEN="$(jq -r '.data.token // empty' "$WORK/created")"
    [[ "$TOKEN" == o2oi_* ]] || die "OpenObserve created $NAME but returned no o2oi_ token. Disable it in IAM > Ingestion Tokens"
    STAGE=keychain
    security add-generic-password -U -a "${USER:-$(id -un)}" -s "$ITEM" -w "$NAME:$TOKEN"
    unset TOKEN
    echo "o2-ingestion-token: created $NAME, and the Keychain holds it"
fi

EJ_KUBE_CONTEXT="$CTX" EJ_ONLY_SECRETS="$ONLY" "$CLUSTER_SECRETS" "$ENV" >/dev/null
EJ_KUBE_CONTEXT="$CTX" EJ_ONLY_SECRETS="$ONLY" "$CLUSTER_SECRETS" "$ENV" --check | tail -1

# Pod uids before the delete, so the wait below sees the replacements and not the pods it deleted.
uids() { k -n "$1" get pods -l "$COLLECTORS" -o jsonpath='{range .items[*]}{.metadata.uid}{"\n"}{end}'; }
before="$(
    uids observability
    uids observability-agent
)"
for ns in observability observability-agent; do
    k -n "$ns" delete pod -l "$COLLECTORS" --wait=false >/dev/null
done

# Ready means every collector pod is new, and every container in it reports ready.
collectors_ready() {
    local ns line
    for ns in observability observability-agent; do
        line="$(k -n "$ns" get pods -l "$COLLECTORS" -o jsonpath='{range .items[*]}{.metadata.uid}{" "}{.status.containerStatuses[*].ready}{"\n"}{end}')"
        [ -n "$line" ] || return 1
        while read -r uid ready; do
            if grep -qxF "$uid" <<<"$before" || [ -z "$ready" ] || [[ "$ready" == *false* ]]; then
                return 1
            fi
        done <<<"$line"
    done
}
for _ in $(seq 1 60); do
    collectors_ready && break
    sleep "$POLL"
done
collectors_ready || die "the collectors are not all new and Ready after the switch"
STAGE=switched
echo "o2-ingestion-token: both collectors restarted and Ready"

since=$(($(date +%s) * 1000000))
sleep "$SETTLE"
refused=0
for ns in observability observability-agent; do
    for pod in $(k -n "$ns" get pods -l "$COLLECTORS" -o name); do
        n="$(k -n "$ns" logs "$pod" 2>/dev/null | grep -c -i unauthorized || true)"
        refused=$((refused + n))
    done
done
[ "$refused" -eq 0 ] || die "$refused Unauthorized line(s) in the collector logs since the switch"
jq -n --argjson s "$since" --argjson e "$(($(date +%s) * 1000000 + 1000000))" \
    '{query: {sql: "SELECT count(*) AS n FROM \"default\"", start_time: $s, end_time: $e}}' |
    curl -s -o "$WORK/rows" --max-time 30 -X POST -H "@$WORK/root" -H 'Content-Type: application/json' \
        --data @- "$BASE/api/default/_search" || true
rows="$(jq -r '.hits[0].n // empty' "$WORK/rows" 2>/dev/null)" || rows=""
[[ "$rows" =~ ^[0-9]+$ ]] || die "the search gave no row count for the ${SETTLE}s after the switch"
[ "$rows" -gt 0 ] || die "no rows in \"default\" in the ${SETTLE}s after the switch"
echo "o2-ingestion-token: no Unauthorized in the collector logs, $rows row(s) since the switch"

# A rotation leaves the old token enabled until the new one is proven, then disables it.
if [ "$MODE" = rotate ] && [ -n "$OLD_NAME" ] && jq -e --arg n "$OLD_NAME" '.data[] | select(.name == $n and .enabled)' "$WORK/list" >/dev/null; then
    code="$(curl -s -o /dev/null -w '%{http_code}' --max-time 20 -X PATCH -H "@$WORK/root" \
        -H 'Content-Type: application/json' --data '{"enabled":false}' "$API/$OLD_NAME" || true)"
    [ "$code" = 200 ] || die "disabling $OLD_NAME answers $code, not 200. Disable it in IAM > Ingestion Tokens"
    echo "o2-ingestion-token: disabled $OLD_NAME"
fi
STAGE=""
echo "o2-ingestion-token: the collectors on $CTX ingest with their own token. Copy it to the password manager with:"
printf '  security find-generic-password -s %s -w | tr -d %s | pbcopy\n' "$ITEM" "'\\n'"
