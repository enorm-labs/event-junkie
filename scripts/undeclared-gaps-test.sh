#!/usr/bin/env bash
#
# undeclared-gaps-test.sh — assert where `undeclared-gaps.sh` connects, and that it drops the gaps the limitations table
# declares, against a fabricated ssh and table.
#
# Usage: scripts/undeclared-gaps-test.sh — reaches no network, writes only under a temp dir it removes.

set -euo pipefail

case "${1:-}" in
    -h | --help)
        awk '/^# Usage:/ { p = 1 } p && !/^#./ { exit } p { sub(/^# ?/, ""); print }' "$0"
        exit 0
        ;;
esac

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SCRIPT="$REPO_ROOT/scripts/undeclared-gaps.sh"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
mkdir -p "$WORK/bin"
export FAKE="$WORK" PATH="$WORK/bin:$PATH" EJ_LIMITATIONS="$WORK/limitations.md"

# The node answers psql with the rows in $FAKE/gaps.tsv, and logs where it was reached.
cat >"$WORK/bin/ssh" <<'EOF'
#!/usr/bin/env bash
echo "ssh $*" >>"$FAKE/ssh.log"
cat >/dev/null
cat "$FAKE/gaps.tsv"
EOF
chmod +x "$WORK/bin/ssh"

cat >"$EJ_LIMITATIONS" <<'EOF'
| Source       | Aspect             | Why the source is silent |
| ------------ | ------------------ | ------------------------ |
| `A_TRANE`    | `PROMOTERS`        | the club presents every night itself |
| `ABSTAND`    | `PRICE_PRESALE`    | the bar sells no tickets |
| `CASSIOPEIA` | `PRICE_NOTE`       | a note only |
EOF

printf '%s\n' \
    $'HEIMATHAFEN\tPROMOTERS\t61\t107' \
    $'A_TRANE\tPROMOTERS\t61\t61' \
    $'A_TRANE\tIMAGE\t30\t61' \
    $'ABSTAND\tPRICE\t9\t9' \
    $'CASSIOPEIA\tPRICE\t20\t33' \
    $'LARK\tPRICE\t28\t33' \
    >"$WORK/gaps.tsv"

failures=0
check() {
    if [ "$2" = "$3" ]; then
        echo "ok   $1"
    else
        echo "FAIL $1"
        printf '  expected: %q\n  actual:   %q\n' "$2" "$3"
        failures=$((failures + 1))
    fi
}

out="$("$SCRIPT")"
check "prints the header and only the undeclared gaps, in the database's order" \
    "$(printf '%s\n' $'source\taspect\tmissing\tevents' $'HEIMATHAFEN\tPROMOTERS\t61\t107' $'A_TRANE\tIMAGE\t30\t61' $'LARK\tPRICE\t28\t33')" \
    "$out"
check "reaches production's database node through the jump host" \
    "1" "$(grep -c -- '-J ops@10.10.0.1 ops@10.0.1.21' "$FAKE/ssh.log")"

: >"$FAKE/ssh.log"
"$SCRIPT" staging >/dev/null
check "reaches staging's node directly" "1" "$(grep -c 'ops@10.10.1.1' "$FAKE/ssh.log")"

set +e
"$SCRIPT" nowhere >/dev/null 2>&1
status=$?
set -e
check "refuses an unknown argument with exit 2" "2" "$status"

EJ_LIMITATIONS="$WORK/missing.md" "$SCRIPT" >/dev/null 2>&1 && status=0 || status=$?
check "refuses an unreadable limitations table with exit 2" "2" "$status"

[ "$failures" -eq 0 ] || exit 1
