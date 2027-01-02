#!/usr/bin/env bash
#
# o2-query-test.sh — assert how `o2-query.sh traffic` fetches its rows in chunks and subtracts each cloaked
# agent and each direct detail load by its own window, how `renderers` names each agent, how `promql` splits
# and joins a long window, and how `sweep` folds its groups and names a cut list, against a fabricated cluster and OpenObserve.
#
# The fake `curl` answers each search from the window in its request and writes the window to a log.
# The aggregate searches get one busy hour per 48 hours. Each row search gets, for the first hour of
# its window, one Googlebot page load and two `/api/meta` calls, one of them inside Googlebot's seconds.
# So each chunk that reaches the join adds one session. FAKE_FAIL="<search> <n> <curl|refuse>" fails
# the n-th request of a row search. The page search of `renderers` gets one detail page per line of
# $FAKE/agents. With $FAKE/renders, a page-load search gets one page per line of it that the query matches. A
# line is an agent, or `<path>|<referrer>|<agent>`, and `/api/meta` is called 0 to 6 seconds after each line's page. The fake `kubectl` gives the credential.
# A search of `sweep` answers as many groups as FAKE_GROUPS="<search>=<n> …" gives it, and none by default.
# A range request answers a point per step, rounded down to the step: pod `steady` every time, pod `old` in the first request only.
#
# Usage: scripts/o2-query-test.sh — reaches no network, writes only under a temp dir it removes.

set -euo pipefail

case "${1:-}" in
    -h | --help)
        awk '/^# Usage:/ { p = 1 } p && !/^#./ { exit } p { sub(/^# ?/, ""); print }' "$0"
        exit 0
        ;;
esac

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SCRIPT="$REPO_ROOT/scripts/o2-query.sh"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
BIN="$WORK/bin"
export FAKE="$WORK/state"
mkdir -p "$BIN" "$FAKE"
export PATH="$BIN:$PATH"

cat >"$BIN/curl" <<'EOF'
#!/usr/bin/env bash
case "$*" in
    */healthz*) exit 0 ;;
    */api/default/_search*) ;;
    */api/v1/query_range*)
        for arg in "$@"; do
            case "$arg" in
                start=*) s="${arg#*=}" ;;
                end=*) e="${arg#*=}" ;;
                step=*) step="${arg#*=}" ;;
            esac
        done
        echo "range $s $e" >>"$FAKE/curl.log"
        n="$(grep -c "^range " "$FAKE/curl.log")"
        read -r fail_kind fail_n fail_how <<<"${FAKE_FAIL:-none 0 none}"
        if [ "$fail_kind" = range ] && [ "$n" = "$fail_n" ]; then
            [ "$fail_how" != curl ] || exit 18
            echo '{"status":"error","error":"query too heavy"}'
            exit 0
        fi
        jq -nc --argjson s "$s" --argjson e "$e" --argjson step "$step" --argjson n "$n" '
            [range($s - $s % $step; $e - $e % $step + 1; $step) | [., "1"]] as $points
            | {status: "success", data: {resultType: "matrix", result: [
                ("steady", ("old" | select($n == 1))) | {metric: {pod: .}}
                    + if ($points | length) == 1 then {value: $points[0]} else {values: $points} end]}}'
        exit 0
        ;;
    *) exit 7 ;;
esac
body="$(cat)"
sql="$(jq -r .query.sql <<<"$body")"
case "$sql" in
    "SELECT clientkind"*) kind=probe ;;
    *"GROUP BY h"*"'frontend'"* | *"'frontend'"*"GROUP BY h"*) kind=frontend ;;
    *"GROUP BY h"*) kind=bff ;;
    "SELECT _timestamp, body"*"body, '^\[[^]]+\] \"GET /(de|en)/(events"*) kind=pages ;;
    "SELECT _timestamp, body"*) kind=renders ;;
    "SELECT _timestamp FROM"*) kind=meta ;;
    *"WHERE severity = 'ERROR'"*) kind=errors ;;
    *"WHERE severity = 'WARN'"*) kind=warnings ;;
    *"WHERE (severity = '0'"*) kind=unstructured ;;
    *"FROM k8s_events"*) kind=k8s_warnings ;;
    *"FROM alert_history"*) kind=alerts ;;
    *) kind=other ;;
esac
s="$(jq -r '.query.start_time / 1000000' <<<"$body")"
e="$(jq -r '.query.end_time / 1000000' <<<"$body")"
echo "$kind $s $e" >>"$FAKE/curl.log"
printf '%s' "$sql" >"$FAKE/$kind.sql"
read -r fail_kind fail_n fail_how <<<"${FAKE_FAIL:-none 0 none}"
if [ "$kind" = "$fail_kind" ] && [ "$(grep -c "^$kind " "$FAKE/curl.log")" = "$fail_n" ]; then
    if [ "$fail_how" = curl ]; then
        printf '{"hits":[{"_timestamp":1'
        exit 18
    fi
    echo '{"message":"too many rows"}'
    exit 0
fi
for groups in ${FAKE_GROUPS:-}; do
    if [ "$kind" = "${groups%=*}" ]; then
        jq -n --argjson n "${groups#*=}" '{hits: [range($n) | {message: "group \(.)", n: 1}]}'
        exit 0
    fi
done
if [ "$kind" = pages ]; then
    jq -nR --argjson s "$s" '{hits: [inputs | {_timestamp: ($s * 1000000), body: "[t] \"GET /de/events/a HTTP/1.1\" 200 1 \"-\" \"\(.)\""}]}' "$FAKE/agents"
    exit 0
fi
if [ -f "$FAKE/renders" ] && { [ "$kind" = renders ] || [ "$kind" = meta ]; }; then
    pattern="$(sed -n "s/.*AND regexp_like(body, '\([^']*\)') AND.*/\1/p" <<<"$sql")"
    jq -nR --arg kind "$kind" --argjson s "$s" --arg pattern "$pattern" '
        ($s + 3600 | . - . % 3600) as $h
        | [inputs] | to_entries
        | map(($h + 100 + 1000 * .key) as $t
            | if $kind == "meta" then range(7) | {_timestamp: (($t + .) * 1000000)}
              else {_timestamp: ($t * 1000000), body: (.value | split("|") | if length == 3 then . else ["/de", "-", .[0]] end
                  | "[t] \"GET \(.[0]) HTTP/1.1\" 200 1 \"\(.[1])\" \"\(.[2])\"")} | select(.body | test($pattern)) end)
        | {hits: .}' "$FAKE/renders"
    exit 0
fi
jq -n --arg kind "$kind" --argjson s "$s" --argjson e "$e" '
    def first_hour: . + 3600 | . - . % 3600;
    ($s | first_hour) as $h
    | {hits: (if $kind == "bff" then
            [$h, ($s + 172800 | first_hour) | select(. < $e)
                | {h: (todate | .[0:19]), total: 2, meta: 2, named_meta: 0, lists: 0, details: 0, images: 0}]
        elif $kind == "renders" then
            [{_timestamp: (($h + 100) * 1000000), body: "[t] \"GET /de HTTP/1.1\" 200 1 \"-\" \"Googlebot\""}]
        elif $kind == "meta" then
            [{_timestamp: (($h + 5) * 1000000)}, {_timestamp: (($h + 105) * 1000000)}]
        else [] end)}'
EOF

cat >"$BIN/kubectl" <<'EOF'
#!/usr/bin/env bash
echo "$*" >>"$FAKE/kubectl.log"
case " $* " in
    *" get secret openobserve-credentials "*) printf 'dXNlcg==' ;;
esac
EOF
chmod +x "$BIN"/*

FAILURES=0
fail() {
    echo "FAIL $*" >&2
    FAILURES=$((FAILURES + 1))
}

# run <name> <expected exit> <args…>: a clean log, stdout in $OUT, stderr in $ERR.
run() {
    local name="$1" want="$2" got=0
    shift 2
    rm -f "$FAKE"/*.log
    OUT="$("$SCRIPT" "$@" 2>"$WORK/err")" || got=$?
    ERR="$(cat "$WORK/err")"
    [ "$got" -eq "$want" ] || fail "$name: exit $got, expected $want. Stderr: $ERR"
}
# window <search> <n> <start|end>: one end of the n-th request of a search, in seconds.
window() { awk -v k="$1" -v n="$2" -v f="$3" '$1 == k && ++i == n { print (f == "start" ? $2 : $3) }' "$FAKE/curl.log"; }
requests() { grep -c "^$1 " "$FAKE/curl.log" || true; }
iso() { jq -rn --argjson t "$1" '$t | todate'; }
expect_err() { grep -qF -- "$2" <<<"$ERR" || fail "$1: no '$2' in: $ERR"; }

# 1. 72 hours: each row search is a 48-hour chunk and a 24-hour chunk, end to start, and both reach the counts.
run "two chunks" 0 production traffic --hours 72
from="$(window bff 1 start)"
to="$(window bff 1 end)"
[ $((to - from)) -eq $((72 * 3600)) ] || fail "two chunks: the aggregate window is $((to - from)) s"
for rows in renders meta; do
    [ "$(requests "$rows")" = 2 ] || fail "two chunks: $(requests "$rows") $rows requests, expected 2"
    [ "$(window "$rows" 1 start)" = "$from" ] || fail "two chunks: the first $rows chunk does not start the window"
    [ "$(window "$rows" 1 end)" = $((from + 48 * 3600)) ] || fail "two chunks: the first $rows chunk is not 48 hours"
    [ "$(window "$rows" 2 start)" = "$(window "$rows" 1 end)" ] || fail "two chunks: the second $rows chunk leaves a gap"
    [ "$(window "$rows" 2 end)" = "$to" ] || fail "two chunks: the second $rows chunk does not end the window"
done
[ "$(jq -c '[(.days | length), .totals.sessions, .days[0].bff.sessions, .days[1].bff.sessions]' <<<"$OUT")" = "[2,2,1,1]" ] ||
    fail "two chunks: days, sessions and each day's sessions are not [2,2,1,1]: $OUT"
grep -q -- '--context event-junkie-production ' "$FAKE/kubectl.log" || fail "two chunks: wrong context"

# 2. A window of one chunk is one request per row search.
run "one chunk" 0 staging traffic --hours 24
[ "$(requests renders) $(requests meta)" = "1 1" ] || fail "one chunk: $(requests renders) renders and $(requests meta) meta requests"
[ "$(jq -c '[(.days | length), .totals.sessions]' <<<"$OUT")" = "[1,1]" ] || fail "one chunk: days and sessions are not [1,1]: $OUT"

# 3. curl ends the second chunk part-way: exit 1, no answer, and the chunk named.
FAKE_FAIL="renders 2 curl" run "curl fails" 1 production traffic --hours 72
[ -z "$OUT" ] || fail "curl fails: printed an answer: $OUT"
expect_err "curl fails" "the chunk from $(iso "$(window renders 2 start)") to $(iso "$(window renders 2 end)") failed: curl exit 18"
[ "$(requests meta)" = 0 ] || fail "curl fails: went on to the meta rows"

# 4. An answer with no hits, in the first chunk of the second row search.
FAKE_FAIL="meta 1 refuse" run "refused" 1 production traffic --hours 72
[ -z "$OUT" ] || fail "refused: printed an answer: $OUT"
expect_err "refused" "the chunk from $(iso "$(window meta 1 start)") to $(iso "$(window meta 1 end)") failed: OpenObserve refused the query: too many rows"
[ "$(requests meta)" = 1 ] || fail "refused: went on to the next chunk"

# 5. `renderers` names Meta's indexer by its own name, not by the URL in its agent. The other names stay.
CLOAKED='Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/159.0.0.0 Safari/537.36'
CLOAKED_WINDOWS='Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/145.0.0.0 Safari/537.36'
CLOAKED_WOW64='Mozilla/5.0 (Windows NT 10.0; WOW64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/48.0.2564.116 Safari/537.36'
cat >"$FAKE/agents" <<EOF
$CLOAKED (compatible; meta-webindexer/1.1 (+https://developers.facebook.com/docs/sharing/webmasters/crawler))
Mozilla/5.0 AppleWebKit/537.36 (KHTML, like Gecko; compatible; ExaSearchBot/1.0; +https://example.de/bot)
Mozilla/5.0 (compatible; Googlebot/2.1; +http://www.google.com/bot.html)
facebookexternalhit/1.1 (+http://www.facebook.com/externalhit_uatext.php)
$CLOAKED
$CLOAKED_WINDOWS
EOF
run "agent names" 0 production renderers --hours 24
want="$(jq -cn --arg linux "$CLOAKED" --arg windows "$CLOAKED_WINDOWS" '["meta-webindexer", "ExaSearchBot", "Googlebot", "facebookexternalhit", $linux, $windows] | sort')"
[ "$(jq -c '[.agents[].agent] | sort' <<<"$OUT")" = "$want" ] || fail "agent names: expected $want: $OUT"
[ "$(jq -c '[.agents[] | select(.subtracted | not) | .agent] | sort' <<<"$OUT")" = '["facebookexternalhit","meta-webindexer"]' ] ||
    fail "agent names: the wrong agents are subtracted: $OUT"

# 6. Three cloaked agents, each with its own window. Edge's agent starts with the second one and stays a visitor.
EDGE="$CLOAKED_WINDOWS Edg/145.0.0.0"
# sessions_of <name> <expected> <agent…>: of the seven calls after each agent's page load, those outside its window.
sessions_of() {
    local name="$1" want="$2" got
    shift 2
    printf '%s\n' "$@" >"$FAKE/renders"
    run "$name" 0 production traffic --hours 24
    got="$(jq -c .totals.sessions <<<"$OUT")"
    [ "$got" = "$want" ] || fail "$name: $got sessions, expected $want"
}
sessions_of "cloaked Linux" 4 "$CLOAKED"
sessions_of "cloaked Windows" 1 "$CLOAKED_WINDOWS"
sessions_of "cloaked WOW64" 3 "$CLOAKED_WOW64"
sessions_of "Edge" 7 "$EDGE"
sessions_of "cloaked together" 15 "$CLOAKED" "$CLOAKED_WINDOWS" "$CLOAKED_WOW64" "$EDGE"

# 7. A direct load of a detail page from desktop Chrome, any version. Each condition alone keeps the visitor.
CHROME_MAC='Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/158.0.0.0 Safari/537.36'
CHROME_WINDOWS='Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/171.0.0.0 Safari/537.36'
IPHONE='Mozilla/5.0 (iPhone; CPU iPhone OS 18_7 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/27.2 Mobile/15E148 Safari/604.1'
CRAWLED=("/de/events/a|-|$CHROME_MAC" "/en/artists/b|-|$CHROME_WINDOWS")
VISITED=(
    "/de/events/a|https://example.de/|$CHROME_MAC"
    "/de/events/a?utm_source=x|-|$CHROME_MAC"
    "/de/events|-|$CHROME_MAC"
    "/de/events/a|-|$CHROME_WINDOWS Edg/171.0.0.0"
    "/de/events/a|-|$IPHONE"
)
for line in "${CRAWLED[@]}"; do sessions_of "crawled $line" 1 "$line"; done
for line in "${VISITED[@]}"; do sessions_of "visited $line" 7 "$line"; done
rm "$FAKE/renders"
# `page_loads` leaves out both agents and the direct detail loads, and keeps Edge and the visitors.
pattern="$(sed -n "s/.*AND NOT regexp_like(body, '\([^']*\)') AND.*AS pages,.*/\1/p" "$FAKE/frontend.sql")"
matched="$(printf '%s\n' "$CLOAKED" "$CLOAKED_WINDOWS" "$EDGE" | jq -R --arg pattern "$pattern" '"[t] \"GET /de HTTP/1.1\" 200 1 \"-\" \"\(.)\"" | test($pattern)' | jq -sc .)"
[ "$matched" = "[true,true,false]" ] || fail "page loads: the exclusion matches $matched, expected [true,true,false]: $pattern"
matched="$(printf '%s\n' "${CRAWLED[@]}" "${VISITED[@]}" | jq -R --arg pattern "$pattern" 'split("|") | "[t] \"GET \(.[0]) HTTP/1.1\" 200 1 \"\(.[1])\" \"\(.[2])\"" | test($pattern)' | jq -sc .)"
[ "$matched" = "[true,true,false,false,false,false,false]" ] || fail "page loads: the direct detail loads match $matched: $pattern"

# 8. `promql`: a window of 48 hours is one request. A longer one is joined with no gap and no point twice.
# points <pod>: how many points the series has, and the distances between them.
points() { jq -c --arg pod "$1" '[.data.result[] | select(.metric.pod == $pod) | .values | map(.[0]) | length, ([.[1:], .[:-1]] | transpose | map(.[0] - .[1]) | unique)]' <<<"$OUT"; }
# promql <name> <requests> <step> <hours>: `steady` has every point that one request for the window would give.
promql() {
    local name="$1" step="$3" from to want
    run "$name" 0 staging promql 'up' --hours "$4" --step "$step"
    [ "$(requests range)" = "$2" ] || fail "$name: $(requests range) requests, expected $2"
    from="$(window range 1 start)"
    to="$(window range "$2" end)"
    [ $((to - from)) -eq $(($4 * 3600)) ] || fail "$name: the requests cover $((to - from)) s"
    want="[$((to / step - from / step + 1)),[$step]]"
    [ "$(points steady)" = "$want" ] || fail "$name: points and distances are $(points steady), expected $want"
}
promql "promql 48 hours" 1 3600 48
promql "promql 72 hours" 2 3600 72
[ "$(points old)" = "[48,[3600]]" ] || fail "promql 72 hours: the series of the first chunk is $(points old)"
promql "promql 336 hours" 7 3600 336
promql "promql step over a chunk" 4 259200 288
promql "promql uneven step" 4 5000 144

for how in curl refuse; do
    FAKE_FAIL="range 2 $how" run "promql $how" 1 production promql 'up' --hours 336 --step 3600
    [ -z "$OUT" ] || fail "promql $how: printed an answer: $OUT"
    expect_err "promql $how" "the chunk from $(iso "$(window range 2 start)") to $(iso "$(window range 2 end)") failed: "
    [ "$(requests range)" = 2 ] || fail "promql $how: went on to the next chunk"
done
run "promql step 0" 2 staging promql 'up' --step 0

# 9. `sweep` folds the artist of a failed lookup and the address of a robots.txt, and no other quoted value.
FAKE_GROUPS="errors=99 warnings=100" run "sweep" 0 staging sweep
for list in errors warnings unstructured; do
    sql="$(cat "$FAKE/$list.sql")"
    for part in "'lookup failed for ''.*'' \\(', 'lookup failed for X ('" "'robots.txt for https?://[^ ]*', 'robots.txt for URL'" "'[0-9]+', 'N'"; do
        grep -qF -- "$part" <<<"$sql" || fail "sweep: $list does not fold $part: $sql"
    done
    [ "$(grep -o 'regexp_replace(' <<<"$sql" | wc -l)" -eq 3 ] || fail "sweep: $list has a fold too many: $sql"
    ! grep -qF 'Import failed' <<<"$sql" || fail "sweep: $list folds the source of a failed import: $sql"
    grep -qE 'LIMIT 100$' <<<"$sql" || fail "sweep: $list is not limited to 100: $sql"
done
# A list at its limit is named. One below it is not.
# truncated <name> <groups> <expected>
truncated() {
    FAKE_GROUPS="$2" run "$1" 0 staging sweep
    [ "$(jq -c .truncated <<<"$OUT")" = "$3" ] || fail "$1: truncated is $(jq -c .truncated <<<"$OUT"), expected $3"
}
truncated "sweep one list" "errors=99 warnings=100" '["warnings"]'
truncated "sweep short lists" "errors=99 warnings=99 unstructured=99 k8s_warnings=39 alerts=199" '[]'
truncated "sweep full lists" "errors=100 warnings=100 unstructured=100 k8s_warnings=40 alerts=200" '["errors","warnings","unstructured","k8s_warnings","alerts"]'

if [ "$FAILURES" -gt 0 ]; then
    echo "o2-query-test: $FAILURES failure(s)" >&2
    exit 1
fi
echo "o2-query-test: all cases pass"
