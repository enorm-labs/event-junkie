#!/usr/bin/env bash
#
# o2-ingestion-token-test.sh — assert what `o2-ingestion-token.sh` creates, keeps, disables and refuses,
# against a fabricated Keychain, cluster and OpenObserve.
#
# The fake `curl` keeps the root password and a token list in files and answers like OpenObserve 1.1.2:
# list, create and enable/disable, and 200 or 401 for the root header. Fakes for `security` and `kubectl`
# keep a Keychain and the collector pods. `cluster-secrets.sh` and `o2-query.sh` are replaced by
# recorders. No token may reach the output or any fake's argument log.
#
# Usage: scripts/o2-ingestion-token-test.sh — reaches no network, writes only under a temp dir it removes.

set -euo pipefail

case "${1:-}" in
    -h | --help)
        awk '/^# Usage:/ { p = 1 } p && !/^#./ { exit } p { sub(/^# ?/, ""); print }' "$0"
        exit 0
        ;;
esac

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SCRIPT="$REPO_ROOT/scripts/o2-ingestion-token.sh"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
BIN="$WORK/bin"
export FAKE="$WORK/state"
mkdir -p "$BIN" "$FAKE/kc"
export PATH="$BIN:$PATH" EJ_SETTLE_SECONDS=0 EJ_POLL_SECONDS=0
export EJ_CLUSTER_SECRETS="$BIN/cluster-secrets"
ITEM=event-junkie-staging-o2-ingestion-token
# Quotes and a dollar sign, so a password pasted into a command line would break it.
# shellcheck disable=SC2016
ROOT='zq9x-root "pass" $word'

cat >"$BIN/security" <<'EOF'
#!/usr/bin/env bash
cmd="$1"
shift
while [ $# -gt 0 ]; do
    case "$1" in
        -s) item="$2"; shift ;;
        -w) if [ "$cmd" = add-generic-password ]; then value="$2"; shift; else print=1; fi ;;
        -a) shift ;;
        -U) update=1 ;;
    esac
    shift
done
echo "$cmd $item" >>"$FAKE/security.log"
case "$cmd" in
    find-generic-password)
        [ -f "$FAKE/kc/$item" ] || exit 44
        [ -z "${print:-}" ] || { cat "$FAKE/kc/$item"; echo; }
        ;;
    add-generic-password)
        [ -n "${update:-}" ] || [ ! -f "$FAKE/kc/$item" ] || exit 45
        printf '%s' "$value" >"$FAKE/kc/$item"
        ;;
esac
EOF

# OpenObserve: the root header is valid for the password in $FAKE/o2-password. $FAKE/tokens.json is the
# token list; a POST appends one with a fresh o2oi_zq9x value, a PATCH sets `enabled`.
cat >"$BIN/curl" <<'EOF'
#!/usr/bin/env bash
echo "$*" >>"$FAKE/curl.log"
fmt="" auth="" method=GET url="" data="" out=/dev/stdout
while [ $# -gt 0 ]; do
    case "$1" in
        -w) fmt="$2"; shift ;;
        -o) out="$2"; shift ;;
        -H) case "$2" in @*) auth="$(sed -n 's/^Authorization: //p' "${2#@}")" ;; esac; shift ;;
        -X) method="$2"; shift ;;
        --data) if [ "$2" = @- ]; then data="$(cat)"; else data="$2"; fi; shift ;;
        --max-time) shift ;;
        -s) ;;
        *) url="$1" ;;
    esac
    shift
done
root="Basic $(printf '%s:%s' hello@event-junkie.de "$(cat "$FAKE/o2-password")" | base64 | tr -d '\n')"
body=""
rows='{"hits":[{"n":7}]}'
case "$url" in
    # FAKE_FREE_PORT answers only once the fake kubectl has started a forward on it.
    *:"${FAKE_FREE_PORT:-none}"/healthz) [ -f "$FAKE/forward-$FAKE_FREE_PORT" ] || exit 7; code=200 ;;
    */healthz) code=200 ;;
    *) if [ "$auth" != "$root" ]; then code=401; else
        case "$method $url" in
            "GET "*/api/default/streams) code=200 ;;
            "POST "*/api/default/_search) code=200; body="${FAKE_ROWS:-$rows}" ;;
            "GET "*/api/default/ingestion-tokens) code=200; body="$(cat "$FAKE/tokens.json")" ;;
            "POST "*/api/default/ingestion-tokens)
                code="${FAKE_CREATE:-200}"
                if [ "$code" = 200 ]; then
                    n=$(($(jq '.data | length' "$FAKE/tokens.json") + 1))
                    tok="o2oi_zq9x$n"
                    jq --arg n "$(jq -r .name <<<"$data")" --arg t "$tok" '.data += [{name: $n, token: $t, enabled: true}]' \
                        "$FAKE/tokens.json" >"$FAKE/t" && mv "$FAKE/t" "$FAKE/tokens.json"
                    body="$(jq -c --arg t "$tok" '{data: {name: .name, token: $t}}' <<<"$data")"
                fi
                ;;
            "PATCH "*/api/default/ingestion-tokens/*)
                code=200
                jq --arg n "${url##*/}" --argjson e "$(jq .enabled <<<"$data")" \
                    '.data |= map(if .name == $n then .enabled = $e else . end)' "$FAKE/tokens.json" >"$FAKE/t" && mv "$FAKE/t" "$FAKE/tokens.json"
                ;;
            *) code=404 ;;
        esac
    fi ;;
esac
[ -z "$body" ] || printf '%s' "$body" >"$out"
printf '%s' "${fmt//%\{http_code\}/$code}"
EOF

# Collector pods carry a uid that a delete replaces.
cat >"$BIN/kubectl" <<'EOF'
#!/usr/bin/env bash
echo "$*" >>"$FAKE/kubectl.log"
args=" $* "
case "$args" in
    *" get pods "*"jsonpath="*"uid"*)
        ns="$(sed -E 's/.* -n ([^ ]+) .*/\1/' <<<"$args")"
        n="$(cat "$FAKE/gen-$ns" 2>/dev/null || echo 0)"
        if [[ "$args" == *ready* ]]; then printf '%s-%s true\n' "$ns" "$n"; else printf '%s-%s\n' "$ns" "$n"; fi
        ;;
    *" get pods "*"-o name"*) echo "pod/collector" ;;
    *" delete pod "*)
        ns="$(sed -E 's/.* -n ([^ ]+) .*/\1/' <<<"$args")"
        echo $(($(cat "$FAKE/gen-$ns" 2>/dev/null || echo 0) + 1)) >"$FAKE/gen-$ns"
        ;;
    *" logs "*) [ -z "${FAKE_REFUSED:-}" ] || echo "Exporting failed: 401 Unauthorized" ;;
    # A forward runs until it is killed, as a real one does; its pid shows whether the script stopped it.
    *" port-forward "*) last="${*: -1}"; touch "$FAKE/forward-${last%%:*}"; echo $$ >"$FAKE/forward-pid"; exec sleep 30 ;;
esac
exit 0
EOF

cat >"$BIN/cluster-secrets" <<'EOF'
#!/usr/bin/env bash
echo "$* ctx=$EJ_KUBE_CONTEXT only=$EJ_ONLY_SECRETS" >>"$FAKE/cluster-secrets.log"
[ -z "${FAKE_CS_FAIL:-}" ] || exit 1
[ "${2:-}" != --check ] || echo "cluster-secrets: every key matches"
EOF

chmod +x "$BIN"/*

FAILURES=0
fail() {
    echo "FAIL $*" >&2
    FAILURES=$((FAILURES + 1))
}

# reset: root works, OpenObserve lists only its default token, the Keychain holds no ingestion token.
reset() {
    rm -rf "${FAKE:?}"/*
    mkdir -p "$FAKE/kc"
    printf '%s' "$ROOT" >"$FAKE/kc/event-junkie-staging-o2-root-password"
    printf '%s' "$ROOT" >"$FAKE/o2-password"
    printf '{"data":[{"name":"default","token":"o2oi_zq9x0","enabled":true}]}' >"$FAKE/tokens.json"
}
# with_token <name> <enabled>: OpenObserve lists that token and the Keychain holds it.
with_token() {
    jq --arg n "$1" --argjson e "$2" '.data += [{name: $n, token: "o2oi_zq9xold", enabled: $e}]' \
        "$FAKE/tokens.json" >"$FAKE/t" && mv "$FAKE/t" "$FAKE/tokens.json"
    printf '%s:o2oi_zq9xold' "$1" >"$FAKE/kc/$ITEM"
}
kc() { cat "$FAKE/kc/$1"; }
log_has() { [ -f "$FAKE/$1.log" ] && grep -q -- "$2" "$FAKE/$1.log"; }
enabled() { jq -r --arg n "$1" '.data[] | select(.name == $n) | .enabled' "$FAKE/tokens.json"; }

# run <name> <expected exit> <args…>: keeps the output in $OUT, and fails on a secret in any output or log.
run() {
    local name="$1" want="$2" got=0 f
    shift 2
    OUT="$("$SCRIPT" "$@" 2>&1)" || got=$?
    [ "$got" -eq "$want" ] || fail "$name: exit $got, expected $want. Output: $OUT"
    grep -qF -- zq9x <<<"$OUT" && fail "$name: a secret reached the output"
    for f in "$FAKE"/curl.log "$FAKE"/kubectl.log "$FAKE"/security.log; do
        [ -f "$f" ] && grep -qF -- zq9x "$f" && fail "$name: a secret reached an argument in $(basename "$f")"
    done
    return 0
}
expect_out() { grep -qF -- "$2" <<<"$OUT" || fail "$1: no '$2' in: $OUT"; }

# 1. A root password OpenObserve refuses: nothing is created or written.
reset
printf 'zq9x-other-cluster' >"$FAKE/o2-password"
run "root refused" 1 staging
expect_out "root refused" "answers 401"
log_has curl "-X POST .*ingestion-tokens" && fail "root refused: sent a POST"
[ -f "$FAKE/kc/$ITEM" ] && fail "root refused: wrote the Keychain"

# 2. --dry-run: the checks, and no write anywhere.
reset
run "dry run" 0 staging --dry-run
expect_out "dry run" "the Keychain holds no token for staging"
expect_out "dry run" "dry run, nothing changed"
log_has curl "-X" && fail "dry run: sent a write"
log_has security add-generic-password && fail "dry run: wrote the Keychain"
[ -f "$FAKE/kubectl.log" ] && fail "dry run: called kubectl: $(cat "$FAKE/kubectl.log")"

# 3. The first switch: a new token, into the Keychain as <name>:<token>, the Secrets, new collector pods.
reset
run "first" 0 staging
expect_out "first" "created collectors-"
[[ "$(kc $ITEM)" =~ ^collectors-[0-9]{12}:o2oi_zq9x2$ ]] || fail "first: the Keychain item is not <name>:<token>"
only="only=observability/openobserve-collector-auth observability-agent/openobserve-collector-auth"
[ "$(cat "$FAKE/cluster-secrets.log")" = "staging ctx=event-junkie-staging $only
staging --check ctx=event-junkie-staging $only" ] || fail "first: cluster-secrets ran as: $(cat "$FAKE/cluster-secrets.log")"
[ "$(grep -c 'delete pod' "$FAKE/kubectl.log")" = 2 ] || fail "first: not two collector deletes"
grep -q -- '--context event-junkie-staging ' "$FAKE/kubectl.log" || fail "first: wrong context"
expect_out "first" "7 row(s) since the switch"
expect_out "first" "ingest with their own token"

# 4. A second run keeps the token the Keychain names, and still writes and restarts.
reset
with_token collectors-1 true
run "keep" 0 staging
expect_out "keep" "keeping collectors-1"
log_has curl "-X POST .*ingestion-tokens" && fail "keep: created a token"
[ "$(kc $ITEM)" = "collectors-1:o2oi_zq9xold" ] || fail "keep: the Keychain item changed"
[ "$(grep -c 'delete pod' "$FAKE/kubectl.log")" = 2 ] || fail "keep: not two collector deletes"

# 5. A rebuild: the Keychain names a token the new OpenObserve does not list, so a new one is created.
reset
printf 'collectors-1:o2oi_zq9xgone' >"$FAKE/kc/$ITEM"
run "rebuild" 0 staging
expect_out "rebuild" "is not an enabled token"
expect_out "rebuild" "created collectors-"
log_has curl "-X PATCH" && fail "rebuild: disabled a token"

# 6. A disabled token is not kept.
reset
with_token collectors-1 false
run "disabled" 0 staging
expect_out "disabled" "created collectors-"

# 7. --rotate: a new token even though the old one holds, then the old one disabled.
reset
with_token collectors-1 true
run "rotate" 0 staging --rotate
expect_out "rotate" "created collectors-"
expect_out "rotate" "disabled collectors-1"
[ "$(enabled collectors-1)" = false ] || fail "rotate: collectors-1 is still enabled"
[ "$(enabled default)" = true ] || fail "rotate: touched the default token"
[[ "$(kc $ITEM)" =~ ^collectors-[0-9]{12}:o2oi_zq9x3$ ]] || fail "rotate: the Keychain does not hold the new token"

# 8. --rotate with a failed check after the switch: the old token stays enabled.
reset
with_token collectors-1 true
FAKE_REFUSED=1 run "rotate refused" 1 staging --rotate
expect_out "rotate refused" "Unauthorized line(s)"
expect_out "rotate refused" "the collectors run on the new token"
[ "$(enabled collectors-1)" = true ] || fail "rotate refused: disabled the old token before the checks passed"

# 9. A refused create changes nothing.
reset
FAKE_CREATE=403 run "create refused" 1 staging
expect_out "create refused" "answers 403"
[ -f "$FAKE/kc/$ITEM" ] && fail "create refused: wrote the Keychain"
log_has cluster-secrets staging && fail "create refused: ran cluster-secrets"

# 10. A stop after the Keychain write names the commands that finish it.
reset
FAKE_CS_FAIL=1 run "cluster-secrets fails" 1 staging
expect_out "cluster-secrets fails" "the Keychain holds the new token"
expect_out "cluster-secrets fails" "scripts/cluster-secrets.sh staging && scripts/cluster-secrets.sh staging --check"
expect_out "cluster-secrets fails" "-n observability-agent delete pod"

# 11. No rows after the switch, and a search that gives no count.
reset
FAKE_ROWS='{"hits":[{"n":0}]}' run "no rows" 1 staging
expect_out "no rows" "no rows in"
reset
FAKE_ROWS='Unauthorized Access' run "search refused" 1 staging
expect_out "search refused" "gave no row count"

# 12. Another context: needs EJ_O2_PORT, refuses one that answers, and forwards to that context on a free one.
reset
EJ_KUBE_CONTEXT=event-junkie-staging-next run "next no port" 1 staging
expect_out "next no port" "needs EJ_O2_PORT"
[ -f "$FAKE/curl.log" ] && fail "next no port: called OpenObserve"
EJ_KUBE_CONTEXT=event-junkie-staging-next EJ_O2_PORT=35080 run "next busy port" 1 staging
expect_out "next busy port" "port 35080 answers already"
log_has curl "-X POST .*ingestion-tokens" && fail "next busy port: created a token"
reset
FAKE_FREE_PORT=35080 EJ_KUBE_CONTEXT=event-junkie-staging-next EJ_O2_PORT=35080 run "next" 0 staging
grep -q -- '--context event-junkie-staging-next .*port-forward .* 35080:5080' "$FAKE/kubectl.log" ||
    fail "next: no forward to the next context on 35080"
grep -q -- '--context event-junkie-staging ' "$FAKE/kubectl.log" && fail "next: reached the running cluster"
grep -v -q -- 'localhost:35080' "$FAKE/curl.log" && fail "next: called OpenObserve on another port"
sleep 0.2
if kill -0 "$(cat "$FAKE/forward-pid")" 2>/dev/null; then
    kill "$(cat "$FAKE/forward-pid")"
    fail "next: the forward outlived the script"
fi

# 13. Arguments.
run "no env" 1
run "bad flag" 1 staging --force

if [ "$FAILURES" -gt 0 ]; then
    echo "o2-ingestion-token-test: $FAILURES failure(s)" >&2
    exit 1
fi
echo "o2-ingestion-token-test: all cases pass"
