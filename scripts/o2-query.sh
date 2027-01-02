#!/usr/bin/env bash
#
# o2-query.sh — read an environment's logs, events and metrics out of OpenObserve, from a terminal.
#
# Usage:
#   scripts/o2-query.sh <staging|production> sweep [--hours N]           # the /log-check sweep, one JSON object
#   scripts/o2-query.sh <staging|production> traffic [--hours N]         # requests and visitor estimates per day
#   scripts/o2-query.sh <staging|production> renderers [--hours N]       # which crawlers run the SPA; use --hours 2
#   scripts/o2-query.sh <staging|production> accounts [--hours N]        # accounts, sessions, follows; sign-ins per day
#   scripts/o2-query.sh <staging|production> sql '<SQL>' [--hours N]     # one search; prints the hits
#   scripts/o2-query.sh <staging|production> promql '<expr>' [--hours N] [--step S]  # over 48 hours in chunks; a [14d] selector is not split
#
# Needs the WireGuard tunnel up and a kubeconfig context named event-junkie-<environment>. Reaches
# OpenObserve through o2-forward.sh: the forward `scripts/ej.sh up` starts, or one of its own that it
# stops on exit. Reads only. The root credential comes from the
# observability/openobserve-credentials Secret into a variable and is never printed or written.
#
# --hours defaults to 24. The window ends now. `sweep` groups what a person reads first: ERROR and
# WARN lines, unstructured lines that name a failure, 5xx answers, Kubernetes Warning events and
# every alert that fired. Each group carries a count, the first and last time and the newest version,
# and `truncated` names each list that reached its limit, so it may lack groups.
# `traffic` counts nginx page loads and BFF calls per day. Neither log names a visitor, so both counts
# are upper bounds, not visitors; OPENOBSERVE.md § Traffic says what each column counts. `renderers`
# says which crawlers run the SPA, which is what `traffic` must subtract from its sessions. `accounts`
# reads the BFF's account metrics: counts, never an address.
#
# The field names are not the ones the code writes: the message is `body`, fields are lower-case,
# and a line that is not JSON (nginx, Flux, a helm test pod) has `severity = '0'`, or none when cut (#7594). `_timestamp` is stored in
# microseconds, so a `WHERE _timestamp >= '<date>'` fails: narrow with --hours and cut the exact window from
# the JSON. The output shows ISO 8601 only because the script converts it. OPENOBSERVE.md has
# the streams. `traffic` fetches its rows in 48-hour chunks and joins them, and `promql` splits a longer
# window the same way, because 14 days in one request can kill the pod (#7931). A long selector such as
# `[14d]` still reads its whole range in every chunk. Exit code: 0 on an answer, 1 when OpenObserve
# refuses the query or a chunk fails, 2 on bad arguments.
set -euo pipefail

case "${1:-}" in
    -h | --help)
        awk '/^# Usage:/ { p = 1 } p && !/^#./ { exit } p { sub(/^# ?/, ""); print }' "$0"
        exit 0
        ;;
esac

die() {
    echo "o2-query: $1" >&2
    exit 2
}

[ $# -ge 2 ] || die "needs an environment and a verb; see --help"
ENVIRONMENT="$1"
VERB="$2"
shift 2
# shellcheck source=scripts/o2-forward.sh
source "$(dirname "${BASH_SOURCE[0]}")/o2-forward.sh"
o2_port "$ENVIRONMENT" >/dev/null || die "unknown environment '$ENVIRONMENT'"

QUERY=
case "$VERB" in
    sweep | traffic | renderers | accounts) ;;
    sql | promql)
        [ $# -ge 1 ] || die "$VERB needs a query"
        QUERY="$1"
        shift
        ;;
    *) die "unknown verb '$VERB'" ;;
esac

HOURS=24
STEP=300
while [ $# -gt 0 ]; do
    case "$1" in
        --hours)
            HOURS="${2:-}"
            shift
            ;;
        --step)
            STEP="${2:-}"
            shift
            ;;
        *) die "unknown argument '$1'" ;;
    esac
    shift
done
[[ "$HOURS" =~ ^[0-9]+$ ]] || die "--hours needs a whole number"
[[ "$STEP" =~ ^0*[1-9][0-9]*$ ]] || die "--step needs a whole number of seconds above 0"

WORK=$(mktemp -d)
trap 'rm -rf "$WORK"; o2_forward_stop' EXIT
o2_forward "$ENVIRONMENT"
CONTEXT="$O2_CONTEXT"
BASE="$O2_BASE"

secret() {
    kubectl --context "$CONTEXT" -n observability get secret openobserve-credentials -o "jsonpath={.data.$1}" | base64 -d
}
AUTH="$(secret ZO_ROOT_USER_EMAIL):$(secret ZO_ROOT_USER_PASSWORD)"

END_S=$(date +%s)
START_S=$((END_S - HOURS * 3600))

iso() { date -u -r "$1" +%FT%TZ 2>/dev/null || date -u -d "@$1" +%FT%TZ; }

# One request for the window from $2 to $3, in seconds. Prints the answer as OpenObserve gives it.
request() {
    jq -n --arg sql "$1" --argjson s "$(($2 * 1000000))" --argjson e "$(($3 * 1000000))" \
        '{query: {sql: $sql, start_time: $s, end_time: $e, size: 500}}' |
        curl -s -u "$AUTH" -H 'Content-Type: application/json' "$BASE/api/default/_search" -d @-
}

# The hits as a JSON array, timestamps (microseconds) as ISO 8601.
HITS='[.hits[] | with_entries(if (.key | test("^(_timestamp|first|last)$")) and (.value | type) == "number"
    then .value |= (. / 1000000 | floor | todate) else . end)]'

# One search over the whole window. Prints the hits.
search() {
    local answer
    answer=$(request "$1" "$START_S" "$END_S")
    if ! jq -e '.hits' >/dev/null 2>&1 <<<"$answer"; then
        echo "o2-query: OpenObserve refused the query: $(jq -r '.message // .' <<<"$answer" 2>/dev/null | head -c 300)" >&2
        exit 1
    fi
    jq "$HITS" <<<"$answer"
}

# A row search in chunks, joined. One answer for 14 days of rows ends part-way, and `curl -s` then
# exits 18 with no message (#6050).
CHUNK_S=$((48 * 3600))
search_chunked() {
    local from="$START_S" to status reason
    while [ "$from" -lt "$END_S" ]; do
        to=$((from + CHUNK_S))
        [ "$to" -le "$END_S" ] || to="$END_S"
        status=0 reason=
        request "$1" "$from" "$to" >"$WORK/chunk.json" || status=$?
        if [ "$status" -ne 0 ]; then
            reason="curl exit $status"
        elif ! jq -e '.hits' "$WORK/chunk.json" >/dev/null 2>&1; then
            reason="OpenObserve refused the query: $(jq -r '.message // .' "$WORK/chunk.json" 2>/dev/null | head -c 300)"
        fi
        if [ -n "$reason" ]; then
            echo "o2-query: the chunk from $(iso "$from") to $(iso "$to") failed: $reason" >&2
            exit 1
        fi
        jq "$HITS" "$WORK/chunk.json"
        from="$to"
    done | jq -s 'add // []'
}

# One PromQL range request: $1 from $2 to $3 at step $4, in seconds. Prints the answer as OpenObserve gives it.
range_query() {
    curl -s -u "$AUTH" "$BASE/api/default/prometheus/api/v1/query_range" --data-urlencode "query=$1" \
        --data-urlencode "start=$2" --data-urlencode "end=$3" --data-urlencode "step=$4"
}

# A range query over the whole window in chunks, joined per series. A chunk ends one step before the next
# one starts, so all points lie on one grid. The last chunk takes the final point with it.
range_chunked() {
    local from="$START_S" to status reason span
    span=$((CHUNK_S > STEP ? CHUNK_S / STEP * STEP : STEP))
    : >"$WORK/ranges.json"
    while [ "$from" -le "$END_S" ]; do
        to=$((from + span - STEP))
        [ $((to + 2 * STEP)) -le "$END_S" ] || to="$END_S"
        status=0 reason=
        range_query "$1" "$from" "$to" "$STEP" >"$WORK/chunk.json" || status=$?
        if [ "$status" -ne 0 ]; then
            reason="curl exit $status"
        elif ! jq -e '.status == "success"' "$WORK/chunk.json" >/dev/null 2>&1; then
            reason="OpenObserve refused the query: $(jq -r '.error // .message // .' "$WORK/chunk.json" 2>/dev/null | head -c 300)"
        fi
        if [ -n "$reason" ]; then
            echo "o2-query: the chunk from $(iso "$from") to $(iso "$to") failed: $reason" >&2
            exit 1
        fi
        cat "$WORK/chunk.json" >>"$WORK/ranges.json"
        from=$((to + STEP))
    done
    # A request for one point answers `value`, not `values`.
    jq -sc '[.[].data.result[]?] | group_by(.metric)
        | map({metric: .[0].metric, values: (map(.values // [.value]) | add | unique_by(.[0]))})
        | {status: "success", data: {resultType: "matrix", result: .}}' "$WORK/ranges.json"
}

# User agents that are not a person: crawlers, our own monitors and tests, scanners, and a missing
# agent. An agent that names a URL is a scanner probing for WordPress. Three carry no bot word:
# `Nexus 5X Build/MMB29P` is Google's renderer, `moto g power` is Lighthouse mobile (ours or PageSpeed
# Insights), and `Chrome/48.0.2564.116` is an old crawler. Lighthouse desktop sends the user agent of
# real Mac Chrome, so no pattern can remove it.
NOT_A_PERSON='(?i)bot|spider|crawl|slurp|facebookexternalhit|Better Stack|Uptime|lighthouse|Headless|curl|python|Go-http|"node"|k6|zgrab|nuclei|ZAP|wget|scan|http://|injector|akiaenvgo|Nexus 5X Build/MMB29P|moto g power|Chrome/48\.0\.2564\.116|"-"$'
OURS='(?i)Better Stack|lighthouse|moto g power|Headless|"node"|nuclei|ZAP|injector'
# A page load is a GET for an HTML route that answers 200. Assets, probes and 404s are not.
PAGE_LOAD='^\[[^]]+\] "GET /(|de|en|de/[^ .]*|en/[^ .]*)(\?[^ ]*)? HTTP/[0-9.]+" 200 '
DETAIL_PAGE='^\[[^]]+\] "GET /(de|en)/(events|venues|artists|promoters)/[^ /?]+/?(\?[^ ]*)? HTTP/[0-9.]+" 200 '
DETAIL_CALL='^/api/(events|venues|artists|promoters)/[^/]+$'
# A crawler that rotates desktop Chrome agents visitors send too, so its page load is matched and not its agent
# (#7102): a detail page with no query, or a detail page's sign-in link, with no referrer, from Chrome on Mac or
# Windows. Any version, because the crawler follows Chrome's releases. DIRECT_WINDOW is the seconds after it in
# which its SPA calls the BFF.
DIRECT_DETAIL='"GET /(de|en)/((events|venues|artists|promoters)/[^ /?]+/?|sign-in\?next=[^ ]+) HTTP/[0-9.]+" 200 [0-9]+ "-" "Mozilla/5\.0 \((Macintosh; Intel Mac OS X 10_15_7|Windows NT 10\.0; Win64; x64)\) AppleWebKit/537\.36 \(KHTML, like Gecko\) Chrome/[0-9]+\.0\.0\.0 Safari/537\.36"'
DIRECT_WINDOW='[0, 5]'
# The crawlers that run the SPA on the pages they fetch, as `renderers` measures them, each with the
# seconds after the page load in which its SPA calls the BFF.
RENDERERS=(AhrefsBot:0:1 ElevenlabsCrawler:0:3 Reflectionbot:1:6 Baiduspider:3:23 Googlebot:2:12 ExaSearchBot:1:5 ShapBot:1:5)
# Crawlers that run the SPA under a browser agent no visitor sends, each matched by its whole agent and
# written `low:high:agent`. A version bump of the agent stops the match, so `night_sessions` stays the alarm.
CLOAKED_RENDERERS=(
    '0:2:Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/159.0.0.0 Safari/537.36'
    '0:5:Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/145.0.0.0 Safari/537.36'
    '1:4:Mozilla/5.0 (Windows NT 10.0; WOW64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/48.0.2564.116 Safari/537.36'
)
# One agent a line; an empty list gives no line, and its pattern `^$` matches no log line.
CLOAKED_LINES=$(printf '%s\n' "${CLOAKED_RENDERERS[@]}" | sed -n 's/^[0-9]*:[0-9]*://p')
CLOAKED=$(printf '%s' "$CLOAKED_LINES" | jq -R . | jq -s -c .)
# The quotes around a cloaked agent are nginx's, so a longer agent that starts the same does not match.
# shellcheck disable=SC2016 # the $ is a regex character, escaped for the SQL pattern
CLOAKED_AGENT=$(printf '%s' "$CLOAKED_LINES" | sed 's/[][\.*^$()+?{}|]/\\&/g; s/.*/"&"/' | paste -sd '|' -)
CLOAKED_AGENT=${CLOAKED_AGENT:-^\$}
RENDERER="$(printf '%s\n' "${RENDERERS[@]}" | cut -d: -f1 | paste -sd '|' -)|$CLOAKED_AGENT"
WINDOWS=$({
    printf '%s\n' "${RENDERERS[@]}" | jq -R 'split(":") | {(.[0]): (.[1:] | map(tonumber))}'
    printf '%s\n' "${CLOAKED_RENDERERS[@]}" | grep -E '^[0-9]+:[0-9]+:.' | jq -R 'capture("^(?<l>[0-9]+):(?<h>[0-9]+):(?<a>.*)$") | {("\"" + .a + "\""): [(.l | tonumber), (.h | tonumber)]}' || true
} | jq -s -c add)

case "$VERB" in
    sql)
        search "$QUERY"
        ;;
    promql)
        if [ $((END_S - START_S)) -le "$CHUNK_S" ]; then
            range_query "$QUERY" "$START_S" "$END_S" "$STEP"
        else
            range_chunked "$QUERY"
        fi
        ;;
    sweep)
        # The shared columns of every log group. Digits become N in the grouping key, or every nginx
        # and Flux line is a group of one; `sample` keeps one line as written. max(service_version) is
        # the newest build the group reached, which separates a rollout from what runs now. The artist of
        # a failed lookup and the address of a robots.txt are folded too: one group each fills the list
        # and hides other lines (#7979). The source of a failed import stays, one group per source.
        LOG_LIMIT=100 K8S_LIMIT=40 ALERT_LIMIT=200
        LOG_MESSAGE="regexp_replace(regexp_replace(substr(body, 1, 160), 'lookup failed for ''.*'' \\(', 'lookup failed for X (', 'g'), 'robots.txt for https?://[^ ]*', 'robots.txt for URL', 'g')"
        LOG_COLUMNS="k8s_app_component AS component, logger, errortype, regexp_replace($LOG_MESSAGE, '[0-9]+', 'N', 'g') AS message, min(substr(body, 1, 300)) AS sample, COUNT(*) AS n, min(_timestamp) AS first, max(_timestamp) AS last, max(service_version) AS version"
        LOG_GROUP="GROUP BY component, logger, errortype, message ORDER BY n DESC LIMIT $LOG_LIMIT"
        # An nginx access line carries the request path, so a slug or a scanner's URL can name a failure
        # word. Below 5xx it is no failure; OpenObserve's re_match has no \b to anchor the words instead.
        ACCESS_BELOW_5XX="re_match(body, '^\\[[^]]+\\] \"[^\"]*\" [1-4][0-9][0-9] ')"
        # The collector re-sends each event about an hour later with a new resourceVersion, so a row
        # count doubles it. One occurrence is one event name at one count.
        K8S_MESSAGE="regexp_replace(substr(body_object_note, 1, 160), '[0-9]+', 'N', 'g')"
        jq -n \
            --arg environment "$ENVIRONMENT" --argjson hours "$HOURS" \
            --arg from "$(iso "$START_S")" \
            --argjson totals "$(search "SELECT k8s_app_component AS component, severity, COUNT(*) AS n FROM default GROUP BY component, severity ORDER BY n DESC")" \
            --argjson errors "$(search "SELECT $LOG_COLUMNS FROM default WHERE severity = 'ERROR' $LOG_GROUP")" \
            --argjson warnings "$(search "SELECT $LOG_COLUMNS FROM default WHERE severity = 'WARN' $LOG_GROUP")" \
            --argjson unstructured "$(search "SELECT $LOG_COLUMNS FROM default WHERE (severity = '0' OR severity IS NULL) AND NOT str_match(body, '\"level\":\"info\"') AND re_match(body, '(?i)error|fail|panic|fatal|exception|refused|denied|timeout') AND NOT $ACCESS_BELOW_5XX $LOG_GROUP")" \
            --argjson http5xx "$(search "SELECT k8s_app_component AS component, logger, httpstatus, COUNT(*) AS n, min(_timestamp) AS first, max(_timestamp) AS last FROM default WHERE httpstatus >= 500 GROUP BY component, logger, httpstatus ORDER BY n DESC")" \
            --argjson k8s_warnings "$(search "SELECT body_object_reason AS reason, $K8S_MESSAGE AS message, min(substr(body_object_note, 1, 300)) AS sample, COUNT(DISTINCT concat(event_name, '/', body_object_deprecatedcount)) AS n, min(_timestamp) AS first, max(_timestamp) AS last FROM k8s_events WHERE body_object_type = 'Warning' GROUP BY reason, message ORDER BY n DESC LIMIT $K8S_LIMIT")" \
            --argjson alerts "$(search "SELECT _timestamp, alert, value FROM alert_history ORDER BY _timestamp DESC LIMIT $ALERT_LIMIT")" \
            --argjson log "$LOG_LIMIT" --argjson k8s "$K8S_LIMIT" --argjson alert "$ALERT_LIMIT" \
            '{environment: $environment, hours: $hours, from: $from, totals: $totals, errors: $errors, warnings: $warnings,
              unstructured: $unstructured, http5xx: $http5xx, k8s_warnings: $k8s_warnings, alerts: $alerts}
            | . as $all
            | .truncated = [{errors: $log, warnings: $log, unstructured: $log, k8s_warnings: $k8s, alerts: $alert}
                | to_entries[] | select(($all[.key] | length) >= .value) | .key]'
        ;;
    traffic)
        # An hour whose nginx lines, less named crawlers and our own monitoring, exceed this is a scan
        # or a crawl under a browser agent: the weekly DAST run, or a rotating-agent crawl. Such an hour
        # counts as requests and never as a visitor. Named crawlers alone fill 550-1,500 lines an hour.
        BURST=600
        CRAWLER='(?i)bot|spider|crawl|slurp'
        RENDERED="$RENDERER|$DIRECT_DETAIL"
        FRONTEND=$(search "SELECT date_trunc('hour', to_timestamp_micros(_timestamp)) AS h, COUNT(*) AS total,
            sum(CASE WHEN NOT regexp_like(body, '$NOT_A_PERSON') AND NOT regexp_like(body, '$CLOAKED_AGENT|$DIRECT_DETAIL') AND regexp_like(body, '$PAGE_LOAD') THEN 1 ELSE 0 END) AS pages,
            sum(CASE WHEN regexp_like(body, '$DIRECT_DETAIL') AND NOT regexp_like(body, '$CLOAKED_AGENT') THEN 1 ELSE 0 END) AS direct_details,
            sum(CASE WHEN regexp_like(body, '$OURS') THEN 1 ELSE 0 END) AS ours,
            sum(CASE WHEN regexp_like(body, '$CRAWLER') AND NOT str_match(body, 'Better Stack') THEN 1 ELSE 0 END) AS crawlers,
            sum(CASE WHEN NOT regexp_like(body, '$CRAWLER') AND NOT regexp_like(body, '$OURS') THEN 1 ELSE 0 END) AS rest,
            sum(CASE WHEN regexp_like(body, '$RENDERED') AND regexp_like(body, '$PAGE_LOAD') THEN 1 ELSE 0 END) AS renders,
            sum(CASE WHEN regexp_like(body, '$RENDERED') AND regexp_like(body, '$DETAIL_PAGE') THEN 1 ELSE 0 END) AS rendered_details,
            sum(CASE WHEN regexp_like(body, '$NOT_A_PERSON') AND regexp_like(body, '$DETAIL_PAGE') THEN 1 ELSE 0 END) AS injected_details
            FROM default WHERE k8s_app_component = 'frontend' AND regexp_like(body, '^\[') GROUP BY h ORDER BY h")
        # The SPA calls /api/meta once when it starts, so it counts sessions in a browser that runs
        # JavaScript. Only the SPA calls a list endpoint. The injector calls a detail endpoint for
        # every detail page nginx serves, and the SPA calls it again.
        # Since #4783 the BFF line names a crawler in `clientkind`; a row before it reads null. A
        # stream that never had the column refuses the query, hence the probe in a subshell.
        if (search "SELECT clientkind FROM default WHERE k8s_app_component = 'bff' LIMIT 1") >/dev/null 2>&1; then
            BY_BROWSER="(clientkind IS NULL OR clientkind = 'browser')"
        else
            BY_BROWSER="true"
        fi
        BFF=$(search "SELECT date_trunc('hour', to_timestamp_micros(_timestamp)) AS h, COUNT(*) AS total,
            sum(CASE WHEN path = '/api/meta' THEN 1 ELSE 0 END) AS meta,
            sum(CASE WHEN path = '/api/meta' AND NOT $BY_BROWSER THEN 1 ELSE 0 END) AS named_meta,
            sum(CASE WHEN regexp_like(path, '^/api/(events|events/today|venues|artists|genres|promoters)$') THEN 1 ELSE 0 END) AS lists,
            sum(CASE WHEN regexp_like(path, '$DETAIL_CALL') AND path <> '/api/events/today' THEN 1 ELSE 0 END) AS details,
            sum(CASE WHEN str_match(path, '/api/images/') THEN 1 ELSE 0 END) AS images
            FROM default WHERE k8s_app_component = 'bff' AND logger = 'de.norm.events.RequestLoggingFilter' GROUP BY h ORDER BY h")
        # A renderer that names itself is left out by `clientkind`. One that sends a browser agent calls
        # /api/meta as well, unnamed. So a call in the seconds
        # after a renderer's page load counts as the renderer's. A person's call in such a second is
        # lost too, so each hour's remainder is scaled up by the share of the hour left uncovered.
        search_chunked "SELECT _timestamp, body FROM default WHERE k8s_app_component = 'frontend'
            AND regexp_like(body, '$RENDERED') AND regexp_like(body, '$PAGE_LOAD') LIMIT 1000000" >"$WORK/renders.json"
        search_chunked "SELECT _timestamp FROM default WHERE k8s_app_component = 'bff'
            AND logger = 'de.norm.events.RequestLoggingFilter' AND path = '/api/meta' AND $BY_BROWSER LIMIT 1000000" >"$WORK/meta.json"
        # Details leave out one call per detail page a renderer runs and one per detail page any
        # non-person agent fetches, for the injector. `night_sessions` covers 00:00-04:00 UTC: a
        # steady count there is a renderer that `renderers` has not found yet, not people.
        jq -n \
            --arg environment "$ENVIRONMENT" --argjson hours "$HOURS" --argjson burst "$BURST" \
            --arg from "$(iso "$START_S")" \
            --argjson fe "$FRONTEND" --argjson bff "$BFF" \
            --slurpfile renders "$WORK/renders.json" --slurpfile meta "$WORK/meta.json" \
            --argjson windows "$WINDOWS" --argjson direct "$DIRECT_WINDOW" '
            def total(f): map(f) | add // 0;
            def epoch: fromdateiso8601;
            def hour: . - . % 3600 | todate | .[0:19];
            ($fe | map(select(.rest > $burst) | .h)) as $bursts
            | def quiet: (.h as $h | $bursts | index($h)) == null;
            def night: (.h[11:13] | tonumber) < 4;
            (reduce $renders[0][] as $r ({};
                ($r._timestamp | epoch) as $t
                | ($windows | to_entries | map(select(.key as $k | $r.body | contains($k))) | first.value // $direct) as $w
                | reduce range($t + $w[0]; $t + $w[1] + 1) as $s (.; .[$s | tostring] = true))) as $covered
            | (reduce ($covered | keys[]) as $k ({}; .[$k | tonumber | hour] += 1)) as $covered_by_hour
            | (reduce $meta[0][] as $m ({}; ($m._timestamp | epoch) as $t
                | if $covered[$t | tostring] then . else .[$t | hour] += 1 end)) as $left_by_hour
            | def sessions: ($left_by_hour[.h] // 0) / (1 - ([($covered_by_hour[.h] // 0), 3540] | min) / 3600);
            [([$fe[], $bff[]] | map(.h[0:10]) | unique)[] as $day
                | ($fe | map(select(.h[0:10] == $day))) as $f
                | ($bff | map(select(.h[0:10] == $day))) as $b
                | ($b | map(select(quiet))) as $bq
                | ($f | map(select(quiet))) as $fq
                | {day: $day,
                   frontend: {requests: ($f | total(.total)), in_burst: ($f | map(select(quiet | not)) | total(.total)),
                              own_monitoring: ($f | total(.ours)), crawlers: ($f | total(.crawlers)),
                              page_loads: ($fq | total(.pages)), direct_details: ($fq | total(.direct_details)),
                              rendered_by_crawlers: ($fq | total(.renders))},
                   bff: {requests: ($b | total(.total)), in_burst: ($b | map(select(quiet | not)) | total(.total)),
                         meta: ($bq | total(.meta)), named_crawler_meta: ($bq | total(.named_meta)),
                         sessions: ($bq | total(sessions) | round),
                         night_sessions: ($bq | map(select(night)) | total(sessions) | round),
                         lists: ($bq | total(.lists)), details: ($bq | total(.details)),
                         details_by_people: ([($bq | total(.details)) - ($fq | total(.rendered_details + .injected_details)), 0] | max),
                         images: ($bq | total(.images))}}]
            | {environment: $environment, hours: $hours, from: $from, burst_threshold: $burst, renderers: $windows,
               totals: {page_loads: total(.frontend.page_loads), sessions: total(.bff.sessions),
                        lists: total(.bff.lists), details_by_people: total(.bff.details_by_people), images: total(.bff.images)},
               days: .}'
        ;;
    accounts)
        # One answer per UTC day, as `traffic` has, and today up to now. Every replica publishes the same
        # gauges, so `max` over the pods is the count. A counter restarts with its pod, which `increase`
        # absorbs; it also extrapolates, so the counts are rounded.
        TODAY_S=$((END_S - END_S % 86400))
        FIRST_S=$((START_S - START_S % 86400 + 86400))
        TODAY_H=$(((END_S - TODAY_S + 3599) / 3600))
        days() { [ "$FIRST_S" -le "$TODAY_S" ] && range_query "$1" "$FIRST_S" "$TODAY_S" 86400 || echo '{}'; }
        # OpenObserve needs a literal metric name, so each gauge is its own query.
        now() { range_query "$1" "$END_S" "$END_S" 60; }
        jq -n \
            --arg environment "$ENVIRONMENT" --argjson hours "$HOURS" --arg today_until "$(date -u -r "$END_S" +%H:%M 2>/dev/null || date -u -d "@$END_S" +%H:%M)" \
            --argjson accounts_now "$(now 'max by (state) (bff_accounts_count)')" \
            --argjson sessions_now "$(now 'max(bff_accounts_sessions)')" \
            --argjson follows_now "$(now 'max by (kind) (bff_accounts_follows)')" \
            --argjson accounts "$(days 'max by (state) (max_over_time(bff_accounts_count[1d]))')" \
            --argjson links "$(days 'sum by (outcome) (increase(bff_auth_link_total[1d]))')" \
            --argjson sign_ins "$(days 'sum by (outcome) (increase(bff_auth_sign_in_total[1d]))')" \
            --argjson follows "$(days 'sum by (action) (increase(bff_account_follow_total[1d]))')" \
            --argjson cleanup "$(days 'sum by (outcome) (increase(bff_accounts_cleanup_total[1d]))')" \
            --argjson links_today "$(now "sum by (outcome) (increase(bff_auth_link_total[${TODAY_H}h]))")" \
            --argjson sign_ins_today "$(now "sum by (outcome) (increase(bff_auth_sign_in_total[${TODAY_H}h]))")" \
            --argjson follows_today "$(now "sum by (action) (increase(bff_account_follow_total[${TODAY_H}h]))")" '
            # A point at midnight covers the day before it. A query whose start is its end answers `value`, not `values`.
            def day($t): ($t - 86400) | todate | .[0:10];
            def n: tonumber | round;
            def series(f): [.data.result[]? | (.metric | f) as $k | .values[]? | {day: day(.[0]), key: $k, n: (.[1] | n)}];
            def latest(f): [.data.result[]? | {key: (.metric | f // "all"), value: ((.value // .values[-1])[1] | n)}] | from_entries;
            def by_day(rows): rows | group_by(.day) | map({key: .[0].day, value: (map({key, value: .n}) | from_entries)}) | from_entries;
            (by_day($accounts | series(.state))) as $a
            | (by_day($links | series(.outcome))) as $l
            | (by_day($sign_ins | series(.outcome))) as $s
            | (by_day($follows | series(.action))) as $f
            | (by_day($cleanup | series(.outcome))) as $c
            | ([$a, $l, $s, $f, $c] | map(keys[]) | unique) as $days
            | {environment: $environment, hours: $hours,
               now: {accounts: ($accounts_now | latest(.state)), sessions: ($sessions_now | latest(.x) | .all), follows: ($follows_now | latest(.kind))},
               today: {until_utc: $today_until, links: ($links_today | latest(.outcome)), sign_ins: ($sign_ins_today | latest(.outcome)),
                       follows: ($follows_today | latest(.action))},
               days: [$days[] as $d | {day: $d, accounts: ($a[$d] // {}), links: ($l[$d] // {}), sign_ins: ($s[$d] // {}),
                                       follows: ($f[$d] // {}), cleanup: ($c[$d] // {})}]}'
        ;;
    renderers)
        # The injector calls the detail endpoint once for every detail page nginx serves. A second call
        # for the same slug within 60 seconds comes from the SPA, so the agent that fetched the page ran
        # it. One page per agent and slug is enough; a person on the same slug in that window is rare.
        # Baiduspider renders a fifth of its pages more than 12 seconds late, so the look is 60 seconds.
        search "SELECT _timestamp, body FROM default WHERE k8s_app_component = 'frontend'
            AND regexp_like(body, '$DETAIL_PAGE') AND (regexp_like(body, '$NOT_A_PERSON') OR regexp_like(body, '$RENDERER'))
            LIMIT 1000000" >"$WORK/pages.json"
        search "SELECT _timestamp, path FROM default WHERE k8s_app_component = 'bff'
            AND logger = 'de.norm.events.RequestLoggingFilter' AND regexp_like(path, '$DETAIL_CALL') LIMIT 1000000" >"$WORK/calls.json"
        # `delay` is the spread of seconds from page load to the SPA's call, 5th to 90th percentile: the
        # window to give a crawler added to RENDERERS. `meta-webindexer` holds no bot word, and the URL in
        # its agent ends in `crawler`, so its name is matched first.
        jq -n --arg environment "$ENVIRONMENT" --argjson hours "$HOURS" \
            --slurpfile pages "$WORK/pages.json" --slurpfile calls "$WORK/calls.json" --arg listed "$RENDERER" \
            --argjson cloaked "$CLOAKED" '
            def epoch: fromdateiso8601;
            ($calls[0] | group_by(.path) | map({key: .[0].path, value: map(._timestamp | epoch)}) | from_entries) as $at
            | [$pages[0][]
                | (.body | capture("\"GET /(de|en)/(?<kind>[a-z]+)/(?<slug>[^ /?]+)")) as $p
                | (.body | capture("\"(?<ua>[^\"]*)\"$").ua) as $ua
                | (._timestamp | epoch) as $t
                | {agent: (if any($cloaked[]; . == $ua) then $ua else $ua | (capture("(?<a>meta-webindexer)").a // capture("(?i)(?<a>[A-Za-z.-]*(bot|spider|crawl|slurp)[A-Za-z.-]*)").a // capture("(?<a>Nexus 5X|moto g power|facebookexternalhit)").a // $ua[0:60]) end),
                   calls: [($at["/api/\($p.kind)/\($p.slug)"] // [])[] | select(. >= $t - 1 and . <= $t + 60) - $t] | sort}
                | .rendered = (.calls | length >= 2) | .delay = .calls[-1]]
            | group_by(.agent)
            | map((map(select(.rendered) | .delay) | sort) as $d
                | {agent: .[0].agent, detail_pages: length, rendered: ($d | length),
                   delay: (if $d == [] then null else [$d[($d | length) * 5 / 100 | floor], $d[($d | length) * 90 / 100 | floor]] end)}
                | .share = ((.rendered * 100 / .detail_pages) | floor)
                | .subtracted = (.agent as $a | ($a | test($listed)) or any($cloaked[]; . == $a)))
            | sort_by(-.rendered)
            | {environment: $environment, hours: $hours, agents: .}'
        ;;
esac
