#!/usr/bin/env bash
#
# rclone-upgrade.sh — install the pinned rclone on production's database node in place, and prove the off-provider copy still answers.
#
# Usage:
#   scripts/rclone-upgrade.sh production             # install, patch bootstrap.env, read it back, offsite check
#   scripts/rclone-upgrade.sh production --dry-run   # print installed against pinned and bootstrap.env; change nothing
#
# Requires: the WireGuard tunnel (scripts/ej.sh up production), ssh with the key in ~/.ssh/config (CLUSTER_ACCESS.md), sudo on the node.
# Reaches: the database node over SSH through the k3s node; the node downloads the release from github.com.
#
# Exit 0 done, or the dry run read the node. 1 stopped before any change: a bad argument, a pin that cannot be read, a node that
# cannot be reached, a copy in progress, a failed download, or a bootstrap.env without exactly one of each RCLONE_ line. 2 the .deb
# failed its pinned SHA-256, nothing installed. 3 a check failed: the installed version, bootstrap.env read back or `offsite check`.
# On 3 the package and bootstrap.env can already carry the new version.
#
# Production only: no other environment sets `offsite_copy` (#6298). The tag and both checksums come from `rclone_version` and
# `rclone_checksums` in infra/modules/environment/variables.tf, never from here. Why it patches bootstrap.env and does not run
# offsite.sh is BACKUPS.md §8's reasoning for wal-g (#6726): the package is the only part a bump changes, and a stale copy of the
# pin makes the next offsite.sh run reinstall the old version. A second run only proves: it installs nothing that is already current.
set -euo pipefail

case "${1:-}" in
    -h | --help)
        awk '/^# Usage:/ { p = 1 } p && !/^#./ { exit } p { sub(/^# ?/, ""); print }' "$0"
        exit 0
        ;;
esac

die() {
    printf 'rclone-upgrade: %s\n' "$1" >&2
    exit 1
}

ENV="${1:-}"
case "$ENV" in
    production) ;;
    staging) die "staging has no off-provider copy, so no rclone (offsite_copy is production's only)" ;;
    *) die "expected production, got '${ENV}'" ;;
esac
shift
MODE=upgrade
case "${1:-}" in
    --dry-run) MODE=dry-run ;;
    '') ;;
    *) die "unknown argument '$1'" ;;
esac

REPO="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
CLUSTERS_DIR="${EJ_CLUSTERS_DIR:-$REPO/deploy/clusters}"
VARIABLES="${EJ_VARIABLES_TF:-$REPO/infra/modules/environment/variables.tf}"
SSH_KEY="${EJ_SSH_KEY:-$HOME/.ssh/id_ed25519_hetzner}"

# hcl_default and hcl_map_default as in upstream-node-pins.sh: anchored to the assignment, because the blocks name the version in prose.
hcl_default() {
    awk -v want="$1" '
        $0 ~ "^variable \"" want "\" \\{" { inblock = 1; next }
        inblock && /^\}/ { exit }
        inblock && /^[[:space:]]*default[[:space:]]*=/ {
            if (match($0, /"[^"]*"/)) { print substr($0, RSTART + 1, RLENGTH - 2); exit }
        }
    ' "$VARIABLES"
}

hcl_map_default() {
    awk -v want="$1" -v key="$2" '
        $0 ~ "^variable \"" want "\" \\{" { inblock = 1; next }
        inblock && /^\}/ { exit }
        inblock && /^[[:space:]]*default[[:space:]]*=[[:space:]]*\{/ { inmap = 1; next }
        inmap && $0 ~ "^[[:space:]]*" key "[[:space:]]*=" {
            if (match($0, /"[^"]*"/)) { print substr($0, RSTART + 1, RLENGTH - 2); exit }
        }
    ' "$VARIABLES"
}

[ -f "$VARIABLES" ] || die "$VARIABLES does not exist"
TAG="$(hcl_default rclone_version)"
SUM_AMD64="$(hcl_map_default rclone_checksums amd64)"
SUM_ARM64="$(hcl_map_default rclone_checksums arm64)"
# The values travel in the ssh command line, so they must be exactly what a tag and a SHA-256 look like.
[[ "$TAG" =~ ^v[0-9]+\.[0-9]+\.[0-9]+$ ]] || die "no rclone_version tag in $VARIABLES (read '${TAG}')"
[[ "$SUM_AMD64" =~ ^[0-9a-f]{64}$ ]] || die "no rclone_checksums amd64 SHA-256 in $VARIABLES (read '${SUM_AMD64}')"
[[ "$SUM_ARM64" =~ ^[0-9a-f]{64}$ ]] || die "no rclone_checksums arm64 SHA-256 in $VARIABLES (read '${SUM_ARM64}')"

DB_HOST="$(awk '/^    database:/ { d = 1 } d && /^      host:/ { gsub(/"/, "", $2); print $2; exit }' \
    "$CLUSTERS_DIR/$ENV/helm-release.yaml")"
[ -n "$DB_HOST" ] || die "no database.host in $CLUSTERS_DIR/$ENV/helm-release.yaml"

base_ssh=(ssh -i "$SSH_KEY" -o BatchMode=yes -o ConnectTimeout=5)
# The same shape as walg-upgrade.sh: production's database is a separate node behind the k3s node.
db_ssh() {
    "${base_ssh[@]}" -J ops@10.10.0.1 "ops@$DB_HOST" "export LC_ALL=C.UTF-8; $*"
}

db_ssh true 2>/dev/null || die "cannot reach the $ENV database node ($DB_HOST): is the tunnel up? scripts/ej.sh up $ENV"
echo "rclone-upgrade: $ENV database node $DB_HOST, pinned $TAG ($MODE)"

# Runs on the node. Arguments: mode, tag, amd64 SHA-256, arm64 SHA-256. Exit codes as in the header.
rc=0
db_ssh "bash -s -- $MODE $TAG $SUM_AMD64 $SUM_ARM64" <<'NODE' || rc=$?
set -euo pipefail
cd /tmp
MODE="$1" TAG="$2" SUM_AMD64="$3" SUM_ARM64="$4"
ENV_FILE=/etc/event-junkie/bootstrap.env
T=""
STARTED=0
say() { printf '  %s\n' "$*"; }
fail() {
    printf 'rclone-upgrade: %s\n' "$2" >&2
    exit "$1"
}
# An unexpected failure after the first change is a 3, never a 1, because 1 promises that nothing changed.
finish() {
    local st=$?
    [ -z "$T" ] || rm -rf "$T"
    if [ "$st" -ne 0 ] && [ "$st" -ne 2 ] && [ "$STARTED" = 1 ]; then exit 3; fi
    exit "$st"
}
trap finish EXIT
installed_version() { rclone version 2>/dev/null | awk 'NR == 1 { print $2 }' || true; }
rclone_lines() { sudo grep -E '^RCLONE_(VERSION|SHA256_AMD64|SHA256_ARM64)=' "$ENV_FILE" | sort || true; }

ARCH="$(dpkg --print-architecture)"
case "$ARCH" in
    amd64) SHA="$SUM_AMD64" ;;
    arm64) SHA="$SUM_ARM64" ;;
    *) fail 1 "unsupported architecture $ARCH" ;;
esac
DEB="rclone-$TAG-linux-$ARCH.deb"
want="$(printf 'RCLONE_SHA256_AMD64=%s\nRCLONE_SHA256_ARM64=%s\nRCLONE_VERSION=%s\n' "$SUM_AMD64" "$SUM_ARM64" "$TAG" | sort)"
installed="$(installed_version)"
have="$(rclone_lines)"

say "installed: ${installed:-none}"
say "pinned:    $TAG ($DEB)"
say "$ENV_FILE:"
printf '%s\n' "${have:-(no RCLONE_ lines)}" | sed 's/^/    /'
for key in VERSION SHA256_AMD64 SHA256_ARM64; do
    [ "$(printf '%s\n' "$have" | grep -c "^RCLONE_$key=")" -eq 1 ] ||
        fail 1 "$ENV_FILE does not hold exactly one RCLONE_$key line; nothing changed. Read it with sudo and fix it by hand"
done

if [ "$MODE" = dry-run ]; then
    if [ "$installed" = "$TAG" ]; then say "package: current"; else say "package: a run installs $TAG"; fi
    if [ "$have" = "$want" ]; then say "bootstrap.env: current"; else say "bootstrap.env: a run patches the three lines"; fi
    exit 0
fi

if [ "$installed" = "$TAG" ]; then
    say "package: already $TAG, nothing to install"
else
    # The 04:00 copy runs rclone for minutes; replacing the package under it would fail that night's copy.
    ! systemctl is-active --quiet offsite-copy.service ||
        fail 1 "offsite-copy.service is running; nothing changed. Run again when it has finished"
    T="$(mktemp -d)"
    curl -fsSL --retry 3 -o "$T/$DEB" "https://github.com/rclone/rclone/releases/download/$TAG/$DEB" ||
        fail 1 "could not download $DEB; nothing changed"
    echo "$SHA  $T/$DEB" | sha256sum -c - >/dev/null 2>&1 ||
        fail 2 "$DEB does not match the pinned SHA-256 $SHA; nothing installed"
    STARTED=1
    sudo dpkg -i "$T/$DEB" >/dev/null
    [ "$(installed_version)" = "$TAG" ] || fail 3 "installed $DEB, but rclone reports '$(installed_version)', not $TAG"
    say "package: installed $TAG"
fi

if [ "$have" = "$want" ]; then
    say "bootstrap.env: already current"
else
    STARTED=1
    sudo sed -i -e "s|^RCLONE_VERSION=.*|RCLONE_VERSION=$TAG|" \
        -e "s|^RCLONE_SHA256_AMD64=.*|RCLONE_SHA256_AMD64=$SUM_AMD64|" \
        -e "s|^RCLONE_SHA256_ARM64=.*|RCLONE_SHA256_ARM64=$SUM_ARM64|" "$ENV_FILE"
    # sed succeeds when no line matches, so read the file back.
    [ "$(rclone_lines)" = "$want" ] || fail 3 "$ENV_FILE does not carry the pinned values after the edit; fix it by hand"
    say "bootstrap.env: patched to $TAG"
fi

# A version string proves the download. `offsite check` lists the encrypted copy on Scaleway with the new binary, so it proves the
# copy path: the config, both credentials and crypt.
sudo -u postgres /usr/local/bin/offsite check | sed 's/^/  /' || fail 3 "offsite check failed with $TAG"
NODE

case "$rc" in
    0)
        if [ "$MODE" = dry-run ]; then echo "rclone-upgrade: dry run, nothing changed"; else echo "rclone-upgrade: $ENV runs $TAG and its copy answers"; fi
        ;;
    1) die "stopped on the $ENV node; nothing changed" ;;
    2) exit 2 ;;
    3)
        echo "rclone-upgrade: a check on the $ENV node failed; see BACKUPS.md §3a" >&2
        exit 3
        ;;
    *) die "ssh to the $ENV node exited $rc" ;;
esac
