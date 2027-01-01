# Credentials — what to keep in KeePass

## The short version

**No secret values are in this file, and none ever should be.** It is the inventory: what exists, what it unlocks,
where the working copy lives today, and what breaks if the only copy is lost. Use it as the checklist when filling the
database, and re-read it after any infrastructure change.

Two entries carry most of the risk. Losing **#16**, the SOPS age key, makes every encrypted file undecryptable.
Six entries carry tracked expiries: **#15**, **#28**, **#29**, **#29a**, **#29b** and **#29d**. A lapse of #15 is silent.

The links are in [`LINKS.md`](LINKS.md). The procedures are in `docs/ops/`, and this file points at them rather than
repeating them.

## How to read the "only copy?" column

**Yes** means there is no other copy anywhere, so losing it means regenerating the credential and updating everything that consumes it. Those are the entries
where a password manager is not convenience but the recovery story. **No** means it can be re-derived, re-read from somewhere, or recreated in minutes.

---

## 1. Accounts — logins, 2FA seeds and recovery codes

Store the password, the TOTP seed, **and the recovery codes** for each. The recovery codes are the half people skip, and they are what a lost phone costs.

| #   | Account                                       | Unlocks                                                                                                                                                                  | Status                                 | Only copy?                                        |
| --- | --------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------ | -------------------------------------- | ------------------------------------------------- |
| 1   | **Hetzner** (`accounts.hetzner.com`)          | Everything. Servers, volumes, firewalls, DNS zones, Object Storage, the AVV                                                                                              | In use                                 | Yes                                               |
| 2   | **GitHub** — personal + `enorm-labs` org      | The repository, Actions, GHCR packages, Flux's deploy key, branch protection                                                                                             | In use                                 | Yes                                               |
| 3   | **INWX** (registrar)                          | Domain renewal, nameserver delegation, the DNSSEC DS record                                                                                                              | In use                                 | Yes                                               |
| 4   | **healthchecks.io**                           | The dead-man's switch — its checks, its notification channel, its ping URLs                                                                                              | In use                                 | Yes                                               |
| 4a  | **Better Stack** (`betterstack.com`)          | The site monitor, its alert channel and the Uptime API tokens (ADR-021)                                                                                                  | **In use** — since 2026-08-31          | Yes                                               |
| 5   | **Postflex**                                  | The rented imprint address (§ 5 DDG). **A lapsed renewal breaks § 5 silently**                                                                                           | **In use** — since 2026-08-21          | Yes                                               |
| 6   | **Signal**, the deferred alert route          | The alert bridge's identity. Registration state also lives on a PVC                                                                                                      | **Deferred** — #1812                   | Yes                                               |
| 7   | **Hetzner Webhosting S** (konsoleH)           | The hosting package the mailboxes live on. **Its own login, not the Cloud one**                                                                                          | **In use** — since 2026-08-21          | Yes                                               |
| 7a  | **The three mailbox passwords**               | `hello@`, `security@`, `alerts@` — IMAP, SMTP, webmail. Probe #637, alerts #877                                                                                          | **In use** — since 2026-08-21          | Yes                                               |
| 8   | **OpenObserve** admin login                   | Logs, metrics, dashboards, alert rules. Created at first start                                                                                                           | **In use** — staging, since 2026-08-20 | Yes                                               |
| 8a  | **Anthropic Console** (`platform.claude.com`) | The `event-junkie` workspace and the API key the importer translates with (#26)                                                                                          | **In use** — since 2026-09-08          | Yes                                               |
| 8b  | **Instagram** `eventjunkie.berlin`            | The business account Business Discovery reads as (ADR-048). Login `hello@`                                                                                               | **In use** — since 2026-10-15          | Yes                                               |
| 8c  | **Meta** — Page, business portfolio, app      | The Page "Event Junkie", the portfolio and the app "Event Junkie Importer" (#28)                                                                                         | **In use** — since 2026-10-15          | Yes                                               |
| 8d  | **Scaleway** (`console.scaleway.com`)         | The project `event-junkie`, its Transactional Email domain `notify.event-junkie.de` and the DPA (ADR-054). The project `event-junkie-offsite`, the backup copy (ADR-062) | **In use** — since 2026-10-24          | Yes                                               |
| 8e  | **Google account** (the operator's)           | Owner of the Search Console properties `event-junkie.de` and `event-junkie.com`, and of the Google Cloud project `event-junkie-seo` the API is billed to                 | **In use** — since 2026-09-25          | No — the properties are verified again by DNS TXT |

**On the Hetzner account specifically:** it is the single point of total failure here. It holds the infrastructure, the DNS, the backups and the state file. Only production's encrypted copy at Scaleway is outside it (ADR-062).
Treat its 2FA recovery codes with the same care as the age key in §3.

**`alerts@` (#7a) lives in two more places**: the `openobserve-smtp` Secret on each cluster ([ops/SECRETS.md](ops/SECRETS.md)). A password change in konsoleH
that does not reach both Secrets stops the alert mail without an error anywhere.

---

## 2. API tokens and keys

| #   | Credential                                                                        | Scope / power                                                                                                                                                                                                                                                                                              | Where the working copy lives                                                                                                                                                                                                                                                           | Only copy?                                                    |
| --- | --------------------------------------------------------------------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | -------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | ------------------------------------------------------------- |
| 9   | **Hetzner Cloud API token** (`HCLOUD_TOKEN`)                                      | **Read + write over the whole project.** Servers, networks, firewalls, IPs, DNS                                                                                                                                                                                                                            | macOS Keychain, item `event-junkie-hcloud-token`; loaded by `infra/.envrc`                                                                                                                                                                                                             | Yes — shown once at creation                                  |
| 10  | **Object Storage S3 access key**                                                  | **Project-scoped, not bucket-scoped** — one pair reaches `-tfstate`, `-o2` and `-backups` alike. **No longer the one OpenObserve holds — see 10a**                                                                                                                                                         | Keychain items `event-junkie-s3-access-key` / `event-junkie-s3-secret-key`, plus `/etc/wal-g/credentials.env` on each DB node                                                                                                                                                          | Yes                                                           |
| 10a | **Object Storage S3 key, OpenObserve's own**                                      | **Identical power to #10 — see the correction below.** What it buys is rotation independence, not reduced reach                                                                                                                                                                                            | Keychain items `event-junkie-o2-access-key` / `event-junkie-o2-secret-key`, the `openobserve-credentials` Secret on staging (`flux-system` **and** `observability`), and the password manager                                                                                          | Yes                                                           |
| 11  | **cert-manager Hetzner DNS token**                                                | An hcloud token, **read + write**, for DNS-01. **Staging only** — production uses HTTP-01 and holds none                                                                                                                                                                                                   | Kubernetes Secret `hetzner` in namespace `cert-manager`, **hand-made**                                                                                                                                                                                                                 | Yes — deliberately not SOPS-encrypted                         |
| 12  | **`NVD_API_KEY`**                                                                 | Rate limit on the NVD feed. No access to anything of ours                                                                                                                                                                                                                                                  | GitHub Actions repository secret, and `export NVD_API_KEY=…` locally                                                                                                                                                                                                                   | No — request another                                          |
| 13  | **GitHub PAT, classic, `write:packages`**                                         | Local `docker push` / `helm push` to GHCR. **Fine-grained tokens do not work here**                                                                                                                                                                                                                        | Created on demand; not stored anywhere by the repo                                                                                                                                                                                                                                     | No                                                            |
| 14  | **GitHub PAT for `flux bootstrap`**                                               | One-time, from a laptop, to commit Flux's manifests and create its deploy key. **CI never holds it**                                                                                                                                                                                                       | Created on demand, then discarded                                                                                                                                                                                                                                                      | No                                                            |
| 15  | **`github-dispatch` PAT** (fine-grained) — `event-junkie-staging-github-dispatch` | **`contents: write` on this repository** — can trigger any `repository_dispatch` workflow on `main`                                                                                                                                                                                                        | Created 2026-08-19, **expires 2027-08-20**. **Hand-made** Kubernetes Secret in `flux-system`, one per cluster — nothing in the repo creates it ([`ops/SECRETS.md`](ops/SECRETS.md))                                                                                                    | No                                                            |
| 15a | **`github-dispatch` PAT** — `event-junkie-production-github-dispatch`             | Same power as #15, on the **production** cluster. Created 2026-08-21                                                                                                                                                                                                                                       | Keychain item of that name; **hand-made** Secret in production's `flux-system`. One PAT per cluster by decision, not convenience                                                                                                                                                       | No                                                            |
| 25  | **`event-junkie-release` GitHub App private key**                                 | **`contents: write` + `pull requests: write` on this repository.** Cuts the release and opens the bump ([#868](https://github.com/enorm-labs/event-junkie/issues/868))                                                                                                                                     | GitHub Actions repository secret `RELEASE_APP_PRIVATE_KEY`, with the App id in the variable `RELEASE_APP_ID`                                                                                                                                                                           | Yes — downloaded once, but regenerable                        |
| 26  | **Claude API key** (`APP_ANTHROPIC_API_KEY`) — `event-junkie-app`                 | **One workspace, spend-capped.** Reaches the Messages API and nothing of ours. Translates event descriptions where a source grants it (ADR-026), runs the event-classification check (ADR-041), and drafts events from Instagram captions (ADR-048)                                                        | macOS Keychain, item `event-junkie-anthropic-api-key`; loaded by the repository-root `.envrc`. On each cluster as the hand-made Secret `event-junkie-anthropic` ([`ops/SECRETS.md`](ops/SECRETS.md))                                                                                   | Yes — shown once at creation                                  |
| 27  | **Discogs consumer key and secret** (`APP_DISCOGS_CONSUMER_*`)                    | **Search only, as our application.** 60 requests a minute per address. Reaches nothing of ours. The artist lookup (ADR-035)                                                                                                                                                                                | macOS Keychain, items `discogs-consumer-key` and `discogs-consumer-secret`. On a cluster once it turns the lookup on                                                                                                                                                                   | No — in the Discogs developer settings                        |
| 28  | **Meta Page token** (`APP_INSTAGRAM_ACCESS_TOKEN`)                                | **Reads public business accounts through Business Discovery, as our app.** No write permission. The Instagram drafts (ADR-048). Ends with a Facebook password change of the Page's admin                                                                                                                   | macOS Keychain, item `instagram-token`, made by `scripts/instagram-page-token.sh`. On a cluster as the hand-made Secret `event-junkie-instagram` ([`ops/SECRETS.md`](ops/SECRETS.md)). Data access expires **2027-03-15**, 90 days after the last run of the script                    | No — run the script again                                     |
| 28a | **Instagram publishing token**                                                    | **Publishes on `@eventjunkie.berlin`, as an app of its own.** Reads and answers its comments and its direct messages too: `instagram_basic`, `instagram_content_publish`, `instagram_manage_comments` and `instagram_manage_messages`. `post-publish.py` reads no message. Reaches nothing of ours (#7031) | macOS Keychain only, item `instagram-publish-token`, stored by `scripts/post-publish.py token`. Never on a cluster, never in Actions. Created 2026-12-20, with no expiry as far as the operator knows; Meta does not show one for it, so the first sign of an end is a refused dry run | No — generate another in the app's dashboard                  |
| 29  | **Scaleway IAM key for TEM** (`SPRING_MAIL_PASSWORD`), one per cluster            | **Sends mail as `notify.event-junkie.de`, and nothing else.** The IAM application holds `TransactionalEmailEmailSmtpCreate` on the project `event-junkie` and nothing else. The project ID is the SMTP username                                                                                            | Created 2026-10-24, **expires 2027-10-24**. On a cluster as the hand-made Secret `event-junkie-mail` ([`ops/SECRETS.md`](ops/SECRETS.md)). Shown once at creation                                                                                                                      | No — create a new key in the console                          |
| 29a | **Scaleway IAM key for TEM, read-only** — `event-junkie-tem-read`                 | **Reads the project's Transactional Email: the month's count and the plan.** Sends nothing                                                                                                                                                                                                                 | macOS Keychain, item `event-junkie-tem-read-key`. Read by `scripts/tem-quota.sh` (#4016). On production as the hand-made Secret `event-junkie-mail-quota`, for `ej-mail-quota-high` (#4017). Created 2026-10-29, **expires 2027-10-29**                                                | No — create a new key in the console                          |
| 29b | **Scaleway IAM key for the off-provider copy** — `event-junkie-offsite-copy`      | **Lists, reads and writes objects in the project `event-junkie-offsite`.** Deletes nothing, and the bucket is locked for 30 days (ADR-062)                                                                                                                                                                 | On production's PostgreSQL node only, in `/etc/offsite/credentials.env` (CLUSTER_BOOTSTRAP.md §8c). Shown once at creation. Created 2026-12-10, **expires 2027-12-10**                                                                                                                 | No — create a new key with `scw iam api-key create`           |
| 29c | **`rclone crypt` password and salt** for the off-provider copy                    | **Decrypts the copy at Scaleway.** **Lost, the copy is unreadable**: there is no reset and no other copy                                                                                                                                                                                                   | The operator's password manager, as `rclone obscure` output, and `/etc/offsite/credentials.env` on the node. Never rotated: a new one cannot read what is already copied                                                                                                               | **Never**                                                     |
| 29d | **Scaleway admin key for OpenTofu**                                               | **Creates and deletes Scaleway projects, buckets and IAM** — what `infra/bootstrap/offsite.tf` declares                                                                                                                                                                                                    | macOS Keychain, `event-junkie-scw-access-key` / `-secret-key`, read by `infra/.envrc`. Created 2026-12-10, **expires 2027-12-10**                                                                                                                                                      | No — create a new key in the console                          |
| 30  | **VAPID private key** (`APP_PUSH_VAPID_PRIVATE_KEY`), one per cluster             | **Signs Web Push as this site** (ADR-055). Someone with it can send a notification to the browsers subscribed on that cluster, and nothing else. It reads no data                                                                                                                                          | Made by `scripts/vapid-keys.sh`, no expiry. macOS Keychain, items `event-junkie-<env>-vapid-private-key` and `-public-key`. On each cluster as the hand-made Secret `event-junkie-push` ([`ops/SECRETS.md`](ops/SECRETS.md))                                                           | No — make a new pair; every subscription on that cluster ends |
| 31  | **Brave Search API key**                                                          | **Web search as the operator, within the plan's monthly limit.** Reaches nothing of ours. The agents' search (LINKS.md § 12)                                                                                                                                                                               | `~/.config/brave-search/api-key`, mode `0600`, read by the MCP server through `BRAVE_API_KEY_FILE`                                                                                                                                                                                     | Yes — in the API dashboard                                    |
| 32  | **Jamendo API `client_id`** — app `Event Junkie`                                  | **Reads Jamendo's track catalogue and download links, as our app.** Reaches nothing of ours, and no Jamendo account. The terms allow free use for non-commercial use only (§3.3). Read by `scripts/music-search.py` (LINKS.md § 13)                                                                        | `~/.config/jamendo/client-id`, mode `0600`. The client secret is not used and stays off disk, in the operator's password manager                                                                                                                                                       | No — in the developer portal                                  |
| 23a | **`BETTERSTACK_API_TOKEN`** — Uptime API token                                    | **Read + write over the team's Uptime resources.** The API has no read-only scope, so it can delete the monitor it reads. Used for exactly one `GET`                                                                                                                                                       | GitHub Actions repository secret. Shown once at creation                                                                                                                                                                                                                               | No — mint another                                             |
| 24  | **`CLAUDE_CODE_OAUTH_TOKEN`** — Claude Code subscription token                    | **Spends the Claude subscription.** It reaches nothing in this repository: the agent's GitHub access is the Claude App's, not this token's                                                                                                                                                                 | GitHub Actions repository secret, minted by `claude setup-token`. Shown once                                                                                                                                                                                                           | No — mint another                                             |

**`secrets.GITHUB_TOKEN` is not on this list and never should be.** Actions mints it per run, and
`permissions: packages: write` is the whole configuration.

**#24 buys inference, not access.** [`agent-security.yml`](../.github/workflows/agent-security.yml) runs Claude on a
runner, and the two halves of what that agent can do come from different credentials. This token pays for the model.
Everything the agent touches on GitHub goes through the **Claude GitHub App**, installed on this repository. So
revoking #24 stops the agent running. It does not reduce what a run can reach. Uninstalling the App does that.

**Its expiry is whatever `claude setup-token` sets, and is not known before it exists.** Read the date at creation. If
the token carries one, add it to the `CREDENTIALS` table in
[`credential-expiry-reminder.yml`](../.github/workflows/credential-expiry-reminder.yml) in the same sitting, under the
rule the row above already carries. A lapse here is loud rather than silent — the workflow fails on an auth error — so
it is a lower-stakes entry than #15.

**#15 is the most powerful GitHub credential either cluster holds.** `contents: write` lets it trigger any
`repository_dispatch` workflow on `main`. So there is **one per cluster**, and revoking one does not take the other
down. A second, weaker `github-status` PAT for commit statuses was planned and never created.
[#567](https://github.com/enorm-labs/event-junkie/issues/567) removed the need for it. A HelmRelease reports a chart
version rather than a commit, and no token could have changed that.

**#15 also carries a tracked expiry date, which is the one thing about it worth a reminder.** A
fine-grained PAT caps out at 366 days, and when it lapses **nothing on GitHub says so**. The Environments tab simply
stops gaining entries, which looks identical to "no deploys happened lately". Flux logs the rejection inside the
cluster and nowhere else.

**So it is not left to memory.** [`credential-expiry-reminder.yml`](../.github/workflows/credential-expiry-reminder.yml)
opens an assigned issue 30 days out, and a differently-titled, louder one if the date passes anyway
([#569](https://github.com/enorm-labs/event-junkie/issues/569)). **The dates live in that workflow's `CREDENTIALS`
table as well as in the row above, and the two must be kept in step.** That is the same rule the pinned tool versions
carry.
Adding a credential means one line there and one row here. Rotating one means editing both, which the issue it opens
says explicitly. The name encodes its cluster, because there will eventually be one per cluster per provider, and the
list sorts into pairs that way.

**A token that cannot write fails as silently, and it has no date.** Revocation, or a regeneration without _Contents: write_,
causes it. The same workflow's `dispatch-records` job watches for it every day
([#1003](https://github.com/enorm-labs/event-junkie/issues/1003)). Actions does not hold the PAT, so the job reads the
effect: a publish with no deployment record after it. It opens one issue per environment and closes it when a record
appears. It covers #15 and #15a, and the source-failure path, which uses the same token.

**#25 is the first GitHub App here, and it exists because `GITHUB_TOKEN` cannot do this job.** GitHub suppresses the
events its own token raises. A release created with it fires no `release: published`, so
[`release.yml`](../.github/workflows/release.yml) never runs and nothing is published, with every job green. A pull
request it opens starts no check, so the bump can never merge. An App is a different identity, so both fire.

It has **no expiry**, so it takes no row in `credential-expiry-reminder.yml`. The private key is shown once at
download and is not recoverable. Generating a new one in the App settings replaces it, so a lost key costs one
`gh secret set` rather than a new App.

The durable fix is a **GitHub App** rather than a PAT. It is owned by `enorm-labs` instead of a person, installed on
this repository alone with _Contents: write_, and has no expiry to miss. Flux takes it as `githubAppID` /
`githubAppInstallationID` / `githubAppPrivateKey` in the same Secret, so no manifest changes.

**Why #11 is hand-made while everything else moves to SOPS.** Encrypting a secret into a _public_ repository publishes
its ciphertext permanently. This is the one credential whose exposure cost is highest: read and write control of the
Hetzner account. Its rebuild-survival benefit is also the lowest, because it is staging-only and a two-minute
recreation. That trade is argued in [`ops/SECRETS.md`](ops/SECRETS.md).

---

## 3. Cryptographic keys and key files

These are files, not strings. **Attach the file itself to the KeePass entry** rather than pasting its contents.

| #   | Key                              | What it unlocks                                                                                                                       | Path on the laptop                                                                                       | Only copy?                           |
| --- | -------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------- | -------------------------------------------------------------------------------------------------------- | ------------------------------------ |
| 16  | **SOPS age key pair** ⚠️         | **Every encrypted secret in the repository.** With it, the repository restores everything; without it, the ciphertext in git is noise | `~/.config/sops/age/event-junkie.txt`                                                                    | **Yes — this is the recovery story** |
| 17  | **SSH key for the nodes**        | `ops@` on every server. Root by `sudo` from there                                                                                     | `~/.ssh/id_ed25519_hetzner` (+ its passphrase)                                                           | Yes                                  |
| 18  | **WireGuard client private key** | The tunnel. **Staging has no other way in** — no public 80/443/22/6443                                                                | `~/.wireguard/staging.conf`                                                                              | Yes                                  |
| 18a | **WireGuard key, production**    | Production's tunnel. A separate keypair on a separate subnet (`10.10.0.x` vs staging's `10.10.1.x`) so both can be up at once         | `~/.wireguard/production.conf`                                                                           | Yes                                  |
| 19  | **Kubeconfig**                   | Cluster-admin. Only usable through the tunnel                                                                                         | `~/.kube/event-junkie-staging`, `~/.kube/event-junkie-production`, and both merged into `~/.kube/config` | No — re-fetchable over SSH           |

**#16 is the single most important entry in the database.** The public half is committed in `.sops.yaml` and is safe
to publish. The private half must never reach this repository or the cluster's git history. `age-keygen` writes the
public key as a comment inside the same file, so **back up the file, not the two halves separately**. Rotation goes:
add a second recipient, `sops updatekeys` over every encrypted file, replace the cluster secret, drop the old
recipient. Two recipients exist briefly, so nothing is undecryptable mid-flight.

**#18 has a second half worth storing beside it.** The node's WireGuard _public_ key and endpoint address are what you
need to rebuild a client config without going back to the node.

**#18 and #18a are one entry for each Mac.** Each Mac has its own keypair and its own tunnel address. Two Macs with one
key take the tunnel from each other. A new Mac gets a new peer, not a copy of an old Mac's config. The steps are in
[CLUSTER_BOOTSTRAP.md](ops/CLUSTER_BOOTSTRAP.md#adding-a-mac-to-the-tunnel).

---

## 4. Passwords that live in the cluster or on a node

| #   | Credential                            | What it is                                                                                                       | Source of truth                                                                                                                                                       | Only copy?                                    |
| --- | ------------------------------------- | ---------------------------------------------------------------------------------------------------------------- | --------------------------------------------------------------------------------------------------------------------------------------------------------------------- | --------------------------------------------- |
| 20  | **`events` PostgreSQL role password** | The application's database login                                                                                 | **Both:** SOPS-encrypted in `deploy/clusters/<env>/secrets/events-db.yaml`, restored by Flux. Production since 2026-08-21                                             | No, once encrypted — but only if #16 survives |
| 21  | **healthchecks.io ping URLs** ⚠️      | One opaque UUID per check. **Anyone holding one can suppress the alarm**, and the failure it causes is _silence_ | `/etc/wal-g/credentials.env` on the node, the Secret `openobserve-heartbeat`, the **`HEALTHCHECKS_PING_URL` Actions secret** for `site-production`, and the dashboard | No — readable from the dashboard              |
| 22  | **`/etc/wal-g/credentials.env`**      | The S3 key (#10) plus `HEALTHCHECK_URL` (#21), mode `0640 root:postgres`                                         | Written by hand. **Not in `user_data`** — `user_data` is state                                                                                                        | No — reconstructible from #10 and #21         |
| 23  | **Flux deploy key**                   | Read access to this repository from the cluster                                                                  | Created by `flux bootstrap`; lives in the cluster and in the repo's deploy keys                                                                                       | No — re-bootstrap                             |

**#10a is not a privilege boundary, and it is easy to read as one.** A separate key for the observability stack looks
like least privilege. The pod parses untrusted venue HTML, and should be kept away from the OpenTofu state and the
database backups. Hetzner does not offer that. **S3 credentials there are project-scoped, exactly as #10 says two rows above.**
Tested directly with #10a's key, writing objects to and deleting them from both other buckets:

```
o2 key -> event-junkie-backups    write SUCCEEDED
o2 key -> event-junkie-tfstate    write SUCCEEDED
```

So a compromised OpenObserve reaches the state file and the backups whichever key it holds. **What a separate key does
buy is rotation independence.** Revoking OpenObserve's credential does not stop OpenTofu or wal-g, and the two show up
separately in any access log. That is worth having, and it is not a boundary.

**Found by breaking it.** The staging rebuild on 2026-08-21 recreated `openobserve-credentials` from the Keychain,
and the Keychain held only #10. Entry #10a lived solely in the Secret that the rebuild destroyed, and in the password
manager. It is now
in the Keychain under the names above, so the next rebuild cannot repeat it.

**#20 has a trap in both directions.** The git copy is the source of truth. Bringing up an _existing_ environment
therefore means making the database role match the encrypted value, rather than generating a fresh one. A role and a
Secret that
disagree is a `CrashLoopBackOff` whose cause is two files apart.

**#22 is what a node rebuild silently loses.** The volume carries the database through a rebuild, and this file does
not. A rebuilt node comes back with both timers enabled, `wal-g` installed, `archive_mode = on`, every archive failing,
and no ping. Nothing about it looks wrong. **Paste the same ping URL back rather than creating a new check**, or the
history that makes "late" mean something starts over.

---

## 5. Not credentials, but store them anyway

Small facts that are annoying to re-derive and are needed exactly when something is broken.

- **Node addresses.** The WireGuard tunnel addresses (`10.10.1.1` staging, `10.10.0.1` production), the private
  networks (`10.1.1.0/24` and `10.0.1.0/24`), and each server's public IPv4. Production's database node has a public
  IPv4 for **egress only**. Its firewall admits nothing inbound, so it is reached at `10.0.1.21` through the k3s
  node.
- **The Hetzner project name and Object Storage bucket names.** A bucket name is unique Hetzner-wide, so it is not
  guessable after the fact.
- **The countersigned Hetzner AVV (PDF)**, concluded 2026-08-19. Concluding it and not filing it is the same position
  as not concluding it, the day somebody asks.
- **The `age` public key** (`age1…`). It is in `.sops.yaml`, and having it beside the private key means a rebuild does
  not need the repository first.

---

### What is in the macOS Keychain, and why that is not a backup

`infra/.envrc` and the repository-root `.envrc` load some of these. The rest are there so a rebuild does not need the password manager at 02:00. **The
Keychain is a working copy, not the record.** It lives on one laptop and is not versioned. The 2026-08-21 rebuild
proved what happens when something exists only in a place that gets destroyed.

| Keychain item                                          | Which entry        | Loaded by                                                                               |
| ------------------------------------------------------ | ------------------ | --------------------------------------------------------------------------------------- |
| `event-junkie-hcloud-token`                            | #9                 | `infra/.envrc`, and `scripts/cluster-secrets.sh` into `hetzner`                         |
| `event-junkie-s3-access-key` / `-secret-key`           | #10                | `infra/.envrc`, and `MINIO_*` for the bucket provider                                   |
| `event-junkie-o2-access-key` / `-secret-key`           | #10a               | `scripts/cluster-secrets.sh`, into `openobserve-credentials`                            |
| `event-junkie-staging-github-dispatch`                 | #15                | `scripts/cluster-secrets.sh`, into `github-dispatch`                                    |
| `event-junkie-production-github-dispatch`              | #15a               | `scripts/cluster-secrets.sh`, into `github-dispatch`                                    |
| `event-junkie-staging-healthcheck-url`                 | #21                | by hand, into `/etc/wal-g/credentials.env`                                              |
| `event-junkie-production-healthcheck-url`              | #21                | as above                                                                                |
| `event-junkie-production-events-db`                    | #20                | by hand, and encrypted into git                                                         |
| `event-junkie-staging-o2-root-password`                | #8                 | `scripts/cluster-secrets.sh`, into `openobserve-credentials`                            |
| `event-junkie-staging-metrics-password`                | the `metrics` role | by hand, and encrypted into git as `postgres-exporter`                                  |
| `event-junkie-production-o2-root-password`             | #8                 | `scripts/cluster-secrets.sh`, into `openobserve-credentials`                            |
| `event-junkie-<env>-o2-ingestion-token`                | #8                 | `scripts/o2-ingestion-token.sh`, into `openobserve-collector-auth`                      |
| `event-junkie-<env>-next-o2-ingestion-token`           | #8                 | as above, for `rebuild-node.sh --next`; stale after the cutover                         |
| `event-junkie-production-metrics-password`             | the `metrics` role | by hand, and encrypted into git as `postgres-exporter`                                  |
| `event-junkie-production-bff-password`                 | the `bff` role     | by hand, and encrypted into git as `events-bff-db`                                      |
| `event-junkie-anthropic-api-key`                       | #26                | the repository-root `.envrc`, and `scripts/cluster-secrets.sh`                          |
| `discogs-consumer-key`, `-secret`                      | #27                | `scripts/cluster-secrets.sh`, into `event-junkie-discogs`                               |
| `instagram-token`                                      | #28                | `scripts/instagram-posts.sh`, and `scripts/cluster-secrets.sh`                          |
| `instagram-publish-token`                              | #28a               | `scripts/post-publish.py`                                                               |
| `event-junkie-staging-bff-password`                    | the `bff` role     | by hand, and encrypted into git as `events-bff-db`                                      |
| `event-junkie-alerts-smtp-password`                    | #7a                | `scripts/cluster-secrets.sh`, into `openobserve-smtp`                                   |
| `event-junkie-<env>-o2-heartbeat-url`                  | #21                | `scripts/cluster-secrets.sh`, into `openobserve-heartbeat`                              |
| `event-junkie-scaleway-project-id`                     | #29                | `scripts/cluster-secrets.sh`, the `event-junkie-mail` username                          |
| `event-junkie-<env>-tem-secret-key`                    | #29                | `scripts/cluster-secrets.sh`, into `event-junkie-mail`                                  |
| `event-junkie-tem-read-key`                            | #29a               | `scripts/tem-quota.sh`, and `scripts/cluster-secrets.sh` into `event-junkie-mail-quota` |
| `event-junkie-scw-access-key` / `-secret-key`          | #29d               | `infra/.envrc`, for the `scaleway` provider in `bootstrap/`                             |
| `event-junkie-scw-organization-id`                     | #29d               | `infra/.envrc`, as `SCW_DEFAULT_ORGANIZATION_ID`                                        |
| `event-junkie-<env>-vapid-private-key` / `-public-key` | #30                | `scripts/cluster-secrets.sh`, into `event-junkie-push`                                  |
| `event-junkie-images-access-key` / `-secret-key`       | the images keypair | `scripts/cluster-secrets.sh`, into `event-junkie-images`                                |
| `event-junkie-<env>-imgproxy-key` / `-salt`            | none, regenerable  | `scripts/cluster-secrets.sh`, into `event-junkie-imgproxy`                              |

**`scripts/cluster-secrets.sh <env>` creates a cluster's hand-made Secrets from these items.** `<env>` is `staging` or `production`, one item each.
`--import` fills an absent item from the live cluster once, and never overwrites one.

**Every one of these belongs in KeePass too.** The two OpenObserve and metrics passwords were regenerated during the
2026-08-21 rebuild rather than recovered, because the old values died with the node's PVC. If the password manager
still holds the pre-rebuild ones, they are stale.

## 6. Suggested KeePass layout

One group per section above maps cleanly onto how these are actually used:

```
event-junkie/
├── Accounts/          Hetzner · konsoleH · GitHub · INWX · healthchecks.io · Postflex · Signal · OpenObserve · Anthropic
├── Mailboxes/         hello@ · security@ — one entry each, not one for "mail"
├── API tokens/        HCLOUD_TOKEN · S3 key pair · cert-manager DNS token · NVD · Claude · the PATs
├── Keys/              age key (file attachment) · SSH key (file) · WireGuard config (file) · kubeconfig
├── Cluster & node/    events role password · ping URLs · wal-g credentials.env
└── Reference/         addresses · bucket names · the AVV PDF · the age public key
```

**Two entries deserve a note in their own description**, because no reset recovers them. They are the **age private
key** (#16) and the **Hetzner account recovery codes** (#1).

---

## 7. What is _not_ here, and why

- **`secrets.GITHUB_TOKEN`** — minted per workflow run.
- **The `gcloud` sign-in for the Search Console API** (`~/.config/gcloud/application_default_credentials.json`). It is the operator's Google
  login (#8e), and `gcloud auth application-default login` makes it again. The command is in `scripts/search-console.py`.
- **The k3s node token, the Flux deploy key's private half, the WireGuard server key.** All are generated on the node
  or by the tool at bootstrap, and all are recreated by re-running it. There is nothing to store, and storing them
  would only make a stale copy.
- **`admin_cidrs`** — an input, not a secret. It stopped mattering once WireGuard replaced it as the access control.
