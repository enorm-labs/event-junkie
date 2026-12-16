#!/usr/bin/env bash
#
# rclone-upgrade-test.sh — assert where `rclone-upgrade.sh` connects, that it reads the pins from variables.tf, and what it installs,
# patches and refuses, against a fabricated ssh that runs the node half on a fabricated node.
#
# Usage: scripts/rclone-upgrade-test.sh — reaches no network, writes only under a temp dir it removes.

set -euo pipefail

case "${1:-}" in
    -h | --help)
        awk '/^# Usage:/ { p = 1 } p && !/^#./ { exit } p { sub(/^# ?/, ""); print }' "$0"
        exit 0
        ;;
esac

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SCRIPT="$REPO_ROOT/scripts/rclone-upgrade.sh"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
BIN="$WORK/bin"
NODE="$WORK/node"
export FAKE="$WORK" EJ_CLUSTERS_DIR="$WORK/clusters" EJ_VARIABLES_TF="$WORK/variables.tf"
export PATH="$BIN:$PATH"
mkdir -p "$BIN" "$NODE/bin" "$NODE/etc" "$NODE/tools" "$WORK/clusters/production"
printf 'spec:\n  values:\n    database:\n      host: "10.0.1.20"\n' >"$WORK/clusters/production/helm-release.yaml"

sha256() { if command -v sha256sum >/dev/null; then sha256sum "$1"; else shasum -a 256 "$1"; fi | cut -d' ' -f1; }

# A release .deb is the version its rclone reports, so the fake dpkg can install it; and one with other bytes for the mismatch.
printf 'v1.76.1\n' >"$WORK/good.deb"
printf 'not the release' >"$WORK/bad.deb"
GOOD_SUM="$(sha256 "$WORK/good.deb")"
ARM_SUM="$(printf 'b%.0s' {1..64})"

# The pins as variables.tf writes them, prose naming another version included.
pins() {
    cat >"$EJ_VARIABLES_TF" <<EOF
variable "rclone_version" {
  description = <<-EOT
    rclone release tag, once "v1.0.0".
  EOT
  type        = string
  default     = "$1"
}

variable "rclone_checksums" {
  type = map(string)
  default = {
    amd64 = "$2"
    arm64 = "$ARM_SUM"
  }
}
EOF
}

# The node: ssh runs `bash -s` on stdin with the node's absolute paths moved under $NODE. sudo logs and runs the rest.
cat >"$BIN/ssh" <<'EOF'
#!/usr/bin/env bash
echo "ssh $*" >>"$FAKE/events.log"
cmd="${*: -1}"
[[ "$cmd" == "export LC_ALL=C.UTF-8; "* ]] || { echo "no LC_ALL: $cmd" >&2; exit 9; }
cmd="${cmd#export LC_ALL=C.UTF-8; }"
[ -z "${FAKE_UNREACHABLE:-}" ] || exit 255
case "$cmd" in
    true) ;;
    "bash -s -- "*)
        script="$(cat)"
        script="${script//\/usr\/local\/bin\//$FAKE/node/bin/}"
        script="${script//\/etc\/event-junkie\//$FAKE/node/etc/}"
        read -ra args <<<"${cmd#bash -s -- }"
        PATH="$FAKE/node/tools:$PATH" bash -c "$script" bash "${args[@]}"
        ;;
    *) echo "unexpected command: $cmd" >&2; exit 9 ;;
esac
EOF
cat >"$NODE/tools/sudo" <<'EOF'
#!/usr/bin/env bash
echo "sudo $*" >>"$FAKE/events.log"
[ "$1" != -u ] || shift 2
exec "$@"
EOF
cat >"$NODE/tools/curl" <<'EOF'
#!/usr/bin/env bash
echo "curl ${*: -1}" >>"$FAKE/events.log"
while [ $# -gt 0 ]; do [ "$1" = -o ] && out="$2"; shift; done
cp "$FAKE/${FAKE_DEB:-good}.deb" "$out"
EOF
# dpkg: the architecture, or an install that makes rclone report what the .deb holds.
cat >"$NODE/tools/dpkg" <<'EOF'
#!/usr/bin/env bash
case "$1" in
    --print-architecture) echo "${FAKE_ARCH:-amd64}" ;;
    -i) echo "dpkg -i $2" >>"$FAKE/events.log"; cp "$2" "$FAKE/node/rclone-version" ;;
    *) exit 9 ;;
esac
EOF
cat >"$NODE/tools/rclone" <<'EOF'
#!/usr/bin/env bash
[ "$1" = version ] || exit 9
printf 'rclone %s\n- os/version: ubuntu 24.04\n' "$(cat "$FAKE/node/rclone-version")"
EOF
cat >"$NODE/tools/systemctl" <<'EOF'
#!/usr/bin/env bash
echo "systemctl $*" >>"$FAKE/events.log"
[ -n "${FAKE_COPY_RUNNING:-}" ]
EOF
# GNU sed on the node; BSD sed on a Mac needs an empty suffix after -i.
cat >"$NODE/tools/sed" <<'EOF'
#!/usr/bin/env bash
if [ "$(uname)" = Darwin ] && [ "$1" = -i ]; then shift; exec /usr/bin/sed -i '' "$@"; fi
exec /usr/bin/sed "$@"
EOF
command -v sha256sum >/dev/null || printf '#!/usr/bin/env bash\nexec shasum -a 256 "$@"\n' >"$NODE/tools/sha256sum"
chmod +x "$BIN/ssh" "$NODE/tools/"*

# A node on v1.76.0 whose bootstrap.env carries the old pins, and an offsite dispatcher.
reset_node() {
    echo "${1:-v1.76.0}" >"$NODE/rclone-version"
    cat >"$NODE/bin/offsite" <<'EOF'
#!/usr/bin/env bash
echo "offsite $*" >>"$FAKE/events.log"
[ -z "${FAKE_CHECK_FAIL:-}" ] || { echo "no base backup younger than 26h in the copy" >&2; exit 1; }
echo "ok: 4 base backup files younger than 26h"
EOF
    chmod +x "$NODE/bin/offsite"
    printf 'WALG_VERSION=v3.0.10\nRCLONE_VERSION=%s\nRCLONE_SHA256_AMD64=%s\nRCLONE_SHA256_ARM64=%s\nOFFSITE_BUCKET=b\n' \
        "${1:-v1.76.0}" "${2:-$(printf 'a%.0s' {1..64})}" "${3:-$(printf 'c%.0s' {1..64})}" >"$NODE/etc/bootstrap.env"
}

fail() {
    echo "FAIL $*" >&2
    exit 1
}
pass() { echo "ok   $*"; }
run() {
    : >"$WORK/events.log"
    set +e
    "$SCRIPT" "$@" >"$WORK/out" 2>&1
    status=$?
    set -e
}
logged() { grep -qF -- "$1" "$WORK/events.log"; }
node_rclone() { cat "$NODE/rclone-version"; }

pins v1.76.1 "$GOOD_SUM"
reset_node
run production
[ "$status" -eq 0 ] || fail "upgrade exits 0: $(cat "$WORK/out")"
logged '-J ops@10.10.0.1 ops@10.0.1.20 export LC_ALL=C.UTF-8; bash -s -- upgrade v1.76.1' ||
    fail "it runs on database.host through the k3s node, with the pinned tag"
logged 'curl https://github.com/rclone/rclone/releases/download/v1.76.1/rclone-v1.76.1-linux-amd64.deb' || fail "the .deb of the pinned tag"
logged 'systemctl is-active --quiet offsite-copy.service' || fail "a running copy is checked before the install"
logged 'sudo dpkg -i' || fail "the package is installed"
[ "$(node_rclone)" = v1.76.1 ] || fail "the node's rclone reports the pin"
grep -qx "RCLONE_VERSION=v1.76.1" "$NODE/etc/bootstrap.env" || fail "bootstrap.env carries the tag"
grep -qx "RCLONE_SHA256_AMD64=$GOOD_SUM" "$NODE/etc/bootstrap.env" || fail "bootstrap.env carries the amd64 pin"
grep -qx "RCLONE_SHA256_ARM64=$ARM_SUM" "$NODE/etc/bootstrap.env" || fail "bootstrap.env carries the arm64 pin"
grep -qx "WALG_VERSION=v3.0.10" "$NODE/etc/bootstrap.env" || fail "bootstrap.env keeps its other lines"
logged 'sudo -u postgres' || fail "offsite check runs as postgres"
logged 'offsite check' || fail "offsite check runs"
grep -q 'installed: v1.76.0' "$WORK/out" || fail "the installed version prints first"
grep -q 'ok: 4 base backup files' "$WORK/out" || fail "the check's result prints"
pass "pins from variables.tf, installed, bootstrap.env patched, offsite check"

run production
[ "$status" -eq 0 ] || fail "a second run exits 0: $(cat "$WORK/out")"
for verb in 'curl ' 'dpkg -i' 'sudo sed'; do
    ! logged "$verb" || fail "a current node issues no $verb"
done
logged 'offsite check' || fail "a current node still runs offsite check"
grep -q 'already v1.76.1' "$WORK/out" || fail "a current node says so"
pass "already current: no install, no edit, the check still runs"

reset_node
FAKE_ARCH=arm64 FAKE_DEB=good run production
[ "$status" -eq 2 ] || fail "arm64 checks the arm64 pin, which the amd64 .deb fails: got $status"
logged 'rclone-v1.76.1-linux-arm64.deb' || fail "arm64 fetches the arm64 .deb"
pass "the architecture picks the asset and its checksum"

reset_node
run production --dry-run
[ "$status" -eq 0 ] || fail "a dry run exits 0: $(cat "$WORK/out")"
logged 'bash -s -- dry-run v1.76.1' || fail "the dry run reaches the node"
for verb in 'curl ' 'dpkg -i' 'sudo sed' 'offsite check'; do
    ! logged "$verb" || fail "a dry run issues no $verb"
done
grep -q 'pinned:    v1.76.1' "$WORK/out" || fail "a dry run prints the pinned version"
grep -q 'RCLONE_VERSION=v1.76.0' "$WORK/out" || fail "a dry run prints bootstrap.env's lines"
grep -q 'a run installs v1.76.1' "$WORK/out" || fail "a dry run says what a run does"
[ "$(node_rclone)" = v1.76.0 ] || fail "a dry run leaves the package"
pass "--dry-run reads the node and changes nothing"

reset_node
FAKE_DEB=bad run production
[ "$status" -eq 2 ] || fail "a checksum mismatch exits 2, got $status: $(cat "$WORK/out")"
for verb in 'dpkg -i' 'sudo sed'; do
    ! logged "$verb" || fail "a checksum mismatch issues no $verb"
done
grep -q 'does not match the pinned SHA-256' "$WORK/out" || fail "a checksum mismatch names the cause"
[ "$(node_rclone)" = v1.76.0 ] || fail "a checksum mismatch leaves the old package"
pass "a checksum mismatch aborts before the install"

reset_node
FAKE_COPY_RUNNING=1 run production
[ "$status" -eq 1 ] || fail "a running copy exits 1, got $status"
! logged 'curl ' || fail "a running copy downloads nothing"
grep -q 'offsite-copy.service is running' "$WORK/out" || fail "a running copy names the unit"
pass "a copy in progress is not interrupted"

reset_node
sed -i.bak '/^RCLONE_SHA256_ARM64=/d' "$NODE/etc/bootstrap.env"
run production
[ "$status" -eq 1 ] || fail "an unmatched bootstrap.env exits 1, got $status"
for verb in 'curl ' 'dpkg -i' 'sudo sed'; do
    ! logged "$verb" || fail "an unmatched bootstrap.env issues no $verb"
done
grep -q 'one RCLONE_SHA256_ARM64 line' "$WORK/out" || fail "an unmatched bootstrap.env names the line"
pass "a bootstrap.env without the three lines aborts before the install"

reset_node v1.76.1 "$GOOD_SUM" "$ARM_SUM"
FAKE_CHECK_FAIL=1 run production
[ "$status" -eq 3 ] || fail "a failing offsite check exits 3, got $status"
grep -q 'offsite check failed with v1.76.1' "$WORK/out" || fail "a failing check names the version"
pass "a failing offsite check exits 3"

pins v1.76.1 "not-a-checksum"
run production
[ "$status" -eq 1 ] || fail "an unreadable checksum pin exits 1"
grep -q 'no rclone_checksums amd64' "$WORK/out" || fail "an unreadable checksum pin names the pin"
sed -i.bak 's/^variable "rclone_version"/variable "rclone_tag"/' "$EJ_VARIABLES_TF"
run production
[ "$status" -eq 1 ] || fail "a missing version pin exits 1"
grep -q 'no rclone_version' "$WORK/out" || fail "a missing version pin names the pin"
! grep -q 'bash -s' "$WORK/events.log" || fail "an unreadable pin reaches no node"
pass "a pin that cannot be read is refused before the node"

pins v1.76.1 "$GOOD_SUM"
FAKE_UNREACHABLE=1 run production
[ "$status" -eq 1 ] || fail "an unreachable node exits 1"
grep -q 'is the tunnel up? scripts/ej.sh up production' "$WORK/out" || fail "an unreachable node names the tunnel"
run staging
[ "$status" -eq 1 ] || fail "staging exits 1"
grep -q 'staging has no off-provider copy' "$WORK/out" || fail "staging is refused with the reason"
run qa
[ "$status" -eq 1 ] || fail "an unknown environment exits 1"
pass "an unreachable node, staging and an unknown environment are refused"
