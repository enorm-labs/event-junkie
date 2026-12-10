# Bootstrapping a cluster

From nothing to a reconciling environment. **Once per cluster**, from a laptop, in this order.

This is the one-time bring-up. **Connecting to a cluster that already exists is [CLUSTER_ACCESS.md](CLUSTER_ACCESS.md)** — that is the one you want most days.
What happens on every commit afterwards is [RELEASING.md](RELEASING.md). Why it is shaped this way is [ADR-016](../adr/ADR-016_GITOPS_DELIVERY.md) and
[PLATFORM_SETUP](PLATFORM_SETUP.md). The long-form detail behind steps 1–8 is [infra/README.md](../../infra/README.md).

**Every command below ran against a real cluster.** Both staging and production were stood up this way, through to an issued certificate. The traps at the
bottom are the ones that actually cost time, rather than the ones worth imagining. Where a step says "verify", it is because that verification caught
something.

---

## The short version

Twelve steps, about 40 minutes. **Each one is expanded below, and every step with a known failure mode links to
[Traps](#traps-in-the-order-they-bite).** Read that table first if something does not behave.

```sh
# 1-2  keypair, then apply with your address admitted for this run only
wg genkey > ~/.wireguard/staging.key && wg pubkey < ~/.wireguard/staging.key   # public half -> terraform.tfvars
cd infra/environments/staging && ../../apply.sh staging -var "admin_cidrs=$ADMIN"

# 3-5  wait ~4 min, take the node's WireGuard key, write the client config, bring the tunnel up
ssh -i ~/.ssh/id_ed25519_hetzner ops@"$IP" sudo cat /etc/wireguard/public.key
sudo wg-quick up ~/.wireguard/staging.conf && sudo wg show      # `latest handshake` or nothing worked

# 6-7  close 22 and 6443, then take the kubeconfig
../../apply.sh staging                                          # admin_cidrs back to []
ssh … sudo cat /etc/rancher/k3s/k3s.yaml | sed 's|127.0.0.1|10.10.1.1|' > ~/.kube/event-junkie-staging

# 8    the role, the database, then the secrets nothing in the repo creates
scripts/cluster-secrets.sh staging                              # again after §9, for flux-system
# 8b   /etc/wal-g/credentials.env — until this exists the node backs up nothing
# 8c   production: the Scaleway key and /etc/offsite/credentials.env — the off-provider copy

# 9-11 Flux, then verify: reconciliation, the GitHub deployment record, the certificate
flux bootstrap github --owner=enorm-labs --repository=event-junkie --branch=main --path=deploy/clusters/staging
flux --context event-junkie-staging get helmreleases -A
kubectl --context event-junkie-staging get clusterissuer,certificate -A
```

**Two steps are the ones people skip and regret.** §8b, because a node that backs up nothing looks identical to one that does. And §6, leaving `admin_cidrs`
open.

## Before you start

```sh
brew install opentofu wireguard-tools fluxcd/tap/flux kubectl helm jq   # the tool set
cd infra && ./check-capacity.sh staging                                  # is the hardware orderable?
```

You also need:

- a Hetzner API token and S3 credentials, both via `direnv` in `infra/`
- an SSH keypair whose public half is in `terraform.tfvars`
- a GitHub PAT for step 9

> **A green capacity check means "worth trying", not "will work".** Hetzner refused orders for hardware it was advertising at that moment. See
> `check-capacity.sh`'s header.

## 1 · Your WireGuard keypair — _before_ the apply

The public half is an input to the apply. The node generates the server's half at first boot.

```sh
umask 077 && mkdir -p ~/.wireguard
wg genkey > ~/.wireguard/staging.key     # private — never leaves this machine
wg pubkey < ~/.wireguard/staging.key     # public  — paste into terraform.tfvars → wireguard_peers
```

## 2 · Apply the infrastructure

`admin_cidrs` goes on the command line **for this run only** — the tunnel does not exist yet, so without it the node boots unreachable.

```sh
cd infra/environments/staging
ADMIN="[\"$(curl -s https://ifconfig.me)/32\",\"$(dig +short myip.opendns.com @resolver1.opendns.com | tail -1)/32\"]"
../../apply.sh staging -var "admin_cidrs=$ADMIN"     # 8 to add: network, subnet, firewall, 2 Primary IPs, server, PGDATA volume, its attachment
```

Two addresses, not one: behind an HTTP proxy `ifconfig.me` reports the proxy's egress while SSH and WireGuard arrive from elsewhere. The `dig` goes over
unproxied UDP.

## 3 · Wait for cloud-init, then check it properly

Give it **3–4 minutes** (207 s on the first real run). Port 22 is not open the moment `apply` returns.

```sh
IP=$(tofu output -raw k3s_ipv4)
ssh -i ~/.ssh/id_ed25519_hetzner ops@"$IP" 'sudo tail -5 /var/log/cloud-init-output.log; sudo tail -1 /var/log/event-junkie/harden.log; systemctl is-active k3s postgresql wg-quick@wg0 prometheus-node-exporter'
```

Expect `boot: every step succeeded`, `cloud-init finished after …`, `harden: done` and four × `active`. **Do not use `cloud-init status`** — see traps.

`boot: failed: harden` names each script that failed. The other scripts still ran, so the tunnel is usually up. Each script's output is in
`/var/log/event-junkie/<name>.log`, and `harden.sh` names its failed line. Fix the cause, then run the script again by hand: every script here is idempotent.

## 4 · Collect the server's public key and write your client config

```sh
ssh -i ~/.ssh/id_ed25519_hetzner ops@"$IP" sudo cat /etc/wireguard/public.key    # the one value only the node has

umask 077
cat > ~/.wireguard/staging.conf <<EOF
[Interface]
PrivateKey = $(cat ~/.wireguard/staging.key)
Address    = 10.10.1.2/32
[Peer]
PublicKey  = <the key printed above>
Endpoint   = $IP:51820
AllowedIPs = 10.10.1.0/24
PersistentKeepalive = 25
EOF
```

## 5 · Bring the tunnel up and verify the handshake

```sh
sudo wg-quick up ~/.wireguard/staging.conf
sudo wg show                                          # must print `latest handshake` — nothing else proves it
ssh -i ~/.ssh/id_ed25519_hetzner ops@10.10.1.1        # the node, over the tunnel
```

No handshake almost always means outbound UDP/51820 is blocked. **Test from a phone hotspot before suspecting the node.**

## 6 · Close the door

Only once step 5 works.

```sh
../../apply.sh staging         # no -var: admin_cidrs falls back to [] — 0 to add, 1 to change
```

```sh
nc -z -G 5 "$IP" 22 || echo "22 unreachable — correct"      # verify from outside the tunnel
nc -z -G 5 "$IP" 6443 || echo "6443 unreachable — correct"
```

Only `51820/udp` remains open, and WireGuard never answers an unauthenticated packet.

## 7 · Kubeconfig

**On your laptop.** The `ssh` fetches a file. It is not somewhere to stand.

```sh
mkdir -p ~/.kube
ssh -i ~/.ssh/id_ed25519_hetzner ops@10.10.1.1 sudo cat /etc/rancher/k3s/k3s.yaml \
  | sed 's|127.0.0.1|10.10.1.1|' > ~/.kube/event-junkie-staging      # 10.10.1.1 is one of the cert's SANs
chmod 600 ~/.kube/event-junkie-staging

export KUBECONFIG=~/.kube/event-junkie-staging
kubectl config rename-context default event-junkie-staging           # k3s names everything `default`
kubectl --context event-junkie-staging get nodes                     # Ready
```

Add `10.10.1.1  staging.event-junkie.de` to `/etc/hosts` — the name has no public record by design.

## 8 · The database, and the hand-made secrets — _before_ Flux

Nothing creates these: `postgres.sh` stops at "a server is running", and the chart never templates a password. Do them now, or the first reconcile installs a
crash-looping importer.

```sh
PGPASS="$(LC_ALL=C tr -dc 'A-Za-z0-9' </dev/urandom | head -c 40)"    # generated, never typed or printed

# role + database. SQL over stdin so the password never lands in the node's process list.
printf "CREATE ROLE events WITH LOGIN PASSWORD '%s';\nCREATE DATABASE events OWNER events;\n" "$PGPASS" \
  | ssh -i ~/.ssh/id_ed25519_hetzner ops@10.10.1.1 'sudo -u postgres psql -v ON_ERROR_STOP=1'

# The `events-db` Secret is NOT created here any more: it is committed encrypted and Flux
# decrypts it (SECRETS.md). That inverts this step — the git copy is the source of truth, so an
# EXISTING environment's role password must MATCH it rather than be freshly generated:
#
#   PGPASS="$(sops --decrypt deploy/clusters/staging/secrets/events-db.yaml \
#              | yq '.data.password' | base64 -d)"
#
# Use the generated value above only for a genuinely new environment, and encrypt it into git in
# the same sitting. A role and a Secret that disagree is a CrashLoopBackOff whose cause is two
# files apart.
kubectl --context event-junkie-staging create namespace event-junkie

# The observability stack's namespace, on both clusters (#880). Created here because the two
# Secrets below land in it before Flux exists to declare it — the declaration in the cluster's
# kustomization.yaml then adopts it, labels and all.
kubectl --context event-junkie-staging create namespace observability

# staging only — production solves HTTP-01 and holds no Hetzner token at all.
# In `cert-manager`, NOT the release namespace: a ClusterIssuer resolves secret refs there.
kubectl --context event-junkie-staging create namespace cert-manager
kubectl --context event-junkie-staging create secret generic hetzner -n cert-manager \
  --from-literal=token="<an hcloud API token with read+write>"

# Flux's own namespace exists only after `flux bootstrap` in §9, so this one comes AFTER it —
# it is listed here to keep every hand-made object in one place. Nothing in the repository
# creates it: the token is `contents: write` on a public repo, so encrypting it into git would
# publish its ciphertext permanently (SECRETS.md). #565.
kubectl --context event-junkie-staging create secret generic github-dispatch -n flux-system \
  --from-literal=token="<the event-junkie-staging-github-dispatch PAT>"
```

**The owner of this PAT receives the Flux failure emails.** Set up that account as [PLATFORM_SETUP.md §3.1](PLATFORM_SETUP.md#31-deployment-visibility-on-github) tells you.

**Verify before Flux depends on it** — this also exercises the `pg_hba` private-network rule:

```sh
printf '%s\n' "$PGPASS" | ssh -i ~/.ssh/id_ed25519_hetzner ops@10.10.1.1 \
  'read -r p; PGPASSWORD="$p" psql -h 10.1.1.10 -U events -d events -tAc "SELECT current_user, current_database()"'
unset PGPASS                                                          # expect: events|events
```

`events-db`, `events-bff-db` and `postgres-exporter` are committed encrypted and restored by Flux ([SECRETS.md](SECRETS.md)). **Thirteen hand-made objects
are left, and one command creates them**
from the Keychain:

```sh
scripts/cluster-secrets.sh staging --check   # what the cluster lacks or holds differently; changes nothing
scripts/cluster-secrets.sh staging           # create or update all of them
```

1. **Create the database roles first.** `postgres-exporter` and `events-bff-db` log in as `metrics` and `bff`, and those are `psql` by hand
   ([SECRETS.md](SECRETS.md) §postgres-exporter and §events-bff-db). Each password must match its encrypted file in git. The Keychain items keep a copy.
2. **Run it before §9, then again after.** `flux-system` exists only after `flux bootstrap`. The first run skips the Secrets there and says so.
3. **A missing Keychain item stops the run before it writes anything.** The message names the item and the Secret. The items are listed in
   [CREDENTIALS.md](../CREDENTIALS.md) § What is in the macOS Keychain.

The script strips the newline that `security find-generic-password -w` appends, and it percent-encodes the password in `DATA_SOURCE_NAME`. Both traps once
produced a credential that looked right and authenticated against nothing. A hand-typed Secret still meets them, so read the script before you type one.

The two below are hand-made for the same deliberate reason. This repository is public, and encrypting a secret into it publishes the ciphertext for good:

| Secret            | Namespace      | Why not encrypted                                                                                 | Production too?                     |
| ----------------- | -------------- | ------------------------------------------------------------------------------------------------- | ----------------------------------- |
| `hetzner`         | `cert-manager` | Read+write on the whole Hetzner account, and it takes two minutes to recreate                     | **No** — production solves HTTP-01  |
| `github-dispatch` | `flux-system`  | `contents: write` on this repository, which under ADR-016 is one ruleset away from cluster access | **Yes** — with its own separate PAT |

**Order matters for the `flux-system` Secrets.** `flux-system` does not exist until `flux bootstrap` runs in §9, so the second run of the script creates them. Until it exists, the `github-dispatch` Provider reconciles into a failed state and records no deployment. Nothing else is affected, and nothing needs restarting once it lands.

### Prove the dispatch token's scope, because existence is not the check

**That paragraph covers a _missing_ Secret, which fails loudly.** It has no answer for one that is present and read-only. That is the case that stays
invisible, and production ran nine days that way ([#872](https://github.com/enorm-labs/event-junkie/issues/872)). The Environments tab stayed empty. An
environment that never deployed looks the same.

A write is the only thing that separates the two, because the read path succeeds under both:

```sh
TOKEN=$(kubectl --context event-junkie-staging get secret github-dispatch -n flux-system \
  -o jsonpath='{.data.token}' | base64 -d)
curl -sS -o /dev/null -w '%{http_code}\n' -X POST \
  -H "Authorization: Bearer $TOKEN" -H 'Accept: application/vnd.github+json' \
  https://api.github.com/repos/enorm-labs/event-junkie/dispatches \
  -d '{"event_type":"token-scope-probe"}'; unset TOKEN
```

`204` is the answer. `403` is [#872](https://github.com/enorm-labs/event-junkie/issues/872) again.

**Both tokens passed this check** — production when #872 was fixed, staging in
[#875](https://github.com/enorm-labs/event-junkie/issues/875), which returned `204`. So this is a
check for a new cluster, a rotation or a regeneration, not something the current pair still owes.

**Use a probe event type nothing listens for, and never the real one.** `repository_dispatch` starts only a workflow whose `types:` list matches.
`token-scope-probe` therefore reaches the API and runs nothing. The real type is `HelmRelease/event-junkie.flux-system`. Send that one by hand, and
`deployment-status.yml` writes a **GitHub deployment for a rollout that never happened.** It is permanent, on the one page this repository maintains to state
what is running. That trap is one word away from this command.

**`GET /repos/{owner}/{repo}` is not a substitute, and its `permissions` object is a trap.** It returns `200` for a read-only token. The object reads
`{"admin": true, "push": true}`, which is the **authenticating user's role** and not the token's granted scopes. It looks like the answer while it describes
something else.

**Re-run this after every regeneration, not only at first creation.** Regeneration of a fine-grained PAT can reset its permissions. #872's token was correct
when it was checked before regeneration. The regenerated one was read-only, and GitHub's interface does not make that obvious.

**This is a different failure from expiry.** An expired token stops working on a known date. A wrongly scoped one never worked, and it has no date attached.
`credential-expiry-reminder.yml` watches both. Its `check` job reads the dates in its `CREDENTIALS` table. Its `dispatch-records` job opens an issue when a publish gets no
deployment record, and that issue points back to this probe.

**What `204` does not prove:** that the token is scoped to this repository alone. Nor that it is this cluster's own PAT and not a copy of the other
cluster's. Both matter, because per-cluster tokens keep "which cluster wrote that" answerable at the API level. Only the token's page in the GitHub UI shows
them.

## 8b · The backup credential — _the node is not backing anything up until you do this_

`backups.sh` installed wal-g, turned on `archive_mode` and started two timers. Every one of them is failing right now. It could not do otherwise. The S3 access key
would need to travel through `user_data`, which is state. So the machine gets the mechanism, and you supply the authority. The reasoning, and what
it costs, is [BACKUPS.md](BACKUPS.md) §5.

**This is the step a node rebuild silently undoes**, exactly like the `events` password. Put it in the rebuild checklist, not in your memory.

```sh
# The same project-scoped S3 key pair the state bucket uses — Hetzner has no finer grain.
# HEALTHCHECK_URL is what turns "the timers are failing" into an alert rather than a silence:
# a healthchecks.io check with a 26-hour period and a 2-hour grace (#518).
ssh -i ~/.ssh/id_ed25519_hetzner ops@10.10.1.1 'sudo install -d -m 0750 -o root -g postgres /etc/wal-g && \
  sudo tee /etc/wal-g/credentials.env >/dev/null && sudo chmod 0640 /etc/wal-g/credentials.env && \
  sudo chgrp postgres /etc/wal-g/credentials.env' <<'EOF'
AWS_ACCESS_KEY_ID=...
AWS_SECRET_ACCESS_KEY=...
HEALTHCHECK_URL=https://hc-ping.com/...
EOF
```

### The healthchecks.io check — create it before the credential file, not after

`HEALTHCHECK_URL` above is not optional decoration, and there is no URL to paste until the check exists. **[HEALTHCHECKS.md](HEALTHCHECKS.md) is the procedure**
— what to create, how to wire a node to it, and how to prove it fires. It is a separate page because the same account and channel carry the site probe (#271)
and anything else that alerts from outside. It outgrew being a paragraph in the backup section.

The one-line version: create `walg-<environment>` (period 26h, grace 2h), then paste its ping URL into the `HEALTHCHECK_URL` line above. Run
`sudo -u postgres walg check` to make it go green immediately, rather than at the top of the next hour.

**`walg check` says so when you have not**, on every hourly run:

```
warning: HEALTHCHECK_URL is unset in /etc/wal-g/credentials.env — this check passes into a void.
```

That line exists because the two states are otherwise indistinguishable from outside. A dead-man's switch that is not wired up reports exactly what a healthy
one does (#518).

Then take the first base backup by hand, rather than waiting for 02:30. The failure you want to find is this one, and you want to find it now:

```sh
ssh -i ~/.ssh/id_ed25519_hetzner ops@10.10.1.1 'sudo systemctl start walg-basebackup && sudo -u postgres walg check'
# expect: ok: newest <timestamp>, disk NN%
```

**`walg check` failing is the whole design working**, and a green `systemctl status` on the timer is not the same claim — BACKUPS.md §6.

### Prove the alert, once, by breaking it on purpose

**An alert nobody ever saw fire is the same class of belief as an untested backup**, which is the argument this whole section rests on. The drill is in
[HEALTHCHECKS.md](HEALTHCHECKS.md), along with the log of when it last ran. It covers inducing the disk assertion, watching the check go red, and the two
things that catch people out.

**Once per bucket, not per cluster**, and **already done for `event-junkie-backups`** — the retention backstop the privacy notice depends on
([#277](https://github.com/enorm-labs/event-junkie/issues/277)). Only needed again for a new bucket:

```sh
cd infra && direnv exec . aws s3api put-bucket-lifecycle-configuration \
  --endpoint-url https://fsn1.your-objectstorage.com --bucket event-junkie-backups \
  --lifecycle-configuration '{"Rules":[{"ID":"retain-30-days","Status":"Enabled",
    "Filter":{"Prefix":""},"Expiration":{"Days":35}}]}'
```

**35 rather than 30, and no versioning on this bucket.** Both are deliberate and both have a failure mode attached — BACKUPS.md §3 and §4 before changing
either.

## 8c · The off-provider copy — _production only_

`offsite.sh` installed rclone and two timers on production's PostgreSQL node, `10.0.1.21`. Like §8b, they fail until you write the credential. The design is
[BACKUPS.md](BACKUPS.md) §3a, and [ADR-062](../adr/ADR-062_AN_ENCRYPTED_COPY_OF_THE_BACKUPS_LIVES_AT_SCALEWAY.md) has the reasoning. A node rebuild undoes this
step too.

**First, the Scaleway side exists.** A new Scaleway organisation must activate Object Storage before the apply. Create one bucket in the console with
**Activate 90-day free trial** ticked, then delete it. Until then every S3 call answers `403 Forbidden`, and the change takes about a minute to
reach the API. `infra/apply.sh bootstrap` creates the project, the locked bucket, the IAM application and its policy. Then make the
node's API key by hand, because a key declared in OpenTofu puts its secret into state:

```sh
cd infra/bootstrap
scw iam api-key create application-id="$(tofu output -raw offsite_application_id)" \
  default-project-id="$(tofu output -raw offsite_project_id)" description="production PostgreSQL node, offsite copy"
# The secret key is shown once. It goes into the file below and nowhere else.
```

**Then the crypt password and salt.** Generate them on the node, where rclone now is. **Store both lines in the password manager before anything else.** They
are the only way to read the copy. There is no reset.

```sh
ssh -J ops@10.10.0.1 ops@10.0.1.21 'for i in 1 2; do rclone obscure "$(openssl rand -base64 32)"; done'
```

Create the healthchecks.io check `offsite-production` (period 26h, grace 2h, [HEALTHCHECKS.md](HEALTHCHECKS.md)). Then write the file:

```sh
ssh -J ops@10.10.0.1 ops@10.0.1.21 'sudo tee /etc/offsite/credentials.env >/dev/null && \
  sudo chmod 0640 /etc/offsite/credentials.env && sudo chgrp postgres /etc/offsite/credentials.env' <<'EOF'
RCLONE_CONFIG_SCALEWAY_ACCESS_KEY_ID=...
RCLONE_CONFIG_SCALEWAY_SECRET_ACCESS_KEY=...
RCLONE_CONFIG_CRYPT_PASSWORD=...
RCLONE_CONFIG_CRYPT_PASSWORD2=...
OFFSITE_HEALTHCHECK_URL=https://hc-ping.com/...
EOF
```

The Hetzner key is not in it: `offsite` reads `/etc/wal-g/credentials.env`, so §8b comes first.

Copy once by hand, then prove the two claims the design rests on. The copy is readable, and the node's key cannot delete:

```sh
ssh -J ops@10.10.0.1 ops@10.0.1.21 'sudo systemctl start offsite-copy && sudo -u postgres offsite check'
# expect: ok: N base backup files younger than 26h

ssh -J ops@10.10.0.1 ops@10.0.1.21 'sudo -u postgres bash -c "set -a; . /etc/offsite/credentials.env; set +a
  export RCLONE_CONFIG=/etc/offsite/rclone.conf
  rclone copyto /etc/hostname scaleway:event-junkie-offsite/backups/probe/hostname
  rclone deletefile scaleway:event-junkie-offsite/backups/probe/hostname"'
# expect: AccessDenied. The probe expires with the backups.
```

**On a node that booted before `offsite.sh` existed**, install it by hand, as in § Applying a `cloud-init` fix without rebuilding. Append the six
`offsite_env` lines of `cloudinit.tf` to `/etc/event-junkie/bootstrap.env`, with the values from `variables.tf`. Then copy the script and run it:

```sh
scp -J ops@10.10.0.1 infra/modules/environment/cloud-init/offsite.sh ops@10.0.1.21:/tmp/offsite.sh
ssh -J ops@10.10.0.1 ops@10.0.1.21 'sudo install -m 0700 /tmp/offsite.sh /opt/event-junkie/offsite.sh && sudo /opt/event-junkie/step.sh offsite'
```

## 9 · Flux

Two repository settings have to be right first, and neither is a token scope:

```sh
gh api orgs/enorm-labs --jq .deploy_keys_enabled_for_repositories       # must be true
gh api repos/enorm-labs/event-junkie/rulesets --jq '.[] | {name, enforcement}'
```

- **Deploy keys must be enabled** for the org, or bootstrap fails at `422 Deploy keys are disabled for this repository`
- **Bootstrap pushes directly to `main`**, which the `main` ruleset forbids. Disable it (or add a bypass) for the two pushes, and **turn it back on immediately
  after**. With Flux live, branch protection is the control that replaces the kubeconfig

PAT scopes: classic `repo`, or fine-grained with **Contents: RW**, **Administration: RW**, **Metadata: RO**.

```sh
flux bootstrap github --owner=enorm-labs --repository=event-junkie \
  --branch=main --path=deploy/clusters/staging      # commits gotk-*, installs controllers, creates a read-only deploy key
```

Do **not** pass `--token-auth`. It stores the PAT in the cluster instead of a deploy key.

Then re-enable the ruleset and confirm:

```sh
gh api repos/enorm-labs/event-junkie/rulesets/<id> --jq '{enforcement, bypass_actors}'   # active, []
```

## 9b · Upgrading Flux afterwards — Renovate's job, not another bootstrap

**`flux bootstrap` installs Flux once. It is not how Flux is upgraded.** Renovate watches
`gotk-components.yaml` in both clusters (#384, ADR-024) and opens a grouped pull request when a
release lands. A second bootstrap would mean turning the branch ruleset off for two more direct
pushes to `main`. That is everything §9 warns about, for something a reviewable pull request already
does.

**Why this is safe here, and the one condition it depends on.** Every local customisation is
a kustomize patch in `flux-system/kustomization.yaml`. That covers the SOPS `decryption` patch (#416)
and the Pod Security Admission labels (#604). None of them edits `gotk-components.yaml`, which opens
with `DO NOT EDIT`. Renovate replacing that file therefore destroys nothing. **Keep it that way.** A
customisation written into the generated file now has two ways to disappear silently.

**Renovate edits the version strings. It does not regenerate the file.** Measured on the first real
pull request (#1075): 72 version labels, 8 image tags, 2 header comments, and nothing else. For
v2.9.4 to v2.9.5 that was complete, and provably so. A release that also changes RBAC, a controller
flag or a resource limit is different. The manifest would then carry the new version and the old
structure. It would render, validate and reconcile without complaint. Step 1 catches that, and it is
first because it is the check that fails silently.

**What to check before merging one**, in order:

1. **Prove the bump is complete.** With a `flux` CLI at the proposed version:

    ```sh
    flux install --export \
      --components=source-controller,kustomize-controller,helm-controller,notification-controller \
      | diff - deploy/clusters/staging/flux-system/gotk-components.yaml
    ```

    **Empty output means complete.** Any output is what the string edit could not reach, and the pull
    request needs a real regeneration on top of it.

2. **Pod Security Admission, which the patch itself tells you to re-check.** `enforce: restricted`
   on `flux-system` rests on one check. Every controller _in the previous manifest_ carries
   `runAsNonRoot`, `seccompProfile: RuntimeDefault`, `capabilities.drop: [ALL]` and no hostPath
   volumes. Confirm that still holds for the regenerated set. **A controller that violates it will not
   schedule.** That takes every deploy with it, including the one that would relax the label.
3. **Both patches still apply:** `kustomize build deploy/clusters/staging/flux-system` renders, and
   the `flux-system` Kustomization still carries `spec.decryption`.
4. **`FLUX_VERSION` in `validate-chart.yml`.** That pins the CLI that validates these manifests.
   Renovate watches it and `gotk-components.yaml` separately. The CLI and the controllers are
   separate things, so a Flux release opens **two** pull requests. **Merge them together.** The two
   drifting apart is how this gap was found — staging ran v2.9.4 while CI validated with 2.9.5.
5. **Staging first.** It reconciles ahead of production and is the only real test.

## 10 · Verify the reconciliation

```sh
flux --context event-junkie-staging get sources all -A        # GitRepository, OCIRepository, HelmRepositories
flux --context event-junkie-staging get helmreleases -A       # cert-manager → webhook → event-junkie, in that order
kubectl --context event-junkie-staging get pods -A
```

Success looks like `Helm test succeeded … 2 test hooks completed successfully` on the app release — the chart's own smoke tests, run where the workloads are
because CI cannot reach here (ADR-033). It reads `1 test hook` while `tests.smoke.enabled` is still false on this cluster.

**Then check that the reconcile reached GitHub**, which is the half that has no evidence inside the cluster (#565):

```sh
gh api 'repos/enorm-labs/event-junkie/deployments?environment=staging' --jq '.[0] | {environment, ref, created_at}'
```

A deployment record from the last few minutes is the evidence. **`flux get alerts` is not.** `Provider` and `Alert` in
`notification.toolkit.fluxcd.io/v1` have no `status` field, so no condition shows a rejected dispatch.

No record usually means one of three things:

1. The `github-dispatch` Secret from §8 is missing.
2. Its PAT expired. [CREDENTIALS.md](../CREDENTIALS.md) #15 and #15a list both PATs.
3. Its PAT cannot write. Run the probe in §8.

After bootstrap, the `dispatch-records` job in `credential-expiry-reminder.yml` makes this check every day. It opens an issue when a publish has no record
after it ([#1003](https://github.com/enorm-labs/event-junkie/issues/1003)).

There is exactly one Provider per cluster. **Do not add a second one to post commit statuses** ([#567](https://github.com/enorm-labs/event-junkie/issues/567)): a
HelmRelease reports a chart version, not a commit, so it cannot work.

## 11 · Verify the certificate

The last thing to come up, and the one most likely to sit quietly stuck.

```sh
kubectl --context event-junkie-staging get clusterissuer,certificate -A
kubectl --context event-junkie-staging get challenge -A \
  -o jsonpath='{range .items[*]}{.metadata.name}={.status.state} {.status.reason}{"\n"}{end}'
```

`Certificate … READY True`, and the challenge reaches `valid`. **While it is pending, the error lives on the `challenge`, not on the Certificate** — the
Certificate only ever says "not ready".

Confirm what was actually issued:

```sh
kubectl --context event-junkie-staging get secret event-junkie-staging-tls -n event-junkie \
  -o jsonpath='{.data.tls\.crt}' | base64 -d | openssl x509 -noout -subject -issuer -ext subjectAltName
```

> **The issuer will say `(STAGING)`, and that is deliberate — the certificate is not browser-trusted.**
> `deploy/clusters/staging/issuer/cluster-issuer.yaml` points at Let's Encrypt's _staging_ ACME endpoint. The production rate limit is **per registered domain**, and
> `event-junkie.de` is the same registered domain production uses. Burning it here would lock production out for a week.
>
> So `https://staging.event-junkie.de` shows a certificate warning, by choice. What it proves is the **mechanism**: DNS-01 through the Hetzner webhook, for a
> hostname with no public `A` record. That is what staging existed to establish.
>
> **It stays on the staging CA, and that was reconsidered rather than inherited ([#265](https://github.com/enorm-labs/event-junkie/issues/265)).** Once DNS-01
> was known to work, switching looked like one value. But production issues over **HTTP-01**, so pointing staging at the production endpoint would rehearse ACME
> account registration and nothing else. It would also spend the shared domain's rate limit on the environment that is _meant_ to break. Nobody sees the
> warning from outside the tunnel.

**On production, the natural renewal is the HTTP-01 drill** (#1892). Let's Encrypt keeps a validated authorisation for
30 days, and cert-manager renews at 30 days remaining, which is day 60. So every renewal after the first runs a full
challenge. The first after go-live is due around 2026-11-23. On that day, run the two commands above with
`--context event-junkie-production` and see the challenge reach `valid`. `ej-certificate-expiry` fires below 14 days if a
renewal fails quietly. **`cmctl renew` within 30 days of the last challenge proves nothing**: it reuses the authorisation
and runs no challenge.

**If a challenge fails at `Present`, fixing the config is not enough.** See the last row of the traps table.

---

## 11b · Seeding the event sources — three steps, and the order is load-bearing

A cluster with a certificate still serves an empty site. Nothing seeds the sources: no migration
inserts a row, and the generated `dev-seed.http` is written for a local run. Production ran green and empty for
nine days before anybody noticed (#876).

`http/importer/seed/venues/` is the source of truth for the venues and their sources, one JSON file
per venue (#2824). `scripts/seed-sources.py` reads that directory and writes it to any environment, so there
is no second copy to drift.

**The admin API has no authentication, and the tunnel is what keeps it private.** The importer has
no ingress backend on any cluster. So every command here goes through a port-forward
([CLUSTER_ACCESS.md](CLUSTER_ACCESS.md) §6a):

```sh
kubectl --context event-junkie-staging -n event-junkie \
  port-forward svc/event-junkie-importer 18081:8081
```

**Forward to 18081, not 8081.** A local importer owns 8081. With `--env staging`, both scripts refuse
to run unless a `kubectl --context event-junkie-staging` forward holds 18081. They also refuse to
write to a cluster until you pass `--yes`, and the refusal prints the environment and the row count.

### Before any of it: the source must be in the licence review

`RESULTS.tsv` is keyed on the source name. Step 3 refuses while a source has no verdict. So a source
added to the seed file needs its row there **before** it is seeded, not after. The review covered
neither ROSA nor Sisyphos when [#1782](https://github.com/enorm-labs/event-junkie/issues/1782)
seeded them. Both were read first, and both are `UNCLEAR`. §3 of
[licence-review/README.md](../licence-review/README.md) says what each verdict needs. An agent may
record `UNCLEAR`. A person confirms the other two.

### The three steps

```sh
python3 scripts/seed-sources.py         --env staging --apply --yes  # 1
python3 scripts/apply-licence-review.py --env staging --apply --yes  # 2
python3 scripts/seed-sources.py         --env staging --enable --yes # 3
```

**Step 1 creates every source disabled, and that is the point of the order.** A source with no
import history is always due, and `ScheduledImportService` ticks every 60 seconds. An enabled source
is therefore imported about a minute after you create it.

**Step 2 writes the licence verdicts** from `docs/licence-review/RESULTS.tsv` (#283). Two venues
forbid their descriptions and images. A source with `NULL` licence columns displays everything, so
those two must carry `PROHIBITED` before any import runs. `V007` cleared prohibited material once,
in the migration, and it does not run again — material stored after that stays stored.

**Step 3 hands the sources to the scheduler.** It refuses while any source is unreviewed. One
source is expected to stay unreviewed: the venue whose site answers our user agent with `406`, which
`docs/licence-review/README.md` §6 records. `--allow-unreviewed` acknowledges that one.

Step 3 also makes production fetch 88 third-party websites for the first time. Do it deliberately.

### The dry run is the drift report

Omit `--apply` and nothing is written. The output names what the target is missing, and what the
target holds that the file does not:

```
http/importer/seed/venues: 112 venues, 112 event sources
http://localhost:18081 holds 112 venues and 112 sources
  to create: 0 venues, 0 sources
```

That is how you compare two environments. Run it against each context and read the two reports.
Nothing is ever deleted: a row the file does not carry is drift to explain, not to remove.

### A report nobody runs is not a report

The dry run answered the ROSA and Sisyphos question from the first day they were merged, and nobody
asked it for months. `--site` makes the same comparison from outside the cluster, against the public
`/api/venues` listing, so it needs no port-forward and no credentials. A seed venue with `closedOn`
must be in the `/api/venues?closed=true` listing instead:

```sh
python3 scripts/seed-sources.py --site https://event-junkie.de
```

It writes nothing, and its exit code is the report: 0 no drift, 1 drift, 2 the comparison could not
be made. [`seed-drift.yml`](../../.github/workflows/seed-drift.yml) runs it daily and opens one
issue on drift. **It compares venues, not sources**, because no source listing is public, and it
covers production alone, because staging is not on the public internet.

### The source list is data, and this is the decision

It could have been a migration or a manifest the importer applies at startup. It is neither. The
list changes when a person adds a venue, which is not a schema change and not a deploy. Keeping it
as data, with one checked-in record and one script that applies it, gives the same repeatability
without tying a venue to a release.

## 12 · Standing an environment up dark — and rehearsing TLS before go-live

Production was applied this way: everything running, nothing resolving.

`public_web` only gates the 80/443 firewall rules, so a dark environment is still fully reachable over the tunnel. **The go-live switch is `publish_dns`**, in
`infra/environments/production/variables.tf`, and it defaults to `false`. It swaps rather than adds. False publishes one throwaway name, `prod-check`, at the
same addresses. True publishes the apex and `www`, and `prod-check` disappears in the same apply.

**The throwaway name exists because production solves HTTP-01**, which needs Let's Encrypt to reach the host _by name_. With nothing resolving, no certificate
can issue and the whole TLS path stays untested until the day it matters. One name nobody is looking for exercises all of it.

The `cluster-issuer` Kustomization creates the real `letsencrypt-production` ClusterIssuer. On a fresh cluster it reports a failure until cert-manager's CRDs
exist, then it succeeds on a retry. The rehearsal uses a temporary issuer, which **must not** share that name, because you delete it afterwards:

```sh
# ClusterIssuer letsencrypt-rehearsal: acme-v02, http01 solver, ingressClassName traefik.
# Certificate prod-check-tls in `default`, dnsNames: [prod-check.<domain>]. Then:
kubectl --context event-junkie-production get certificate,order -n default
```

Expect **Ready in about 50 seconds**, `order` `valid`:

```
subject=CN=prod-check.event-junkie.de
issuer=C=US, O=Let's Encrypt, CN=YR1          # a real intermediate, not (STAGING) Pretend Pear
tls.crt contains 3 certificates
openssl verify -CAfile <system roots> -untrusted <chain> <leaf>   ->  OK
```

That proves DNS, the firewall, the CAA record, Traefik and ACME reachability, all at once. **Delete the issuer, the certificate, its Secret and the ACME account
key afterwards.** The rehearsal is not a canary, and a left-behind certificate renews every sixty days against a rate limit you want at go-live.

**What it does not prove** is serving. With the application suspended there is no Ingress for that hostname, so `curl https://prod-check…` fails the handshake
even though the certificate is valid and trusted. That is the absence of a workload, not a TLS fault, and it is worth expecting rather than debugging.

`prod-check.<domain>` is a different name from the apex. So it costs one of Let's Encrypt's fifty certificates per registered domain per week, and leaves all
five duplicate slots for `event-junkie.de` itself.

### Going dark, and going live again

Production is public since 2026-09-24 (#939). Four changes in four places switch it between dark and live. The first
two change what the cluster serves. The last two keep the monitoring on the name that resolves.

| #   | Change                                                        | Dark                                                        | Live                               | Where                                          |
| --- | ------------------------------------------------------------- | ----------------------------------------------------------- | ---------------------------------- | ---------------------------------------------- |
| 1   | `publish_dns`, then a targeted apply                          | `false`                                                     | `true`                             | `infra/environments/production/variables.tf`   |
| 2   | `ingress.host`, `ingress.redirectHosts` and `ingress.noindex` | `prod-check.event-junkie.de`, `[]` and `true`, as overrides | the chart's defaults, no overrides | `deploy/clusters/production/helm-release.yaml` |
| 3   | The `SITE_URL` repository variable                            | `https://prod-check.event-junkie.de`                        | **deleted**                        | GitHub → Settings → Variables                  |
| 4   | The Better Stack monitor's URL                                | `prod-check`                                                | the apex                           | the Better Stack console, monitor `4876693`    |

**Changes 3 and 4 are not tidying.** One name stops resolving the moment change 1 applies. The daily probe then fails
against a name that is gone and pings healthchecks.io `/fail`. Better Stack reports the site down while it is up.
Live deletes `SITE_URL` rather than editing it: `site-probe.yml` falls back to the apex when the variable is absent.

**Change 2 is all three values or none.** Every redirect host gets its own certificate, so a redirect host that does not
resolve stalls its own issuance. `noindex` is the control that keeps a rehearsal name out of search, because Certificate
Transparency publishes it within minutes. `scripts/cluster-assertions.sh` fails the build on half of the change: it
ties `noindex` to the hostname.

**DNS first, in both directions.** `publish_dns` swaps rather than adds, so no instant exists where both names resolve.
DNS first means Traefik answers 404 for minutes, until Flux reconciles the new host. Deploy first means the Ingress
names a host that does not resolve, and no certificate can issue until DNS propagates. Do not publish both names for
one apply. `variables.tf` rejects it, because a record that could be temporary becomes permanent.

**Target the records, and read the plan.** `servers.tf` ignores `user_data` drift (#4129), so an untargeted plan no
longer replaces the nodes. Target anyway: `infra/apply.sh production -target=hcloud_zone_rrset.address -target=hcloud_zone_rrset.redirect`
plans DNS alone. Going live adds four A records and removes `prod-check`. Going dark does the opposite. Stop if a server
appears. Then reconcile rather than wait for the poll:

```sh
flux --context event-junkie-production reconcile kustomization flux-system --with-source
flux --context event-junkie-production reconcile helmrelease event-junkie -n flux-system
```

**A new host needs its certificate, in both directions.** Let's Encrypt keeps an authorisation for 30 days, so a host
that was last validated earlier needs a full HTTP-01 challenge. The chart's smoke hook waits up to 120 s for it, then
fails and rolls the upgrade back (#1892). If it fails, check `kubectl -n event-junkie get certificate,challenge`. A
challenge stuck on `connection refused` is a NetworkPolicy, and the DNAT table in `kubernetes.instructions.md` says
which. `ej-certificate-expiry` fires until the first issue, because a Certificate without a Secret reports its expiry
as 0.

**HSTS makes losing TLS an outage.** `max-age` is one year, with `includeSubDomains`, so a browser that loaded the site
once refuses plain HTTP for a year. `preload` is off, because it takes months to undo (#1937).

## Rebuilding a node — including migrating to ARM

**A rebuild is this runbook again from §3, and that is the whole point of writing it down.** What follows is only the deltas.

You end up here for four reasons, and three of them are not optional:

|                                 |                                                                          |
| ------------------------------- | ------------------------------------------------------------------------ |
| A `cloud-init/` change to take  | `-replace` boots the current scripts; an apply alone delivers none       |
| **Changing architecture**       | `cpx*` ↔ `cax*` — see below                                              |
| The destroy/apply cycle         | [#424](https://github.com/enorm-labs/event-junkie/issues/424)'s last box |
| Something is broken past fixing | The reason a node is meant to be disposable                              |

**Take both node pins while you are here.** A rebuild is the cheapest moment for them, because it is the moment they cost nothing extra. One command says
whether either is behind, and prints the two checksums a `wal-g` bump needs:

```sh
scripts/upstream-node-pins.sh
```

`node-pin-reminder.yml` runs the same check weekly and opens an issue. [BACKUPS.md](BACKUPS.md) §8 has the wal-g rules, and
[ADR-024](../adr/ADR-024_DEPENDENCY_UPDATE_BOUNDARY.md) has the reason nothing proposes these as a pull request.

### What a rebuild of a running cluster adds to §3–§9

The production rebuild in #4125 met each of these. Read them before the first command.

**Before the apply:**

1. Copy the `event-junkie-push` key pair into the password manager. A new pair ends every Web Push subscription on that cluster.
2. Apply with `infra/apply.sh <env> --allow-replace`. It probes `check-capacity.sh` first, because a server type that Hetzner cannot place again leaves the
   site down. It also applies the file it planned, so no second plan can drop the flags.

**After the apply, one command runs the steps below and checks each one:**

```sh
scripts/rebuild-node.sh production                 # boot access database secrets backups flux ready o2token alerts verify
scripts/rebuild-node.sh production --from flux     # again from one step; every step is safe to repeat
```

The list stays as the explanation of each step:

1. In a worktree, copy `terraform.tfvars` from the main checkout first. It is gitignored, and `tofu` asks for every variable without it.
2. Open `admin_cidrs` for the address SSH really leaves from. A corporate proxy shows a different address to `curl`. Turn the proxy off first.
3. Run `scripts/cluster-access.sh <env>` on each Mac. It replaces the server key in the client config, the host keys and both kubeconfigs, and ends with
   `get nodes`. Your own key and the peer list do not change.
4. Close `admin_cidrs` again once the tunnel works on this Mac. Another Mac then reads the server key over its own tunnel, or takes `--server-key`.
5. Check the three database Secrets in git against their roles with `SOPS_AGE_KEY_FILE=~/.config/sops/age/event-junkie.txt`. sops does not look
   for that file name.
6. Set the `metrics` and `bff` passwords to the values in git with `ALTER ROLE`. The roles survive on the volume.
7. Run `kubectl create namespace flux-system`, then `scripts/cluster-secrets.sh <env>`. It creates the other namespaces and the hand-made
   objects, and `--check` confirms them. The script leaves out the two `openobserve-collector-auth` Secrets, with `EJ_SKIP_SECRETS`. Their token
   belongs to the old OpenObserve.
8. Do not run `flux bootstrap`. The repository holds the cluster's `flux-system` already. Create the `flux-system` Secret with `flux create secret git`.
   Replace the cluster's deploy key with `gh repo deploy-key`. Then run `kubectl apply -k deploy/clusters/<env>/flux-system`. Nothing pushes to `main`,
   so the ruleset stays on.
9. When every HelmRelease is ready, run `scripts/o2-ingestion-token.sh <env>`. OpenObserve generates the collectors' token, so it can exist only now.
   Until then the collectors stay in `CreateContainerConfigError`.
10. Push the dashboards and the alerts with `--env`, as below.

**Do not define a `k()` helper where `k` is an alias.** zsh expands the alias first. The function then gets the wrong name.

### Building a second pair beside the running one

**A change of server type does not need a rebuild in place.** The module builds a second pair beside the running pair when `next_pair` is set. The old
cluster serves while the new one is built, and the cutover takes minutes (#4128).

```sh
infra/order-next-pair.sh production    # every 2 minutes; keep the terminal tab open
```

Each round, the script reads which `*_next` servers the state holds. Then it asks the free advertisement for each type that is still missing, and it orders
what is for sale at once:

| Held now         | For sale      | The script orders                                            |
| ---------------- | ------------- | ------------------------------------------------------------ |
| nothing, or cx23 | cx33          | the cx33 as the k3s node                                     |
| nothing, or cx33 | cx23          | the cx23 as the database node                                |
| cx23             | cx43, no cx33 | the cx43 as the k3s node, beside the cx23                    |
| nothing          | cx43, no cx33 | the cx43 alone, with PostgreSQL on it after the cutover      |
| a complete pair  | —             | nothing more. The script says the pair is complete and stops |

A complete pair is cx33 + cx23, cx43 + cx23, or a cx43 alone. A held cx33 waits for its cx23, and it is never swapped for a cx43.
`--fallback-after <date>` allows a cx43 only from that day on, and `--no-fallback` never.

The apply needs no person while the plan only creates `*_next` servers and Primary IPs. Any other plan stops the script with exit 3, and nothing is applied.
A failed order, such as `resource_unavailable`, is tried again in the next round. A server that the failed apply created counts as held. To order by hand
instead:

```sh
infra/apply.sh production -var 'next_pair={k3s_server_type="cx33",postgres_server_type="cx23"}'   # 6 to add, 0 to change, 0 to destroy
infra/apply.sh production -var 'next_pair={postgres_server_type="cx23"}'                          # 3 to add: the database node only
infra/apply.sh production -var 'next_pair={k3s_server_type="cx43",colocated=true}'                # 3 to add: one node, PostgreSQL on it
infra/apply.sh staging -var 'next_pair={k3s_server_type="cx33"}'                                    # 3 to add
```

- **What it creates:** `<env>-k3s-next` when `k3s_server_type` is set, and `<env>-postgres-next` when `postgres_server_type` is set. Each one has temporary
  Primary IPs. It changes nothing that exists.
- **`colocated = true`** puts PostgreSQL on the new k3s node at the cutover, with no new database node. Unset, the new pair keeps the running pair's layout.
- **The private addresses** alternate. Beside a pair on hosts `.10` and `.20`, the new pair takes `.11` and `.21`. Beside a pair on `.11` and `.21`, it
  takes `.10` and `.20`. `next_pair` can name others. Production runs on `.11` and `.21`.
- **cloud-init** is the running pair's, with the new private addresses. The hostname is the running node's, because it becomes the Kubernetes node name.
  `PUBLIC_IPV4` is the real Primary IP, which the node holds after the cutover.
- **PostgreSQL does not start at boot** on the new pair. The volume reaches the new database node, or the new k3s node when `colocated`, only at the database
  cutover. The cutover then runs `step.sh postgres` and `step.sh backups` on it.
- **Pass the whole `next_pair` on every apply until the cutover,** with every type that is held. An apply without one of them plans to destroy that node. `apply.sh` refuses that without `--allow-replace`.
- `tofu output next_pair` prints the temporary IPv4. It is the WireGuard endpoint of the new node until the cutover.

**Then build the new cluster while the running one serves:**

```sh
scripts/rebuild-node.sh production --next          # boot tls access secrets flux ready o2token verify tunnel
```

1. **It needs the running tunnel up.** The boot check and the new node's WireGuard key go through `ops@10.10.0.1` over the private network, so
   `admin_cidrs` stays closed.
2. **The new node is `10.10.0.1` in the tunnel too,** so only one tunnel is up at a time. `cluster-access.sh --next` writes `~/.wireguard/<env>-next.conf`,
   `~/.ssh/known_hosts.<env>-next` and the kube context `event-junkie-<env>-next`. The last step brings the running tunnel back up.
3. **The app does not run on the new cluster before the cutover.** The script creates its HelmRelease with `suspend: true` before Flux applies it. Otherwise
   the BFF's jobs would send every push and e-mail twice, and two importers would run against one database (ADR-008).
4. **The cutover does the rest.** It writes the wal-g credential, pushes the alerts and dashboards, creates `github-dispatch` and resumes the app.

### Cutting over to the second pair

**One window of about 8 minutes, in a quiet hour.** The database address in `deploy/clusters/<env>` changes with the database, and both clusters read
that path. So the old cluster's Flux is frozen first, and the address change merges before the window opens.

```sh
scripts/cutover.sh production prepare     # the site serves: freezes Flux on the old cluster, waits for the switch PR, empties the new OpenObserve
git pull
scripts/cutover.sh production cutover     # type yes: the site is down until step site
scripts/cutover.sh production finish      # after the switch PR's infra part: moves the state
infra/apply.sh production --allow-replace # no -var next_pair; compare the count that finish prints
```

1. **The switch PR** names the new pair's private addresses, as `tofu output next_pair` prints them. It changes `main.tf`, the database address in
   `deploy/clusters/<env>`, `DB_IP` in `rebuild-node.sh`, `DB_NODE` in `cluster-access.sh` and the docs. It carries the `hold` label, so the merge gate stops it. Remove the label and merge it while `prepare` waits. `prepare` stops when the new cluster reads the new address and its app is still suspended.
   The switch PR also gives OpenObserve the next bucket prefix. `prepare` then wipes the new instance's PVC, so that its file list starts empty
   (OPENOBSERVE.md § Changing the prefix).
2. **`cutover` stops the importer and PostgreSQL on the old pair.** Then it shuts down the old pair and the new k3s node. It moves the k3s IPv4 and the
   `pgdata` volume, and powers on. It runs `step.sh postgres` and `step.sh backups` on the new database node. Then it brings the tunnel up with the
   new server key. It resumes the app, waits for the site and prints the downtime.
3. **Then it runs `rebuild-node.sh <env> --from secrets`.** That step creates `github-dispatch`, writes the wal-g credential and runs `walg check`. It
   deletes the old deploy key and pushes the alerts and dashboards. Last, `cutover` renames the old servers and their own Primary IPs to `-old`. It
   removes their delete protection.
4. **Only the k3s IPv4 moves.** No AAAA record exists. So each new node keeps its own IPv6, and the new database node keeps its own IPs.
5. **`finish` needs the infra part of the switch PR merged and pulled.** `main.tf` names the new types and the private addresses. `finish` copies the
   state to `~/.event-junkie/cutover-<env>/`. Then `tofu state mv` moves the old pair to `*_old` addresses and the new pair to the running ones. The
   apply deletes the `*_old` orphans and the temporary IPv4. It renames the new servers in place. On production, expect 0 to add, 5 to change and 6
   to destroy.

**`scripts/cutover.sh <env> rollback`** powers off the new pair and moves the IPv4 and the volume back. Then it starts the old pair with its old server
key and resumes the app there. It works until `finish`. Flux on the old cluster stays frozen: revert the switch PR before
`flux resume kustomization flux-system`.

Every step checks what is already done. After a failure, run the same phase again, or start at a step with `--from <step>`.

#### The cutover checklist

Production ran this once, on 2026-11-06 and 2026-11-07 (#4128). Staging did not rehearse it. Copy the list into the cutover issue and tick it there.

**Before the window:**

- [ ] Check the new cluster with the context `event-junkie-<env>-next`. `get endpoints kubernetes` shows only the new k3s address. Every pod is
      `Running` or `Completed`. The ClusterIssuer is ready. The Secrets `event-junkie-tls` and `event-junkie-tls-redirect` keep their
      `cert-manager.io/issuer-name` and `cert-manager.io/alt-names` annotations.
- [ ] Read the `renewalTime` of the old cluster's Certificates. Cut over before that date. After it, the new cluster needs Let's Encrypt directly after
      `resume`.
- [ ] Plan no release cut between `prepare` and `finish`. The first install on the new cluster and a rollback both take the newest chart.
- [ ] Choose a quiet hour, and keep about an hour free.

**In the window:**

- [ ] Turn off the corporate TLS proxy. If it stays on, step `site` can fail its certificate check while the site works.
- [ ] Load the SSH key with `ssh-add`. The script's SSH cannot ask for a passphrase.
- [ ] Take a fresh base backup on the running database node: `sudo systemctl start walg-basebackup && sudo -u postgres walg check`.
- [ ] Copy the database to this Mac with `scripts/db-dump.sh <env>`. Keep the `.counts` file it prints.
- [ ] Run `prepare`, merge the switch PR while it waits, `git pull`, then run `cutover`.
- [ ] Put the new database address in the `Host` line of `~/.ssh/config`. Your own SSH commands then use the right key.
- [ ] Check the site, healthchecks.io and `scripts/cluster-state.sh <env>`. Then compare the rows: `scripts/db-dump.sh <env> --check <the .counts file>`.
      The importer and the image sweep write after `resume`, so small differences in their tables are expected.

**Before `finish`:**

- [ ] Run `deploy/alerts/apply.sh` again after the first import cycle. A rule whose stream has no first point yet is skipped on the first run.
- [ ] Wait for the first nightly base backup on the new database node, and check it with `walg check`. `finish` ends the rollback.

**After `finish`:**

- [ ] Read the plan before you type yes. A line that destroys or replaces `hcloud_volume.postgres` gets no. A line that adds or replaces a server gets no.
- [ ] Add a `retire-*` rule for the old OpenObserve prefix and apply bootstrap (OPENOBSERVE.md § Changing the prefix). After 15 days, check that the
      prefix is empty, then remove the rule.
- [ ] Re-derive [COSTS.md](COSTS.md) with its API script.
- [ ] Put the new WireGuard server key in KeePass #18 ([CREDENTIALS.md](../CREDENTIALS.md) §3).
- [ ] Delete the dump in `~/.event-junkie/dumps/` and the state copies in `~/.event-junkie/cutover-<env>/`. A production dump holds personal data.

The database stays safe through all of this. It stays on the `pgdata` volume, and nothing formats it. `cutover` stops PostgreSQL cleanly and shuts the
node down before it detaches the volume. Hetzner's server backups do not include the volume, so they are no copy of the database.

### Applying a `cloud-init` fix without rebuilding

**A change under `cloud-init/` reaches a running node only by hand or at its next rebuild.** `servers.tf` ignores `user_data` (#4129), so the corrected
script is what the _next_ node boots with. A node that is up keeps the old behaviour until then. Every plan warns `booted another user_data` for it.

For a defect that is already causing harm, do both. Correct the script, and apply the same change by hand to every node that runs today. The two must not
drift. A hand-applied change that the script does not also make is lost at the next rebuild. The plan warning does not report it, because it compares the
script with what the node booted, not with what runs.

This is the sequence for the PostgreSQL bind fix ([#813](https://github.com/enorm-labs/event-junkie/issues/813)). Run it on each node that runs PostgreSQL.
That is the k3s node on staging, and `10.0.1.21` on production:

```bash
sudo tee /etc/sysctl.d/99-event-junkie-postgres.conf >/dev/null <<'EOF'
# See postgres.sh: PostgreSQL must be able to bind the private address before the link is up.
net.ipv4.ip_nonlocal_bind = 1
net.ipv6.ip_nonlocal_bind = 1
EOF
sudo sysctl -p /etc/sysctl.d/99-event-junkie-postgres.conf

sudo install -d -m 0755 /etc/systemd/system/postgresql@18-main.service.d
sudo tee /etc/systemd/system/postgresql@18-main.service.d/20-event-junkie-network.conf >/dev/null <<'EOF'
[Unit]
Wants=network-online.target
After=network-online.target
EOF
sudo systemctl daemon-reload
sudo systemctl restart postgresql@18-main
```

**Check the bind, not the unit state.** That is the whole point of the fix. The service reports `active (running)` in the healthy case and in the broken one.

```bash
sudo ss -lntp | grep 5432
```

The output must name the private address. Only `127.0.0.1` and `::1` means the node is in the broken state, whatever `systemctl status` says.

#### The reboot-pending metric ([#419](https://github.com/enorm-labs/event-junkie/issues/419))

`harden.sh` is idempotent by design, and its header says so. So this one is applied by running the current script on each node. Copying its tail out by hand
is where the two would drift. Staging's single node first, then production's k3s node, then production's database node through the k3s node as a jump host:

```bash
scp infra/modules/environment/cloud-init/harden.sh ops@10.10.1.1:/tmp/harden.sh && ssh ops@10.10.1.1 'sudo bash /tmp/harden.sh && rm /tmp/harden.sh'
scp infra/modules/environment/cloud-init/harden.sh ops@10.10.0.1:/tmp/harden.sh && ssh ops@10.10.0.1 'sudo bash /tmp/harden.sh && rm /tmp/harden.sh'
scp -J ops@10.10.0.1 infra/modules/environment/cloud-init/harden.sh ops@10.0.1.21:/tmp/harden.sh && ssh -J ops@10.10.0.1 ops@10.0.1.21 'sudo bash /tmp/harden.sh && rm /tmp/harden.sh'
```

**Each line ends with `harden: done`, or it did not finish.** The first run can stop at `Connection to 10.0.1.20 closed by remote host` instead. needrestart restarts dbus after the install, and that cuts the SSH session. Nothing after the install
ran. Run the same line again: it installs nothing the second time, so dbus stays up and the script finishes.

**Check the metric, not the unit state.** node_exporter is bound to the private address alone, so ask it from the node. Only root can read `bootstrap.env` (mode `0640`), so the command reads it through `sudo`:

```bash
curl -s "$(sudo sh -c '. /etc/event-junkie/bootstrap.env; echo "$PRIVATE_IPV4"'):9100/metrics" | grep ^node_
```

Four lines: `node_reboot_required_age_seconds`, `node_service_restart_pending_age_seconds`, `node_unattended_upgrades_last_run_age_seconds`,
`node_patch_state_timestamp_seconds`. Then, from the
repository, `deploy/alerts/apply.sh --check` says `ok` or `WOULD FIRE` for `ej-reboot-pending`, not `NO DATA`. `NO DATA` means the gateway is not reaching 9100. The place to look is the `node-patch-state` job in `up`.

### Adding a Mac to the tunnel

**Each Mac is its own peer, with its own keypair and its own address.** The node sends a key's traffic to the address that used the key last. Two Macs with
one key take the tunnel from each other, and neither one sees an error. The peers live in `wireguard_peers`, which is part of `user_data`. So add a peer by
hand on the running node, and also in `terraform.tfvars`. An apply does not add it, because `servers.tf` ignores `user_data`.

Use the next free address: `10.10.1.3`, `10.10.1.4` and so on for staging, `10.10.0.x` for production. Do these steps once for each environment. The
commands show staging.

1. On the new Mac, make the keypair and write the client config from §4 with the new address. Delete the `.key` file after this step. The config holds the
   private key.

    ```sh
    umask 077 && mkdir -p ~/.wireguard && wg genkey > ~/.wireguard/staging.key
    wg pubkey < ~/.wireguard/staging.key     # the public half, for the next steps
    ```

2. From a Mac that has a tunnel, add the peer to the node. The peer goes into the running interface and into both files. `wg-quick` reads `wg0.conf` at boot,
   and `wireguard.sh` writes `wg0.conf` from `peers.conf`. Keep each command on one line. A line break in the middle makes the shell run the second file
   path as a command.

    ```sh
    ssh 10.10.1.1
    PUB='<public key>'; ADDR=10.10.1.3
    printf '\n[Peer]\n# <mac name>\nPublicKey = %s\nAllowedIPs = %s/32\n' "$PUB" "$ADDR" | sudo tee -a /etc/wireguard/peers.conf /etc/wireguard/wg0.conf >/dev/null
    sudo wg set wg0 peer "$PUB" allowed-ips "$ADDR/32"
    sudo grep -c "$PUB" /etc/wireguard/peers.conf /etc/wireguard/wg0.conf     # 1 and 1
    sudo wg-quick strip wg0 >/dev/null && echo parses
    ```

3. Add the same peer to `wireguard_peers` in `terraform.tfvars`. The next rebuild then keeps it.
4. Attach the new Mac's config to its own KeePass entry, next to #18 and #18a ([CREDENTIALS.md](../CREDENTIALS.md) §3).
5. On the new Mac, bring the tunnel up. Then `sudo wg show` on the node must show a `latest handshake` for each peer.

To remove a peer, use `sudo wg set wg0 peer <public key> remove`. Then delete its block from both files and from `terraform.tfvars`.

### Rebooting a node

**Reboot a node when `ej-reboot-pending` or `ej-service-restart-pending` fires.** Nothing reboots a node automatically. [PLATFORM_SETUP.md](PLATFORM_SETUP.md)
§8.2 says why. `/reboot-nodes` runs the steps below and proves that the alerts stop.

```bash
scripts/ej.sh up production           # the tunnel and the forwards; again with staging
scripts/node-reboot.sh check          # what waits on each node; reads only
scripts/node-reboot.sh reboot         # reboots the nodes that wait, in order, and checks each one
```

**The order is fixed: the production database node, the production k3s node, then staging.** The applications then restart with the database already up.
The production site is down for about 2 minutes. `reboot` asks once before it starts. `staging` or `production` limits it to one cluster.

**For each node, `reboot` does these steps and stops at the first that fails:**

1. It waits until no import is `RUNNING` on that cluster, for at most 30 minutes. A reboot stops an import, and the source then shows `FAILED`.
2. It reboots the node and waits for a new boot ID. SSH can connect before the node goes down, so an answer alone is not proof.
3. It rewrites the patch-state metric. Both ages must read 0.
4. It waits for PostgreSQL and for every pod ready. After a k3s reboot, a pod counts only when it became ready after the reboot. Until then the API reports the pods as they were before it. On production it waits for the site and `/api/events` to answer 200.
5. On a k3s node, it waits for a Kubernetes event in OpenObserve that is newer than the reboot. It restarts the gateway collector once if none comes,
   as the next section says.

An import can still start between the check and the reboot. It then ends `FAILED` with "Import timed out (stuck in RUNNING for >30 minutes)". It
recovers at its next scheduled run.

### After a reboot, check the Kubernetes events

**A node reboot or a k3s restart can stop the Kubernetes events in OpenObserve.** The gateway collector can lose its `k8sobjects` watches while the API
server restarts, and it does not retry. Production lost 20 hours of events this way ([#3198](https://github.com/enorm-labs/event-junkie/issues/3198)).
Kubernetes keeps events for about an hour, so a gap stays a gap.

When the node is back, check that `k8s_events` has a record newer than the reboot:

```bash
scripts/o2-query.sh <env> sql "SELECT max(_timestamp) FROM k8s_events" --hours 1
```

If it has no record, delete the gateway collector pod. The StatefulSet recreates it, and the new pod opens new watches:

```bash
kubectl --context event-junkie-<env> -n observability delete pod o2c-openobserve-collector-gateway-collector-0
```

`ej-k8s-events-stalled` fires after an hour without events. This check finds the stall before the alert does.

**Production's `default` stream has no log lines for about 10 minutes after the k3s node boots.** Metrics continue. The cause is not known
([#3587](https://github.com/enorm-labs/event-junkie/issues/3587)). The node keeps the lines, so read that window with
`kubectl --context event-junkie-production logs`.

### Upgrading k3s is not a rebuild

**A `k3s_version` bump does not need one.** k3s upgrades in place through the same installer the node
booted with. That keeps the cluster, Flux, the Secrets, the backup credential and the dashboards
below. [K3S_UPGRADE.md](K3S_UPGRADE.md) is the procedure.

Come back here when a rebuild is the point — an edit under `cloud-init/`, a change of architecture,
or a node broken past fixing.

### Architecture is a rebuild, not a resize, and the plan will not say so

Hetzner cannot rescale between architectures. [Their FAQ](https://docs.hetzner.com/cloud/servers/faq/) lists rescale alongside snapshots and ISOs as places
where "it is not possible to work with two different architecture types". Within one architecture (`cpx22` → `cx23`) it is an in-place resize and behaves as you
would expect.

**Between them, `tofu plan` renders a tidy in-place update and the _apply_ fails against the API partway through.** So do not treat `k3s_server_type` as just
another variable when the prefix changes.

### What survives, and what does not

| Survives                                                                                                                                             | Does not                                                                   |
| ---------------------------------------------------------------------------------------------------------------------------------------------------- | -------------------------------------------------------------------------- |
| **The database** — `PGDATA` is on a volume, and the volume is not part of the server ([#460](https://github.com/enorm-labs/event-junkie/issues/460)) | **The k3s cluster** — new CA, new kubeconfig, new node identity            |
| **Both Primary IPs** — `auto_delete = false`, so the public address and your WireGuard `Endpoint` are unchanged                                      | **The WireGuard server key** — regenerated at first boot                   |
| The network, subnet and firewall                                                                                                                     | **Flux, and all 14 hand-made Secrets** — the cluster is new (§8)           |
| Your WireGuard _client_ keypair, and `wireguard_peers`                                                                                               | Anything on the node's own disk outside `/var/lib/postgresql`              |
| The backups already in the bucket — they are off-server, which is the point                                                                          | **`/etc/wal-g/credentials.env`**, so the node comes back archiving nothing |
| The DNS zones (`bootstrap/`, outside every environment destroy)                                                                                      | **Dashboards and alert rules** — OpenObserve metadata, on the node's disk  |

**The database survives a _rebuild_, not a `destroy`.** The distinction is the whole of it. Replacing the server leaves the volume attached to whatever replaces it, and `postgres.sh` adopts the cluster
already on it. That is what a `cloud-init/` edit or an architecture change does. A `tofu destroy` in the
environment directory deletes the volume along with everything else, because `delete_protection` does not stop OpenTofu. If you are about to destroy rather than
rebuild, the volume is not your safety net. The backups in the bucket are — see §8b and
[RESTORE_RUNBOOK.md](RESTORE_RUNBOOK.md).

**The backup credential is the second thing that will look fine and not be.** `backups.sh` runs on the new node, installs wal-g and starts the timers, and every
one of them fails because `/etc/wal-g/credentials.env` died with the old disk. Nothing about the node looks wrong. Re-do §8b as part of every rebuild, and let
`walg check` — not `systemctl status` — be what tells you it worked.

**`HEALTHCHECK_URL` dies with it, and that failure is quieter still.** The whole point of a dead-man's switch is that it reports by _not_ reporting. So a rebuilt
node whose credential file is missing the URL produces no signal at all. Neither does a healthy one, until the grace period elapses. Two hours later
healthchecks.io says the check is late, which is correct and is also the only thing that will tell you. Paste the **same** URL back rather than creating a new
check, or the history that makes "late" mean something starts over. `sudo -u postgres walg check` prints a warning naming the missing variable, and that is the
fast way to confirm it before waiting (#518).

**The server key is the one that will look like a broken tunnel.** `wireguard.sh` generates a keypair only if none exists. So a fresh node has a fresh one, and your
`~/.wireguard/staging.conf` points at a peer that no longer exists. The handshake simply never happens. Update the `PublicKey =` line from §4. Your own key and
the `wireguard_peers` entry stay valid.

### The sequence

> **Never `tofu destroy` to rebuild.** Staging's volume has `delete_protection = false`, and OpenTofu lifts its own locks regardless, so a destroy here takes
> `hcloud_volume.postgres` — the database — with it. Replacing the server is an ordinary `apply`.

```sh
cd infra/environments/staging

# 1. Edit main.tf if the point is to change hardware. A cloud-init/ edit does not replace the node
#    (servers.tf ignores user_data), so step 3 names the server with -replace. Do NOT reach for
#    `tofu destroy`.

# 2. The tunnel dies with the node, so the firewall has to admit you directly for the duration.
#    -4 ON BOTH: unforced, `curl https://ifconfig.me` can return an IPv6 address, which makes the
#    /32 below meaningless, and the unforced `dig` can return nothing at all.
ADMIN="[\"$(curl -4 -s https://ifconfig.me)/32\",\"$(dig -4 +short myip.opendns.com @resolver1.opendns.com | tail -1)/32\"]"

# 3. READ THE PLAN BEFORE YOU TYPE yes. apply.sh probes the capacity, then lists every replace.
#    Expect the server and hcloud_volume_attachment.postgres replaced, the firewall changed in
#    place, and NOTHING ELSE. `hcloud_volume.postgres` must not appear in the list at all — if it
#    does, stop. That is the check this whole runbook exists for. It passes -var to the apply too,
#    so terraform.tfvars keeps admin_cidrs = [] (not yet proven on a rebuild).
../../apply.sh staging --allow-replace -replace='module.environment.hcloud_server.k3s' -var "admin_cidrs=$ADMIN"   # 2 to add, 1 to change, 2 to destroy
```

Then **§3 onward**, in full: cloud-init, the _new_ server key, your client config, the tunnel, the door, the kubeconfig, the database, both secrets, and
`flux bootstrap`. Steps 1 and 2 are the only ones you skip. Your keypair and `terraform.tfvars` are unchanged.

Two things are cheaper the second time. Nothing in `cloud-init/` is architecture-specific, and [#264](https://github.com/enorm-labs/event-junkie/issues/264)
publishes **multi-arch** images. So the chart, its tags and its digests-per-platform need no attention at all, which is what makes the architecture reversible.

### Production has two nodes

Everything above is written for staging's single node. Production runs PostgreSQL on its own machine,
and that changes three things.

**The volume is attached to the database node, not the k3s node.** A rebuild there keeps the data
(#460). A `tofu destroy` still loses it, because the provider lifts its own locks. Restore from the
bucket is [RESTORE_RUNBOOK.md](RESTORE_RUNBOOK.md). The drill passes on both clusters.

**Which node drifts is in most plans.** The `user_data_drift` check warns once for each node that booted
another `user_data`. The check compares only while the state holds a hash. An in-place update of a server
can empty that value, and then the check stays silent until a rebuild. To compare without a credential,
or when the check is silent, compare the scripts each node keeps at `/opt/event-junkie/` against the repository:

```sh
shasum -a 256 infra/modules/environment/cloud-init/*.sh
ssh -J ops@10.10.0.1 ops@10.0.1.21 "sudo sh -c 'sha256sum /opt/event-junkie/*.sh'"
```

The directory is `0750` and owned by root, so the glob must expand inside the root shell. A plain
`sudo sha256sum /opt/event-junkie/*.sh` passes the pattern through unexpanded.

#### Replacing the database node on its own is expected to work, and is unproven

**`-target` is not the way.** `hcloud_volume_attachment.postgres` names both servers in one ternary.
OpenTofu builds the graph from the expression, not from the branch it evaluates. So `-target` on the
attachment pulls the k3s node in as a dependency.

**`-replace` on the database node alone should be.** Before #4129, the k3s node's `user_data` drift
replaced it in that same plan. `servers.tf` now ignores `user_data`, so the k3s node has nothing to
change:

```sh
../../apply.sh production --allow-replace -replace='module.environment.hcloud_server.postgres[0]' -var "admin_cidrs=$ADMIN"
```

Expect `2 to add, 0 to change, 2 to destroy`: the database node and its volume attachment. This plan is
not tested yet. **Stop if `hcloud_server.k3s` appears in the plan.**

**The address records read the Primary IPs, not the k3s node** (#883), so `-target=hcloud_zone_rrset.address` —
the go-live flip — is a DNS-only apply. An output that read a `hcloud_server.k3s` attribute instead would pull the
node into that plan. **Read the plan and confirm that before you trust it.**

#### Or patch the running node instead

For a defect that is already causing harm, use § Applying a `cloud-init` fix without rebuilding above.
Correct the script and apply the same change by hand. The repository stays right, so a later rebuild
converges. #813 reached production this way.

#### When you do rebuild both

Name both servers: `infra/apply.sh production --allow-replace -replace=module.environment.hcloud_server.k3s -replace='module.environment.hcloud_server.postgres[0]'`.
Expect `4 to add, 0 to change, 4 to destroy`: both servers and the volume attachment, each replaced.
Stop if `hcloud_volume.postgres`, a `hcloud_primary_ip`, the network or the firewall appears.

Then §3 onward, with four differences from staging:

1. **The tunnel dies with the k3s node.** Open `admin_cidrs` for the duration, as staging does.
2. **The database node needs no break-glass.** Its firewall admits nothing inbound at any address, so
   it is reached by jump through the k3s node either way.
3. **Both nodes get a new SSH host key.** Run `ssh-keygen -R 10.0.1.21` before the first connection.
4. **`hetzner` is not needed.** Production solves HTTP-01 and holds no Hetzner token.

**`flux bootstrap` hits a deadlock on a rebuilt cluster, every time.** The repository already carries
the encrypted Secret, the `flux-system` entry and the decryption patch. They arrive in one reconcile
against a live Kustomization that has no `decryption` block, so Flux applies none of them. Break it
with the one command in [SECRETS.md](SECRETS.md) §4.

**`github-dispatch` is the only object nothing can re-derive.** Read it out of the cluster before you
destroy it. Verify its scope afterwards rather than its presence — see §8.

### Proving the volume actually survives — the drill

**This drill ran against staging and passed.** A sentinel row survived the node being replaced, `postgres.sh` logged `adopting the existing cluster on the
volume`, and every table matched a `pg_dump` taken beforehand. Repeat it whenever `postgres.sh` or `volume.tf` changes.

**That the volume is declared is not evidence that the data comes back.** The only evidence is reading back a row you wrote before the node was replaced.
Everything below is a _rebuild_, never a `destroy`.

```sh
# 1. Write a sentinel through the tunnel, from the k3s node.
ssh ops@<tunnel-address> "sudo -u postgres psql -c \
  \"create table if not exists rebuild_drill(at timestamptz default now()); insert into rebuild_drill default values;\" \
  -c 'select * from rebuild_drill;'"

# 2. Note what the volume is and where it is mounted, so step 5 compares against something.
ssh ops@<tunnel-address> "findmnt /var/lib/postgresql; ls /var/lib/postgresql/18/main/PG_VERSION"

# 3. Force a replacement of the server, and nothing else. -replace is the only way: servers.tf
#    ignores user_data, so a cloud-init edit does not do it.
cd infra/environments/staging
ADMIN="[\"$(curl -s https://ifconfig.me)/32\",\"$(dig +short myip.opendns.com @resolver1.opendns.com | tail -1)/32\"]"
../../apply.sh staging --allow-replace -replace='module.environment.hcloud_server.k3s' -var "admin_cidrs=$ADMIN"
```

**Read that plan before you type `yes`.** Expect exactly one `-/+` on the server and one `-/+` on `hcloud_volume_attachment.postgres`, which follows the server it
points at. **`hcloud_volume.postgres` must not appear in the plan at all.** If it does, stop. That is the failure this whole issue exists to prevent, and applying
would destroy the thing you are trying to prove survives.

Then apply, wait for cloud-init, fix your client config with the node's **new** WireGuard server key (§4 — this trap bites here too), and:

```sh
# 5. The proof. Same row, new machine.
ssh ops@<tunnel-address> "findmnt /var/lib/postgresql; sudo -u postgres psql -c 'select * from rebuild_drill;'"
```

`postgres.sh` logs which path it took — `adopting the existing cluster on the volume` on a successful rebuild, `seeding the volume` only ever on the first
boot of a fresh volume. Seeing `seeding` on a rebuild means the data was not found, and the row will confirm it.

Afterwards: `drop table rebuild_drill`, and put `admin_cidrs` back to `[]`.

**And push the OpenObserve metadata back, because nothing else will.** Dashboards and alert rules are API objects, so Flux does not reconcile them. The metadata DB is
`local-path` on the node's disk, and it dies with the node. A rebuilt cluster therefore comes back observing nothing and alerting on nothing, with
every pod healthy:

```sh
cd deploy/dashboards && ./apply.sh && ./apply.sh --check   # 13/14 queries returning data is the expected state — see below
cd deploy/alerts     && ./apply.sh && ./apply.sh --check   # the template and destination are recreated too
cd deploy/dashboards && ./apply.sh --diff                  # and prove the push landed: both must say they match
cd deploy/alerts     && ./apply.sh --diff
```

**Both scripts default to staging, so a production rebuild needs `--env production` on each of the four.** Both refuse a set `EJ_NODE`. Without the
flag every command succeeds, reports that the push landed, and writes to the cluster you were not rebuilding. Both reach OpenObserve through the kube
context, so the context `event-junkie-<env>` must reach the new cluster first.

**On a new OpenObserve, the alerts `apply.sh` skips some rules and exits 3.** `rebuild-node.sh` continues on that exit code. A rule cannot be created before its stream has a first point. On
production that was `importer_translations_total`, which appears with the first translation. The script lists the skipped rules. Run it again after
the first import cycle, then run `--diff`. A stream that never appears is a wrong name in `gen_alerts.py`.

**A `NO DATA` from a dashboard query is a finding.** A collector exports some series only after a failure
(`enqueue_failed`, `send_failed`). A query on such a series is blank on a healthy cluster. Since collector 0.158 no
collector counter carries `_total` (#1964). The
dashboard reads `receiver_refused` instead, which exists from start-up
([#969](https://github.com/enorm-labs/event-junkie/issues/969)). [`deploy/alerts/README.md`](../../deploy/alerts/README.md)
records the same trap for `ej-ingest-shedding`. **One query per always-present series.**

`apply.sh` also runs `lint_dashboard.py` before it reaches the network. A dashboard that would render
blank or quarter-width fails there, rather than on the screen you rebuilt it for.

**`--diff` is what turns "I ran the apply" into "the cluster has it".** It is worth the two extra commands here of all places. A rebuild is exactly when an
apply gets half-run. And a rule that silently did not land looks identical to one that did, until the incident it was written for (#702).

#### The first time, the drill does not work as written — and why

**On an environment that has no volume yet, the first apply _seeds_ rather than adopts.** A sentinel written beforehand is on the local disk, and dies with the
node. Proving adoption needs the volume populated first. Two ways:

- **Two rebuilds.** Apply once to create and seed the volume (today's data is lost — `pg_dump` first), write the sentinel, then `-replace` the server to prove
  adoption. Simple, and it throws away a working database.
- **One rebuild, keeping the data.** Create the volume alone with `infra/apply.sh staging -target=module.environment.hcloud_volume.postgres` and attach it out-of-band.
  Run the new `postgres.sh` by hand on the live node, so it seeds from the running cluster. Write the sentinel, detach, then apply normally. The node is
  replaced once and adopts a volume that already holds the real dataset. That is a stronger proof than a sentinel alone, and a rehearsal of the live migration
  production would otherwise require.

**Do not try to `-target` the attachment.** `hcloud_volume_attachment` references `hcloud_server.k3s.id`, so targeting it pulls the server in as a dependency.
And the server's planned action is _replace_, which is the thing you were trying to avoid. Target the volume only. The attachment is what the out-of-band step
stands in for.

**`admin_cidrs` is not optional for any of this.** Its steady state is `[]`, and a replaced node generates a new WireGuard server key. So the tunnel stops
handshaking at exactly the moment SSH is closed, leaving Hetzner's browser console as the only way in. Pass `-var "admin_cidrs=…"` on every apply in the
sequence, and close it again at the end.

Note that the recipe in §2 assumes both lookups return **IPv4**. `dig myip.opendns.com` can return an IPv6 address, which needs `/128` rather than `/32`. It
otherwise fails at plan time with `is not the start of the cidr block`.

---

## Proving a restore actually works — the drill

**Moved.** The procedure is [RESTORE_RUNBOOK.md](RESTORE_RUNBOOK.md) §4 and §5. A drill is a rehearsal of a real restore, and keeping two copies of it
guarantees that the rehearsed one drifts from the real one. The design, the recorded results and the cadence are [BACKUPS.md](BACKUPS.md) §9.

**It ran against staging and passed both halves**, full replay and point-in-time recovery past a `DROP TABLE`. Owner @enorm, quarterly, plus whenever
`backups.sh`, `postgres.sh` or the PostgreSQL major version changes.

**What nags you is [`restore-drill-reminder.yml`](../../.github/workflows/restore-drill-reminder.yml)**, not this sentence. It opens the drill as an issue
assigned to the owner every quarter, and again whenever `backups.sh` or `postgres.sh` changes on `main`. A skipped quarter therefore shows up as an open issue,
rather than as nothing at all. Each run records its measured timings in that issue and then overwrites the table in [BACKUPS.md](BACKUPS.md) §9.

## Traps, in the order they bite

|                                                                                          |                                                                                                                                                                                                                                                                                                                                                   |
| ---------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| **Port 22 times out for the first ~2 min**                                               | The node is booting. A timeout looks exactly like the firewall dropping you; `ping` answers much earlier. Wait and retry                                                                                                                                                                                                                          |
| **`ssh ops@…` → `Permission denied (publickey)`**                                        | Your agent is offering the wrong key. Needs `-i`. It reads as though the `ops` user does not exist yet                                                                                                                                                                                                                                            |
| **`cloud-init status` says `error` on a healthy node**                                   | A bug in cloud-init's _Hetzner datasource_, in `init-local`, before our scripts run. Read `/var/log/cloud-init-output.log` and the service states instead                                                                                                                                                                                         |
| **`kubectl` fails on the node**                                                          | You are inside the `ssh` session. The kubeconfig is on your laptop. On the node it is `sudo k3s kubectl`                                                                                                                                                                                                                                          |
| **Every pod on a second-pair node crash-loops on `dial tcp 10.43.0.1:443: i/o timeout`** | The `kubernetes` Service names the old node's IPv4. `k3s.sh` sets `advertise-address` to the private address. A node built before that fix needs the line in `/etc/rancher/k3s/config.yaml` and a k3s restart                                                                                                                                     |
| **`password authentication failed for user "events"`**                                   | PostgreSQL reports a **missing role** identically to a wrong password. Check the role exists before assuming the Secret is wrong                                                                                                                                                                                                                  |
| **`422 Deploy keys are disabled`**                                                       | Org-level setting, not a token scope. No PAT fixes it                                                                                                                                                                                                                                                                                             |
| **Bootstrap's push rejected**                                                            | The `main` ruleset. Disable it for the two pushes, re-enable immediately                                                                                                                                                                                                                                                                          |
| **DNS-01 challenge stuck `pending`**                                                     | Read the _challenge's_ `status.reason`. A `groupName` mismatch shows up as an RBAC error for an API group nothing serves                                                                                                                                                                                                                          |
| **Fixing the issuer does not unstick it**                                                | A challenge that failed at `Present` **cannot clean itself up** — its finalizer calls the same broken path forever, so it never finishes deleting and its order never progresses. The corrected config is simply never used. Clear it, then the new challenge starts within seconds                                                               |
| **Staging deploys a stale chart**                                                        | Fixed in [#455](https://github.com/enorm-labs/event-junkie/issues/455): versions sorted by short sha, so the range picked one at random while `Ready`. If it recurs, compare `status.artifact.revision` with the newest published tag                                                                                                             |
| **`flux bootstrap` fails on `gotk-sync.yaml: no such file or directory`**                | A `flux-system/kustomization.yaml` was committed before bootstrap ran. Bootstrap `kustomize build`s that directory to install the controllers _before_ it generates the sync manifests, so the file names something that cannot exist yet. Commit it afterwards — [SECRETS.md](SECRETS.md) §4                                                     |
| **The sync reports `… is SOPS encrypted, configuring decryption is required`**           | Two different causes. Either `flux-system` is missing from the cluster-level `resources:` list, so the patch never reaches the cluster — or it is there and the encrypted Secret arrived in the same reconcile, so the set that carries the patch is the set the Secret fails. The second needs one `kubectl patch` by hand; SECRETS.md §4 has it |
| **The tunnel stops working after a rebuild**                                             | The node generated a new WireGuard server key. Your client config points at a peer that no longer exists, and a handshake simply never happens — update `PublicKey =`. See _Rebuilding a node_                                                                                                                                                    |
| **`server_type` change fails during apply**                                              | `cpx*` ↔ `cax*` cannot be rescaled. The plan renders an in-place update anyway; the API refuses. It is a rebuild                                                                                                                                                                                                                                  |
| **PostgreSQL will not start after a rebuild**                                            | Deliberate. `postgres.sh` writes a `RequiresMountsFor=/var/lib/postgresql` drop-in, so if the volume did not attach, the service refuses rather than starting on the local disk and serving an empty database. `findmnt /var/lib/postgresql` and the cloud-init log say which                                                                     |
| **PostgreSQL is `active (running)` and every client gets `connection refused`**          | It bound loopback only, because the private address was not assigned when it started. `pg_settings` still reports the configured value, because that is what the file says. Only `sudo ss -lntp \| grep 5432` shows the truth. Fixed by `ip_nonlocal_bind` in `postgres.sh`. A node built before that needs the hand-applied fix above            |
| **`walg-basebackup` fails, or `walg check` exits 1**                                     | Almost always `/etc/wal-g/credentials.env` — absent on a fresh node and destroyed by a rebuild, because it is deliberately not in `user_data`. §8b. `sudo -u postgres walg check` says which of the three assertions failed                                                                                                                       |
| **The database stops accepting writes, disk full**                                       | A failing `archive_command` does not block writes, it accumulates WAL — and `PGDATA` is a 10 GB volume. `walg check` warns at 85% for this reason. Fix the archive, then `pg_archivecleanup` or let the backlog drain; do **not** delete from `pg_wal` by hand                                                                                    |
| **A restore lists fine and will not replay**                                             | A base backup was removed while a later delta still needed it — `wal-g delete before` run without `FIND_FULL`, or a bucket lifecycle rule expiring at exactly the retention window rather than five days past it. §8b                                                                                                                             |
| **A DNS record added at INWX never resolves**                                            | INWX is only the registrar. Both zones are delegated to Hetzner's nameservers and owned by OpenTofu, so a record goes into `infra/bootstrap/dns.tf` and needs an apply. `dig @ns.inwx.de` shows the INWX copy, and nobody else asks there (#288)                                                                                                  |
| **An HTTP-01 challenge stays `pending` with `connection refused`**                       | cert-manager's self-check cannot reach the token, while `curl` from outside gets 200. The self-check is DNATed to the Traefik pod on 8000 before the policy sees it, so the controller's egress must name that pod. `kubernetes.instructions.md` has the DNAT table (#1889)                                                                       |
