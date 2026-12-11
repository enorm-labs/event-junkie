#!/usr/bin/env bash
#
# counters-test.sh — assert what `counters.sh` asks the importer for, what it prints, and what it refuses.
#
# A fake `curl` logs each URL and answers from fixed JSON, or fails for a path named in $FAIL.
#
# Usage: scripts/counters-test.sh — reaches no network, writes only under a temp dir it removes.

set -euo pipefail

case "${1:-}" in
    -h | --help)
        awk '/^# Usage:/ { p = 1 } p && !/^#./ { exit } p { sub(/^# ?/, ""); print }' "$0"
        exit 0
        ;;
esac

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SCRIPT="$REPO_ROOT/scripts/counters.sh"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
mkdir -p "$WORK/bin"
export PATH="$WORK/bin:$PATH" FAKE="$WORK"
unset EJ_IMPORTER_URL

cat >"$WORK/bin/curl" <<'EOF'
#!/usr/bin/env bash
url="${*: -1}"
echo "$url" >>"$FAKE/curl.log"
case "$url" in
    *"${FAIL:-none}"*) exit 7 ;;
    */events\?*) echo '[{"eventId":1,"title":"Band","views":15,"ticketClicks":3,"sourceClicks":4}]' ;;
    */daily\?*) echo '[{"day":"2026-12-10","kind":"SHARE","count":2}]' ;;
    */shops) echo '[{"month":"2026-12-01","shopHost":"eventim.de","clicks":12}]' ;;
esac
EOF
chmod +x "$WORK/bin/curl"

failures=0
check() {
    if [ "$2" = "$3" ]; then
        echo "ok    $1"
    else
        echo "FAIL  $1: expected '$3', got '$2'"
        failures=$((failures + 1))
    fi
}

out="$("$SCRIPT" production)"
check "production asks port 28081 with the defaults" "$(paste -sd ' ' "$WORK/curl.log")" \
    "http://localhost:28081/api/admin/counters/events?days=14&limit=20 http://localhost:28081/api/admin/counters/daily?days=14 http://localhost:28081/api/admin/counters/shops"
check "the object joins the three answers" "$(jq -c '[.days, .events[0].views, .daily[0].kind, .shops[0].shopHost]' <<<"$out")" '[14,15,"SHARE","eventim.de"]'

rm "$WORK/curl.log"
"$SCRIPT" staging --days 7 --limit 5 >/dev/null
check "staging asks port 18081 with the window and limit given" "$(head -1 "$WORK/curl.log")" \
    "http://localhost:18081/api/admin/counters/events?days=7&limit=5"

status=0
FAIL=daily "$SCRIPT" production >/dev/null 2>"$WORK/err" || status=$?
check "a failed request exits 1" "$status" 1
check "a failed request names the URL" "$(grep -c 'counters/daily' "$WORK/err")" 1

for args in "" "test" "production --days 0" "production --days 91" "production --limit 101" "production --days x" "production --what"; do
    status=0
    # shellcheck disable=SC2086 # the arguments are split on purpose
    "$SCRIPT" $args >/dev/null 2>&1 || status=$?
    check "'$args' exits 2" "$status" 2
done

[ "$failures" -eq 0 ] || {
    echo "$failures check(s) failed"
    exit 1
}
echo "all checks passed"
