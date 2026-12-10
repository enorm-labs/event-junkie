#!/usr/bin/env bash
#
# offsite-drill.sh — restore production's Scaleway copy on the staging node, from the operator's Mac.
#
# Usage:
#   scripts/offsite-drill.sh    # in a terminal of your own: it asks for the crypt password, hidden
#
# RESTORE_RUNBOOK.md §9 as one command. It creates a Scaleway key for the application
# `event-junkie-offsite-copy` that expires after a day, asks for the two crypt lines from the password
# manager, and writes them with the rclone pin from infra/modules/environment/variables.tf to
# /srv/offsite/drill.env on staging. Then it runs `restore-drill.sh --offsite` there, which restores
# into port 5433 and deletes everything again. The key is deleted on every exit.
#
# Needs the staging tunnel, and infra/.envrc with the Scaleway admin key (docs/CREDENTIALS.md #29d).
# Production is not touched. The production data stays on staging only for the drill.
set -euo pipefail

case "${1:-}" in
    -h | --help)
        awk '/^# Usage:/ { p = 1 } p && !/^#./ { exit } p { sub(/^# ?/, ""); print }' "$0"
        exit 0
        ;;
    '') ;;
    *)
        echo "offsite-drill: unknown argument '$1'" >&2
        exit 2
        ;;
esac

ROOT="$(git -C "$(dirname "$0")" rev-parse --show-toplevel)"
cd "${ROOT}"
readonly STAGING=ops@10.10.1.1
readonly VARIABLES=infra/modules/environment/variables.tf
# infra/.envrc and infra/bootstrap/.terraform are local to the main checkout, so a worktree borrows them.
INFRA="$(git worktree list --porcelain | awk '/^worktree / { print $2; exit }')/infra"
[[ -f "${INFRA}/.envrc" ]] || {
    echo "offsite-drill: ${INFRA}/.envrc is missing - infra/.envrc.example says how to create it" >&2
    exit 1
}

scw_() { direnv exec "${INFRA}" scw "$@" 2>/dev/null; }
tf_output() { direnv exec "${INFRA}" tofu -chdir="${INFRA}/bootstrap" output -raw "$1" 2>/dev/null; }
# The default of a variable in variables.tf: `default = "v1.76.0"`, or a map entry `amd64 = "…"`.
pin() { awk -v v="variable \"$1\"" -v k="$2" '$0 ~ v { p = 1 } p && $1 == k { gsub(/"/, "", $3); print $3; exit }' "${VARIABLES}"; }

for tool in direnv scw jq ssh; do
    command -v "${tool}" >/dev/null || {
        echo "offsite-drill: ${tool} is missing" >&2
        exit 1
    }
done
ssh -o ConnectTimeout=8 "${STAGING}" true || {
    echo "offsite-drill: staging does not answer - sudo wg-quick up ~/.wireguard/staging.conf" >&2
    exit 1
}

RCLONE_VERSION="$(pin rclone_version default)"
SHA_AMD64="$(pin rclone_checksums amd64)"
SHA_ARM64="$(pin rclone_checksums arm64)"
APP_ID="$(tf_output offsite_application_id)"
PROJECT_ID="$(tf_output offsite_project_id)"
if [[ -z "${RCLONE_VERSION}" || ${#SHA_AMD64} -ne 64 || ${#SHA_ARM64} -ne 64 || -z "${APP_ID}" || -z "${PROJECT_ID}" ]]; then
    echo "offsite-drill: could not read the rclone pin from ${VARIABLES} or the outputs of infra/bootstrap" >&2
    exit 1
fi

ACCESS_KEY=''
cleanup() {
    ssh -o ConnectTimeout=8 "${STAGING}" 'sudo rm -f /srv/offsite/drill.env /tmp/restore-drill.sh' 2>/dev/null || true
    if [[ -n "${ACCESS_KEY}" ]]; then
        if scw_ iam api-key delete "${ACCESS_KEY}" >/dev/null; then
            echo "deleted the temporary key ${ACCESS_KEY:0:6}…"
        else
            echo "could not delete the temporary key ${ACCESS_KEY:0:6}… - it expires by itself within a day" >&2
        fi
    fi
}
trap cleanup EXIT

echo "1/3  A Scaleway key for the drill, expiring in a day"
key_json="$(scw_ iam api-key create application-id="${APP_ID}" default-project-id="${PROJECT_ID}" \
    expires-at="$(date -u -v+1d +%Y-%m-%dT%H:%M:%SZ)" description='restore drill on staging, temporary (#6302)' -o json)"
ACCESS_KEY="$(jq -r '.access_key // empty' <<<"${key_json}")"
secret_key="$(jq -r '.secret_key // empty' <<<"${key_json}")"
unset key_json
[[ -n "${ACCESS_KEY}" && -n "${secret_key}" ]] || {
    echo "offsite-drill: the key was not created" >&2
    exit 1
}

echo "2/3  The crypt lines from the password manager entry 'event-junkie offsite crypt'."
echo "     Input is hidden. The whole line or only the value after '=' both work."
read_hidden() {
    local value
    printf '     %s: ' "$1" >&2
    IFS= read -rs value
    echo >&2
    printf '%s' "${value#*=}"
}
password="$(read_hidden RCLONE_CONFIG_CRYPT_PASSWORD)"
password2="$(read_hidden RCLONE_CONFIG_CRYPT_PASSWORD2)"
[[ -n "${password}" && -n "${password2}" && "${password}" != "${password2}" ]] || {
    echo "offsite-drill: empty or identical values" >&2
    exit 1
}

ssh "${STAGING}" 'sudo install -d -m 0700 /srv/offsite && sudo tee /srv/offsite/rclone.conf >/dev/null' <<'EOF'
[scaleway]
type = s3
provider = Scaleway
region = fr-par
endpoint = s3.fr-par.scw.cloud
no_check_bucket = true

[crypt]
type = crypt
remote = scaleway:event-junkie-offsite
filename_encryption = standard
directory_name_encryption = false
EOF
printf '%s\n' \
    "DRILL_RCLONE_VERSION=${RCLONE_VERSION}" \
    "DRILL_RCLONE_SHA256_AMD64=${SHA_AMD64}" \
    "DRILL_RCLONE_SHA256_ARM64=${SHA_ARM64}" \
    'RCLONE_CONFIG=/srv/offsite/rclone.conf' \
    "RCLONE_CONFIG_SCALEWAY_ACCESS_KEY_ID=${ACCESS_KEY}" \
    "RCLONE_CONFIG_SCALEWAY_SECRET_ACCESS_KEY=${secret_key}" \
    "RCLONE_CONFIG_CRYPT_PASSWORD=${password}" \
    "RCLONE_CONFIG_CRYPT_PASSWORD2=${password2}" |
    ssh "${STAGING}" 'sudo tee /srv/offsite/drill.env >/dev/null && sudo chmod 0600 /srv/offsite/drill.env'
unset secret_key password password2

echo "3/3  The drill on staging"
scp -q scripts/restore-drill.sh "${STAGING}:/tmp/restore-drill.sh"
ssh "${STAGING}" 'bash /tmp/restore-drill.sh --offsite'
