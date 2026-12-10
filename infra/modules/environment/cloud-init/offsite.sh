#!/usr/bin/env bash
#
# A nightly, encrypted copy of this environment's wal-g backups and the OpenTofu state to a bucket
# outside Hetzner (#6298). It exists for the day the Hetzner account is locked; BACKUPS.md § The
# off-provider copy has the design, RESTORE_RUNBOOK.md the restore from it alone.
#
# NO CREDENTIAL LIVES HERE, as in backups.sh. The operator writes /etc/offsite/credentials.env by
# hand (CLUSTER_BOOTSTRAP.md §8c). The Hetzner key is read from /etc/wal-g/credentials.env.

set -euo pipefail

# shellcheck source=/dev/null
source /etc/event-junkie/bootstrap.env

readonly CONF_DIR=/etc/offsite
readonly CRED_FILE="${CONF_DIR}/credentials.env"
readonly RCLONE_CONF="${CONF_DIR}/rclone.conf"

case "$(dpkg --print-architecture)" in
    amd64) SHA="${RCLONE_SHA256_AMD64}" ;;
    arm64) SHA="${RCLONE_SHA256_ARM64}" ;;
    *)
        echo "offsite: unsupported architecture $(dpkg --print-architecture)" >&2
        exit 1
        ;;
esac

if ! grep -qF "rclone ${RCLONE_VERSION}" < <(rclone version 2>/dev/null); then
    TMP="$(mktemp -d)"
    DEB="rclone-${RCLONE_VERSION}-linux-$(dpkg --print-architecture).deb"
    URL="https://github.com/rclone/rclone/releases/download/${RCLONE_VERSION}/${DEB}"

    if ! curl -fsSL --retry 3 "${URL}" -o "${TMP}/${DEB}"; then
        echo "offsite: could not fetch ${URL} - github.com is IPv4-only" >&2
        exit 1
    fi

    echo "${SHA}  ${TMP}/${DEB}" | sha256sum -c - >/dev/null
    dpkg -i "${TMP}/${DEB}" >/dev/null
    rm -rf "${TMP}"
fi

install -d -m 0750 -o root -g postgres "${CONF_DIR}"

# Directory names stay plain so the bucket's lifecycle rules can tell `backups/` from `tfstate/`.
# File names and contents are encrypted. `no_check_bucket`: the key cannot create buckets.
cat >"${RCLONE_CONF}" <<EOF
[hetzner]
type = s3
provider = Other
endpoint = ${BACKUP_ENDPOINT}
region = ${BACKUP_REGION}
force_path_style = true

[scaleway]
type = s3
provider = Scaleway
region = ${OFFSITE_REGION}
endpoint = s3.${OFFSITE_REGION}.scw.cloud
no_check_bucket = true

[crypt]
type = crypt
remote = scaleway:${OFFSITE_BUCKET}
filename_encryption = standard
directory_name_encryption = false
EOF
chmod 0640 "${RCLONE_CONF}"
chgrp postgres "${RCLONE_CONF}"

[[ -s "${CRED_FILE}" ]] || echo "offsite: ${CRED_FILE} is absent - nothing is copied until it is written" >&2

# `copy` and `check`, like `walg`. `--immutable` on the backups: wal-g never rewrites an object, so a
# changed one is a fault to stop on. Not on the state, which changes with every apply.
cat >/usr/local/bin/offsite <<EOF
#!/bin/bash
set -euo pipefail
set -a
source /etc/wal-g/credentials.env
source ${CRED_FILE}
set +a
export RCLONE_CONFIG=${RCLONE_CONF}
export RCLONE_CONFIG_HETZNER_ACCESS_KEY_ID="\${AWS_ACCESS_KEY_ID}"
export RCLONE_CONFIG_HETZNER_SECRET_ACCESS_KEY="\${AWS_SECRET_ACCESS_KEY}"

case "\${1:-}" in
copy)
    rclone copy --immutable "hetzner:${BACKUP_BUCKET}/${BACKUP_PREFIX}" "crypt:backups/${BACKUP_PREFIX}"
    rclone copy "hetzner:${TFSTATE_BUCKET}" crypt:tfstate
    ;;
check)
    # The copy keeps the source's time, so this asserts that wal-g made a base backup AND that it arrived.
    fresh="\$(rclone lsf -R --files-only --max-age 26h "crypt:backups/${BACKUP_PREFIX}/basebackups_005" | wc -l)"
    ((fresh > 0)) || {
        echo "no base backup younger than 26h in the copy" >&2
        exit 1
    }

    if [[ -n "\${OFFSITE_HEALTHCHECK_URL:-}" ]]; then
        curl -fsS -m 10 --retry 3 "\${OFFSITE_HEALTHCHECK_URL}" >/dev/null
    else
        echo "warning: OFFSITE_HEALTHCHECK_URL is unset in ${CRED_FILE} — this check passes into a void." >&2
    fi
    echo "ok: \${fresh} base backup files younger than 26h"
    ;;
*)
    echo "usage: offsite copy | check" >&2
    exit 2
    ;;
esac
EOF
chmod 0755 /usr/local/bin/offsite

cat >/etc/systemd/system/offsite-copy.service <<'EOF'
[Unit]
Description=Encrypted copy of the backups and the state outside Hetzner

[Service]
Type=oneshot
User=postgres
ExecStart=/usr/local/bin/offsite copy
EOF

# After walg-basebackup, which starts at 02:30 with up to 30 minutes of jitter.
cat >/etc/systemd/system/offsite-copy.timer <<'EOF'
[Unit]
Description=Nightly off-provider copy

[Timer]
OnCalendar=*-*-* 04:00:00
RandomizedDelaySec=10m
Persistent=true

[Install]
WantedBy=timers.target
EOF

cat >/etc/systemd/system/offsite-check.service <<'EOF'
[Unit]
Description=Assert the off-provider copy is fresh

[Service]
Type=oneshot
User=postgres
ExecStart=/usr/local/bin/offsite check
EOF

cat >/etc/systemd/system/offsite-check.timer <<'EOF'
[Unit]
Description=Hourly off-provider copy check

[Timer]
OnCalendar=hourly
RandomizedDelaySec=5m
Persistent=true

[Install]
WantedBy=timers.target
EOF

systemctl daemon-reload
systemctl enable --now offsite-copy.timer offsite-check.timer

echo "offsite: rclone ${RCLONE_VERSION}, ${BACKUP_PREFIX} and ${TFSTATE_BUCKET} to ${OFFSITE_BUCKET} (${OFFSITE_REGION})"
