# Secrets

What is encrypted into git and restored by Flux, what stays hand-made and why, and the procedure for each. Split by who has to do it.

## The short version

- **Eighteen objects.** Three are encrypted into git and restored by Flux: `events-db`, `events-bff-db` and `postgres-exporter`.
  `scripts/cluster-secrets.sh <env>` creates the other fifteen from the Keychain, and `--check` compares them with it.
- **Only `github-dispatch` cannot be regenerated.** Everything else comes back from the Keychain, a local file, or an `ALTER ROLE`.
- **A rebuild silently loses every hand-made one**, and the cluster comes back looking healthy. §8b is the same shape.
- **`sops-age` is the whole recovery story.** The repository without it is noise.
- **Set `SOPS_AGE_KEY_FILE` in the same call as `sops`.** The key is `~/.config/sops/age/event-junkie.txt`. A default `keys.txt` can hold another key,
  and then sops fails with `identity did not match any of the recipients`.
- **A new key in an encrypted Secret goes in with `sops set`.** Flux applies it a few minutes after the merge. The importer and the BFF read it only at
  start, so the operator restarts them.

```sh
scripts/cluster-secrets.sh staging --check                    # every hand-made key against the Keychain, by length
export SOPS_AGE_KEY_FILE=~/.config/sops/age/event-junkie.txt
sops -d deploy/clusters/staging/secrets/events-db.yaml | head  # can I still decrypt?
sops set deploy/clusters/staging/secrets/events-db.yaml '["data"]["KEY"]' '"<base64>"'  # one key, no editor, other ciphertext unchanged
flux --context event-junkie-staging get helmreleases -A       # a missing credential fails the release, by design
```

> **In place on both staging and production.** The three database Secrets are committed encrypted and restored by Flux. `hetzner` and `github-dispatch` stay hand-made by
> decision. `github-dispatch` is the one place the "encrypt it, the value is a nuisance at worst" reasoning does not hold, because its scope is
> `contents: write`. See the note under the table.

## The eighteen objects, and where each comes from

| Secret                       | Namespace                                         | Holds                                                      | Created at                                                     |
| ---------------------------- | ------------------------------------------------- | ---------------------------------------------------------- | -------------------------------------------------------------- |
| `events-db`                  | `event-junkie`                                    | the `events` role's password, the operator's ids (#7615)   | [CLUSTER_BOOTSTRAP.md](CLUSTER_BOOTSTRAP.md) §8                |
| `hetzner`                    | `cert-manager`                                    | an hcloud API token, **read+write** — staging only         | §8                                                             |
| `openobserve-credentials`    | `flux-system` **and** `observability` — see below | the root login and an `-o2` S3 keypair                     | [SECRETS.md](SECRETS.md) §openobserve-credentials              |
| `openobserve-collector-auth` | `observability` **and** `observability-agent`     | an ingestion token as a `Basic` header, for the collectors | §openobserve-collector-auth, below — after OpenObserve runs    |
| `github-dispatch`            | `flux-system`                                     | a fine-grained PAT, **`contents: write`** on one repo      | [CLUSTER_BOOTSTRAP.md](CLUSTER_BOOTSTRAP.md) §8 — **after** §9 |
| `postgres-exporter`          | `observability`                                   | the `metrics` role's DSN                                   | git, encrypted — §postgres-exporter, below                     |
| `event-junkie-anthropic`     | `event-junkie`                                    | the Claude API key for every Anthropic caller              | §event-junkie-anthropic, below                                 |
| `event-junkie-discogs`       | `event-junkie`                                    | the Discogs application's consumer key and secret          | §event-junkie-discogs, below                                   |
| `event-junkie-instagram`     | `event-junkie`                                    | the Meta Page token for the Instagram drafts               | §event-junkie-instagram, below                                 |
| `sops-age`                   | `flux-system`                                     | the age key that decrypts the three database Secrets       | §3, below                                                      |
| `event-junkie-images`        | `event-junkie`                                    | an S3 keypair for the cached image bucket **only**         | §event-junkie-images, below                                    |
| `event-junkie-imgproxy`      | `event-junkie`                                    | the key and salt that sign imgproxy URLs                   | §event-junkie-imgproxy, below                                  |
| `openobserve-smtp`           | `observability`                                   | the `alerts@` mailbox password, for the alert mail         | §openobserve-smtp, below                                       |
| `openobserve-heartbeat`      | `observability`                                   | the ping URL of the check `o2-<environment>`               | §openobserve-heartbeat, below                                  |
| `event-junkie-mail`          | `event-junkie`                                    | the Scaleway TEM login the BFF sends mail with             | §event-junkie-mail, below                                      |
| `events-bff-db`              | `event-junkie`                                    | the `bff` role's password, the BFF's own login             | git, encrypted — §events-bff-db, below                         |
| `event-junkie-push`          | `event-junkie`                                    | the VAPID key pair the BFF signs Web Push with             | §event-junkie-push, below                                      |
| `event-junkie-mail-quota`    | `event-junkie`                                    | the read-only Scaleway key — production only               | §event-junkie-mail-quota, below                                |

**`scripts/cluster-secrets.sh` carries the same list, with the Keychain item behind each key.** The sections below say why each Secret exists and how to make
its value. A rebuild runs the script, not the commands below. Add a Secret to the table and to the script in the same change.

**All eighteen belong in that table.** Two were once documented only in their own sections below and never reached this summary. A rebuild that followed it would restore
four, which is exactly the failure mode a summary exists to prevent. Add a row here in the same change that adds a secret.

**Every one of these is per cluster.** The table lists eighteen objects, not eighteen values. Staging and production each hold their own copy. Two of them hold
_different_ values on purpose: `github-dispatch`, so revoking one does not take both clusters down, and `openobserve-credentials`, since
[#880](https://github.com/enorm-labs/event-junkie/issues/880). `openobserve-collector-auth` differs too, because each OpenObserve generates its own ingestion token.

**Only `github-dispatch` cannot be regenerated.** `hetzner` is the Keychain's `HCLOUD_TOKEN`, `sops-age` is `~/.config/sops/age/event-junkie.txt`, and
`postgres-exporter` is an `ALTER ROLE` away. OpenObserve's root password can be brand new, because its PVC is `local-path` on the node's disk. The metadata DB
dies with the node, and the Secret re-seeds the root user at first boot. Worth knowing before copying secrets out of a cluster you are about to destroy.

Their values live in the cluster and in the Keychain, and nowhere in this repository. **That is the whole problem**, and it is the same shape as the backup credential in §8b. A cluster
rebuild silently loses them, and everything comes back looking healthy. The failure is a `CrashLoopBackOff` at best, and a certificate that quietly stops
renewing at worst.

`/etc/wal-g/credentials.env` and `/etc/offsite/credentials.env` are deliberately **not** in this list. They live on the node rather than in the cluster,
so SOPS does not reach them — see [HEALTHCHECKS.md](HEALTHCHECKS.md), CLUSTER_BOOTSTRAP.md §8b and §8c.

### `event-junkie-images` — and the one place a shared keypair must not be used

The importer writes cached venue images to `event-junkie-images`, and the BFF reads them back to serve them (ADR-019).
Both need an S3 keypair, and **neither may be given the project-wide one.**

§92 above already makes this argument about OpenObserve: one keypair, `event-junkie-s3-access-key` in the Keychain,
reaches every bucket including `-backups` and `-tfstate`. Here the same objection is sharper rather than merely equal.
**The importer is the workload that fetches URLs taken out of scraped HTML.** A credential that reads the database
backups and the OpenTofu state turns a server-side request forgery into an infrastructure compromise. `ImageUrlValidator`
is a control and not a guarantee. It says so itself.

**So create a keypair for this bucket and nothing else.** A second keypair alone does not narrow the reach: a Hetzner
keypair reads and writes every bucket of the project by default. A bucket policy narrows it, per key and per action
([Hetzner's S3 credentials FAQ](https://docs.hetzner.com/storage/object-storage/faq/s3-credentials/)). This repository
applies none. This is a decision about what you type in, not a change to any manifest.

**One Secret, mounted into two workloads.** It is one bucket, so a second keypair is a second thing to rotate for no
gain. The scoping matters twice over here. With `images.serving.enabled` the same keypair sits in the pod that Traefik
can reach. Without a bucket policy that allows it `s3:GetObject` only, the BFF holds a key that can write, although it
only ever gets.

```sh
kubectl create secret generic event-junkie-images -n event-junkie \
  --from-literal=IMAGE_STORAGE_ACCESS_KEY=<the images-bucket access key> \
  --from-literal=IMAGE_STORAGE_SECRET_KEY=<the images-bucket secret key>
```

**Losing it costs a refetch, not data.** Every cached image can be fetched again from the venue, which is what ADR-019
§2.1 means by the only re-derivable data here. So it is the least dangerous of the seven to lose. Its blast radius if
leaked depends entirely on how narrowly it was scoped.

**Without it both still run.** No credentials means no client is built. The importer records images and stores nothing,
and the BFF answers 503 on the image route. Both say so at startup, and a local run needs no bucket access at all.

### `event-junkie-imgproxy` — the one that is not a credential

imgproxy runs as a sidecar in the importer pod and checks a signature on every URL it is asked to
process. The key and salt are what produce that signature (ADR-020).

**It reaches nothing.** The other seven are credentials to a service. This pair is not.

It is a shared secret between two containers in one pod. Its job is to stop anything but the
importer calling the sidecar. imgproxy also binds `127.0.0.1`. Nothing outside the pod reaches it at
all, so the signature is the second lock rather than the only one.

**So losing it costs nothing.** Generate a fresh pair, restart the pod, and both sides agree again.
No stored object is signed, and no URL survives a restart. It is the least dangerous of the eighteen on
every axis, which is worth stating so a rebuild does not treat it as precious.

**One command makes a new pair.** It writes both values to the Keychain and to the Secret, and then restarts the importer. It also creates the pair the first
time:

```sh
scripts/cluster-secrets.sh staging --rotate event-junkie/event-junkie-imgproxy
```

**Run it while no source is `RUNNING`.** The restart stops an import in flight. That source then stays `RUNNING` until the staleness guard marks it `FAILED`.
`--rotate` refuses every other Secret. Each other value comes from a provider console, or a new one ends something, as with the VAPID pair.

**Both values are hex, and imgproxy decodes them.** Signing with the ASCII of the hex string produces
a signature imgproxy rejects. The error is a `403 Forbidden`, which reads like a wrong key rather
than a wrong encoding.

**The sidecar also gets the images bucket keypair**, because it reads originals over S3 rather than
being handed bytes. That is the same Secret as above and not a second one.

## Why SOPS + age, and not Sealed Secrets

Recorded so it is not re-litigated. **Sealed Secrets keeps its private key in the cluster.** The one event you most want to survive is losing the cluster. That is
the event which makes every sealed secret in git permanently undecryptable. SOPS keeps the key outside, so the repository plus the key is a complete
recovery, which is the property being bought.

For one operator the operational difference is otherwise small, and the deciding argument is rebuild survival rather than ergonomics.

## Which Secrets go into git, because this repository is public

**Encrypting a secret into a public repository publishes its ciphertext, permanently.** Git history is world-readable, forkable and archived, so "we rotated it
later" does not un-publish the bytes. That is fine for a value whose exposure requires a future break in X25519 — and it is a different conversation for each
secret.

| Secret                       | If the ciphertext were ever broken                                                                                        | Worth encrypting into a public repo?        |
| ---------------------------- | ------------------------------------------------------------------------------------------------------------------------- | ------------------------------------------- |
| `events-db`                  | A Postgres password for a server reachable only through the private network and WireGuard. Useless without network access | **Yes**                                     |
| `github-dispatch`            | Triggering `repository_dispatch` workflows on `main`. **Stronger than `hetzner` and `events-db`** — see below             | **No** — see below                          |
| `hetzner`                    | **Read+write control of the Hetzner account** — servers, volumes, firewalls, the lot                                      | **Recommend not**                           |
| `openobserve-credentials`    | Admin login to every log and metric, **and** Object Storage keys reaching every bucket                                    | **No** — see below                          |
| `openobserve-collector-auth` | Writing logs and metrics into any stream. No search, no read, no administration (#5484)                                   | **No** — it can fill or pollute the streams |
| `event-junkie-anthropic`     | Someone else spends against one Anthropic workspace, up to its cap. No data of ours, no infrastructure                    | **No** — see below                          |
| `event-junkie-discogs`       | Someone else searches Discogs as our application, at 60 requests a minute. No data of ours, no infrastructure             | **No** — as the Anthropic key               |
| `event-junkie-instagram`     | Someone else reads public business accounts as our Meta app, against its rate limit. No data of ours, no write permission | **No** — as the Anthropic key               |
| `openobserve-smtp`           | Mail sent as `alerts@`, and the alert mail read from that mailbox. Reset in konsoleH in a minute                          | **No** — one mailbox, two clusters          |
| `openobserve-heartbeat`      | Someone else can keep the check quiet while OpenObserve is down. No data of ours, no access                               | **No** — as the Anthropic key               |
| `events-bff-db`              | The `bff` role's Postgres password, for the same server as `events-db`. Useless without network access                    | **Yes** — as `events-db`                    |
| `postgres-exporter`          | A DSN for the `metrics` role, which reads only the statistics views. Same server, useless without network access          | **Yes** — as `events-db`                    |
| `event-junkie-mail`          | Someone else sends mail as `notify.event-junkie.de`, from anywhere, against the TEM quota and the domain's reputation     | **No** — as the Anthropic key               |
| `event-junkie-mail-quota`    | Someone else reads the project's Transactional Email, from anywhere. It sends nothing                                     | **No** — as the Anthropic key               |
| `event-junkie-push`          | Someone else sends notifications as the site to that cluster's subscribers. It reads nothing                              | **No** — a new pair ends every subscription |
| `event-junkie-images`        | Read and write on the image bucket, from anywhere. Every bucket of the project if no bucket policy narrows the key        | **No** — as the Anthropic key               |
| `event-junkie-imgproxy`      | Someone can sign imgproxy URLs. Useless without access to the importer pod, because imgproxy binds `127.0.0.1`            | **No** — a new pair costs nothing           |
| `sops-age`                   | Not applicable. It is the key that decrypts the others                                                                    | **Never** — it is the key                   |

**On `github-dispatch`.** The table's logic is exposure cost. A broken `github-dispatch` ciphertext buys `contents: write` on this repository. Under
ADR-016, what lands on `main` is what the cluster runs, so repository write access is one branch-protection rule away from cluster access. That is the
same argument that kept the Hetzner token hand-made, applied to a different asset.

**On `event-junkie-anthropic`.** The exposure cost is one of the lowest in the table — a spend cap bounds it and revoking takes one click. It is hand-made anyway, for
two other reasons. Anyone who holds it can use it, from anywhere, with **no network precondition**. That is the property that makes `events-db` safe to encrypt
and this key not. Regenerating it is also a Console click, so the rebuild-survival benefit that justifies encrypting anything is nil. A cluster that
never creates it is healthy. `importer.translation.engine` defaults to `none`, and `importer.eventClassification.enabled` and
`importer.instagram.enabled` to `false`. With all three off the deployment names no Secret at all.

**Hand-made, like `hetzner`, not encrypted like `events-db`.** The rebuild-survival benefit is small, because recreating a PAT is a two-minute job, and the
exposure cost is higher than the cost of `hetzner`.

**These Secrets are in git today: `events-db`, `events-bff-db` and `postgres-exporter`.** They are the rows that say **Yes**. Every other Secret stays
hand-made by decision.

**What hand-made means operationally**, because it is easy to assume Flux will handle it. Nothing in this repository creates this Secret, and no deploy brings
it. It is typed once against the cluster and exists nowhere else:

```sh
kubectl --context event-junkie-staging create secret generic github-dispatch \
  -n flux-system --from-literal=token=<the PAT>
```

Until it exists, the `github-dispatch` Provider reconciles into a failed state and sends no dispatch. The Alerts are configured correctly and simply have
no credential to use. Once it exists, notification-controller picks it up on its next reconcile, and **nothing needs restarting**. The order does not matter, only that
both eventually exist.

**Existence is not the check, and a rotation is exactly when this bites.** A present but read-only token looks identical from here — see
[CLUSTER_BOOTSTRAP.md](CLUSTER_BOOTSTRAP.md) §8 for the probe that separates them, and run it after every regeneration.

**On `openobserve-credentials` (#271): hand-made.** Two assets in one Secret, and the second is the one that decides it.

The root login buys the observability stack: every log line and metric staging holds. LEGAL.md §7.5 is explicit that log content can carry personal data, so
that alone argues against publishing ciphertext permanently.

**The Object Storage keys are worse, and the reason is scope.** There is one S3 keypair for the whole project — `event-junkie-s3-access-key` in the Keychain —
and it reaches **every bucket**, `-backups` and `-tfstate` included. So the same credential that lets OpenObserve write Parquet also reads the database
backups and the OpenTofu state. Encrypting that into a public repository is the `hetzner` argument again with a wider blast radius.

> **Worth fixing rather than only documenting.** A pod that ingests untrusted content should not hold a credential that reaches the infrastructure state. This
> one ingests venue HTML in error strings, and request paths from the open internet. **Give OpenObserve its own S3 keypair**, so it can be rotated without
> breaking the state backend. Scope it to `-o2` with a bucket policy. The Secret below takes whatever keys it is given. This is a decision about
> what you type into it, not a change to any manifest.

**Both clusters took that advice, and they share one keypair** ([#880](https://github.com/enorm-labs/event-junkie/issues/880)). It was created for
OpenObserve alone, and both instances hold it. So it rotates without breaking the state backend. It does not rotate per cluster: a new key goes into
both Secrets. Hetzner issues credentials per project rather than per bucket, so the key does **not** narrow what OpenObserve reaches. Narrowing the
reach needs a bucket policy denying that key on `-backups` and `-tfstate`, which is a separate question.

**What hand-made means here**, same as `github-dispatch` above: nothing in this repository creates it and no deploy will bring it. Four keys in one Secret,
because the chart reads two directly (`auth.existingRootUserSecret`) and Flux merges the other two in through `valuesFrom`:

**`ZO_ROOT_USER_PASSWORD` must satisfy OpenObserve's own policy**, and it is enforced late. The pod
starts, replays its write-ahead log, and _then_ panics with `ZO_ROOT_USER_PASSWORD is too weak`.
Nothing before that point complains, so a rejected password looks like a broken deployment rather
than a bad value. **8-128 characters with at least one lowercase, one uppercase, one digit and one
special character.** Most generated passwords qualify. A long random alphanumeric one does not.

```sh
kubectl --context event-junkie-staging create namespace observability
kubectl --context event-junkie-staging create secret generic openobserve-credentials \
  -n flux-system \
  --from-literal=ZO_ROOT_USER_EMAIL=<a role address, not a personal one> \
  --from-literal=ZO_ROOT_USER_PASSWORD=<generated, stored in the password manager> \
  --from-literal=ZO_S3_ACCESS_KEY=<the -o2 access key> \
  --from-literal=ZO_S3_SECRET_KEY=<the -o2 secret key>
```

**The root login as an HTTP header, for the `apply.sh` scripts only.** The `deploy/*/apply.sh` scripts send `Basic <base64 of email:password>`, not a
user and a password. `scripts/cluster-secrets.sh` derives the header from the root password and writes it to `O2_BASIC_AUTH_HEADER`, a fifth key in the
`flux-system` copy of `openobserve-credentials`. There is nothing extra to store in the password manager.

**Rotate the root password, and that header goes stale silently.** The next `apply.sh` run is refused. [§Rotating the OpenObserve root
password](#rotating-the-openobserve-root-password) has the procedure.

### `openobserve-collector-auth` — the collectors' ingestion token

**The collectors do not use the root login.** They send an ingestion token (`o2oi_…`) as `Basic <base64 of name:token>` (#5484). The token can post to the
OTLP ingest routes. It cannot search, read a log, or change a user or a stream. OpenObserve answers `401` to it on every other route.

`scripts/cluster-secrets.sh` writes it to two places:

- `openobserve-collector-auth`, key `authorization`, in `observability` for the gateway.
- The same Secret in `observability-agent` for the agent DaemonSet. A `secretKeyRef` reads only from the pod's own namespace.

**The collectors read it at start, from the env var `OO_AUTH`** (#5316). The exporters reference it as `${env:OO_AUTH}`. So the header is not in the
rendered `OpenTelemetryCollector` resources or in the Helm release. **The Secret must exist before the collector starts.** If it does not, the pod stays in
`CreateContainerConfigError`, and no log or metric reaches OpenObserve.

**OpenObserve generates the token, so nothing can create it in advance.** It lives in OpenObserve's metadata DB, on the node's disk. The Keychain item
`<kube context>-o2-ingestion-token` holds a copy as `<name>:<token>`, for example `event-junkie-staging-o2-ingestion-token`. Each cluster has its own
token. One script creates it, switches the collectors and checks them:

```sh
scripts/o2-ingestion-token.sh staging --dry-run   # the forward, the root login, and whether the Keychain token is enabled
scripts/o2-ingestion-token.sh staging             # keeps a token that still works, or creates one; then the Secrets, new collector pods, the checks
scripts/o2-ingestion-token.sh staging --rotate    # a new token, then the old one disabled
```

The checks: new collector pods are Ready, their logs show no `Unauthorized`, and rows arrive in `default`. If a check after the switch fails, look at the
collector logs first:
`kubectl --context event-junkie-<env> -n observability logs statefulset/o2c-openobserve-collector-gateway-collector | grep -i unauthorized`.

**OpenObserve 1.1.2 cannot delete or rotate a token.** It can only create, list, enable and disable one. So `--rotate` creates a token with a new name,
`collectors-<UTC minute>`, and disables the old one after the checks pass. A disabled token stays in the list. Disable a token by hand in IAM > Ingestion
Tokens.

**A rebuild starts an empty OpenObserve, and the Keychain token is then invalid.** `scripts/rebuild-node.sh` leaves the two collector Secrets out of its
`secrets` step and runs the script in its `o2token` step, after `ready`. Until then the collectors stay in `CreateContainerConfigError`.

**The second pair of `rebuild-node.sh --next` has its own Keychain item**, `event-junkie-<env>-next-o2-ingestion-token`. So the running cluster's copy
stays correct until the cutover. `cutover.sh prepare` empties the new OpenObserve, and then creates a token again. After the cutover, `follow-up` runs
`rebuild-node.sh` in place, which creates the token under `event-junkie-<env>-o2-ingestion-token`. The `-next` item is then stale, and you can delete it.

**Rotating the root password does not touch the token.** The collectors keep running through it.

**`-n flux-system`, and then again in `observability`.** `valuesFrom` resolves Secrets in the HelmRelease's own namespace, which is `flux-system` like every
other release here. The chart's `existingRootUserSecret` reads from the release's _target_ namespace instead. **So this Secret has to exist in both**: the same
contents, created twice, until that asymmetry is worth solving properly.

**Production is the same five commands with `--context event-junkie-production`**, and two of the values are deliberately different: its own root password,
and its own `-o2` keypair. Four copies in total across the two clusters, which is the cost of `valuesFrom` and `existingRootUserSecret` resolving in
different namespaces.

**Nothing there needs a bucket name or a prefix.** Each cluster writes under its own key prefix in the shared `event-junkie-o2`: `production-2/` and
`staging/`. Each is set in that cluster's `openobserve.yaml`, where it is reviewable, rather than in the Secret. A credential decides _whether_ it can
write, never _where_.

Until it exists the release reconciles into a failed state, which is the intended shape. A missing credential should stop the deploy, rather than produce a
running server nobody can log into. Once it exists, helm-controller picks it up on the next reconcile and nothing needs restarting.

### `event-junkie-anthropic` — the one that is not needed for a healthy cluster

The Claude API key for the three callers of Anthropic in the importer: translation (ADR-026), the event-classification check (ADR-041) and the Instagram
drafts (ADR-048). The Secret holds one key, `APP_ANTHROPIC_API_KEY`. The chart value `importer.anthropic.existingSecret` names it. **Create it only when
one of the callers is about to go on.** The deployment names the Secret only when `importer.translation.engine` is `anthropic`, or
`importer.eventClassification.enabled` or `importer.instagram.enabled` is `true`. With all three off, the importer runs without it, and a missing one is
not a failure to diagnose. With one on and the Secret missing, the pod does not start.

```sh
kubectl --context event-junkie-staging -n event-junkie create secret generic event-junkie-anthropic \
  --from-literal=APP_ANTHROPIC_API_KEY="$(security find-generic-password -a "$USER" -s event-junkie-anthropic-api-key -w)"
kubectl --context event-junkie-production -n event-junkie create secret generic event-junkie-anthropic \
  --from-literal=APP_ANTHROPIC_API_KEY="$(security find-generic-password -a "$USER" -s event-junkie-anthropic-api-key -w)"
```

One key serves both clusters and every caller, from the `event-junkie` workspace in the Anthropic Console. The workspace carries the spend cap, so a second
key would split the budget without splitting the risk. Rotating is `kubectl delete secret` and this command again, followed by a restart of the importer.

**Production sets `engine: anthropic` and translates. Staging sets `none` since 2026-09-09.** Both ran the engine until then, which billed the same 84 sources
twice for output nobody read on staging. The engine is not the switch that spends: a source needs `translation_licence = PERMITTED` as well.
`scripts/apply-licence-review.py` sets it for each source whose description the venue does not prohibit. ADR-027 reads that verdict off the display rule,
instead of waiting for a venue's own answer. Staging's Secret stays in place, so putting `anthropic` back is the only step needed to translate there again.

### `event-junkie-discogs` — the one that is not needed for a healthy cluster either

The consumer key and secret of the Discogs application the importer searches with (ADR-035). Without the Secret nothing fails. `importer.discogs.enabled`
defaults to `false`, so the deployment names no Secret, and the importer sends nothing to Discogs.

```sh
kubectl --context event-junkie-staging -n event-junkie create secret generic event-junkie-discogs \
  --from-literal=APP_DISCOGS_CONSUMER_KEY="$(security find-generic-password -s discogs-consumer-key -w)" \
  --from-literal=APP_DISCOGS_CONSUMER_SECRET="$(security find-generic-password -s discogs-consumer-secret -w)"
```

The same command against `event-junkie-production`. One application serves both clusters. The rate limit counts per source address, so each cluster has its
own 60 requests a minute. Create the Secret before a cluster sets `importer.discogs.enabled: true`. Otherwise the importer pod does not start. Rotating is a new
secret in the Discogs developer settings, then `kubectl delete secret`, this command again, and a restart of the importer.

### `event-junkie-instagram` — needed only while the Instagram drafts are on

The token the importer reads Business Discovery with (ADR-048). The Secret holds one key, `APP_INSTAGRAM_ACCESS_TOKEN`. The chart value
`importer.instagram.existingSecret` names it. `importer.instagram.enabled` defaults to `false`, so the deployment names no Secret, and the importer reads no
account. With the drafts on and the Secret missing, the pod does not start.

The token is a **Page token** of the Page "Event Junkie", for the app "Event Junkie Importer". `scripts/instagram-page-token.sh` makes it from a
short-lived user token of the app's admin and the app secret, and stores it in the keychain item `instagram-token`. The token has no expiry date, but
**Meta's data access for it expires 90 days after the admin last authorised the app**. `credential-expiry-reminder.yml` opens an issue 30 days before.
**A Facebook password change or the loss of admin rights on the Page ends it too.** Run the script again in each case. Leave `business_management` out
of the user token: the pass needs only the four permissions above.

A system user token is not an option without App Review. Business Discovery refuses it with error 10 under Standard Access, in Live mode too
(2026-10-15). A Graph API Explorer token expires within hours, and a long-lived user token after 60 days. The system user `importer` stays in the
business portfolio for the day App Review grants Advanced Access.

```sh
kubectl --context event-junkie-production -n event-junkie create secret generic event-junkie-instagram \
  --from-literal=APP_INSTAGRAM_ACCESS_TOKEN="$(security find-generic-password -s instagram-token -w)"
```

Only production runs the pass. Staging has the pass off and needs no Secret. Meta's rate limit is about 200 calls an hour per app. Rotating is `scripts/instagram-page-token.sh`, then `kubectl delete secret`, this command again, and a restart of the importer. An
expired or revoked token fires `ej-instagram-access-refused`.

### `postgres-exporter` — a monitoring role, not the application's

**Encrypted into git, as `events-db`. The role behind it is made by hand**, because creating a role is `psql`, not `kubectl`.

**Do not reuse the `events` role.** It owns the schema and can write. An exporter that only reads
`pg_stat_*` has no business holding that. PostgreSQL ships `pg_monitor` for exactly this: a
predefined role granting the statistics views and nothing else.

**Getting a superuser shell**, because this is the one database task
[CLUSTER_ACCESS.md](CLUSTER_ACCESS.md) §7 does not cover. That section's `ssh -L` forward connects you
as the **`events`** role, which cannot `CREATE ROLE`. For a superuser you skip the forward and work on
the node itself, where the distribution's peer entries still admit the `postgres` account.
`infra/modules/environment/cloud-init/postgres.sh` keeps them deliberately, "so `sudo -u postgres psql` keeps working for
operators":

```sh
# WireGuard first; 10.10.1.1 is only reachable through it. Staging co-locates PostgreSQL on the k3s
# node, so this is both hosts at once — production's database node has its own address.
ssh -i ~/.ssh/id_ed25519_hetzner ops@10.10.1.1
sudo -u postgres psql
```

**On production the database is a second machine with no inbound rules.** So it is reached through the k3s node. `-i` does not reach a jump host, and
CLUSTER_ACCESS.md §Two environments has the `~/.ssh/config` block that fixes it:

```sh
ssh -J ops@10.10.0.1 ops@10.0.1.21
sudo -u postgres psql
```

```sql
CREATE ROLE metrics WITH LOGIN PASSWORD '<generated, stored in the password manager>';
GRANT pg_monitor TO metrics;
-- No GRANT on the events schema. It is not supposed to read application data.
```

Then the connection string, as a single value. The whole DSN is the credential, so it is not
assembled from parts in a manifest. It goes into git as an encrypted file, and Flux applies it.

**`DATA_SOURCE_NAME` is a URI, so the password has to be percent-encoded.** A generated password containing `@`, `#`, `%` or `&` silently yields a DSN
that parses as something else. A generator satisfying OpenObserve's policy will happily produce all four. `@` starts the host, `#` starts a fragment, and
the exporter reports a connection failure that looks nothing like a quoting problem. The `PGENC` line encodes it.

Run this in a checkout on a branch. `sops` reads the manifest from the pipe, so no plaintext file is written:

```sh
printf 'metrics role password: '; read -rs PGPW; echo
PGENC="$(python3 -c 'import sys,urllib.parse; print(urllib.parse.quote(sys.stdin.readline().rstrip("\n"), safe=""))' <<<"$PGPW")"
ENV=staging DB=10.1.1.10        # production: ENV=production DB=10.0.1.21

kubectl create secret generic postgres-exporter -n observability --dry-run=client -o json \
  --from-literal=DATA_SOURCE_NAME="postgresql://metrics:${PGENC}@${DB}:5432/events?sslmode=require" \
  | sops -e --input-type json --output-type yaml --filename-override deploy/clusters/$ENV/secrets/postgres-exporter.yaml /dev/stdin \
  > deploy/clusters/$ENV/secrets/postgres-exporter.yaml

unset PGPW PGENC
```

Store the password in the Keychain item `event-junkie-<env>-metrics-password` too. Commit the file, and Flux applies it at merge.

**Production's address appears twice and both copies must agree**: in the DSN, and as an `ipBlock` in
`deploy/clusters/production/observability-netpol.yaml`. NetworkPolicy speaks CIDRs and cannot resolve a name. Get the DSN right and the policy wrong, and
the exporter starts and stays Ready. Its probe only asks whether `/metrics` answers, so the symptom is no database metrics at all.

**`10.1.1.10` is staging's `postgres_ip`**, the same address the application chart's `database.host`
carries. Staging co-locates PostgreSQL on the k3s node and still reaches it over the network.
Confirm it with `tofu -chdir=infra/environments/staging output postgres_ip` rather than trusting this
line. **Production's is different**, which is the whole reason it is a value and not a constant.

**`sslmode=require`** rather than the libpq default of `prefer`, which silently accepts plaintext if
the server declines TLS. On a private network that is a small risk and an even smaller cost to close.

### `openobserve-smtp` — the password OpenObserve sends alert mail with

The password of the `alerts@event-junkie.de` mailbox (#877). OpenObserve logs in to Hetzner's SMTP with it and sends every alert mail as `alerts@`. **One
key, the same value on both clusters**, because both send as the one mailbox. The password manager holds it under `Mailboxes/`, beside `hello@` and
`security@` ([CREDENTIALS.md](../CREDENTIALS.md) row 7a).

**Create it before the HelmRelease that reads it rolls out.** Each `openobserve.yaml` reads the key with a `secretKeyRef`. If the Secret is missing, the pod
does not start, and every in-cluster alert stops with it.

```sh
printf 'alerts@ password: '; read -rs P; echo
kubectl --context event-junkie-staging -n observability create secret generic openobserve-smtp --from-literal=ZO_SMTP_PASSWORD="$P"
kubectl --context event-junkie-production -n observability create secret generic openobserve-smtp --from-literal=ZO_SMTP_PASSWORD="$P"
unset P
```

**A rotation is three steps.** Change the password in konsoleH, patch both Secrets, and restart OpenObserve on both clusters. The process reads the value at
start. `deploy/alerts/apply.sh --check` cannot see a wrong password, because a rule evaluates without sending. Trip a rule, or send a test from the
destination in the UI.

### `openobserve-heartbeat` — the ping URL of the OpenObserve check

The ping URL of the healthchecks.io check `o2-<environment>` (#7929), a different one per cluster. `deploy/alerts/apply.sh` reads it and writes it into the
alert destination `heartbeat`. No pod reads the Secret. [HEALTHCHECKS.md](HEALTHCHECKS.md) says what the check proves.

Create the check first. Then store its URL in the Keychain and the password manager, and write the Secret:

```sh
security add-generic-password -U -a "$USER" -s event-junkie-staging-o2-heartbeat-url -w       # prompts for the URL
EJ_ONLY_SECRETS=observability/openobserve-heartbeat scripts/cluster-secrets.sh staging
deploy/alerts/apply.sh --env staging
```

Do the same for `production`. **Until the Keychain holds the item, a full `scripts/cluster-secrets.sh` run stops and applies nothing.**

**A rotation is the same three commands**, after you replace the check on healthchecks.io. `apply.sh` writes the new URL, and nothing restarts.

### `events-bff-db` — the BFF's own database login

The BFF faces the internet, so it does not use the `events` role (ADR-053). Its role `bff` reads the `events` schema. It writes `accounts`, where
visitor accounts and sessions live, and `counters`, the aggregate counts (#482). In `events` it may update one column, `event.featured_until`, for "Our pick" (#7025).
Migrations V193, V335 and V379 grant exactly that. **It fails if `bff` is missing**, because `events` cannot create roles, and then the
importer does not start. So the role comes first, on both clusters, **before the release that carries V193**.

On each database node, as in §postgres-exporter:

```sh
ssh -i ~/.ssh/id_ed25519_hetzner ops@10.10.1.1     # staging
ssh -J ops@10.10.0.1 ops@10.0.1.21                 # production
sudo -u postgres psql -d events
```

Create the role, then set its password interactively, which keeps it out of the shell history:

```sql
CREATE ROLE bff WITH LOGIN;
\password bff
```

Then the Secret, with the same key names as `events-db`. It goes into git as an encrypted file, as §postgres-exporter does. Run this once per cluster, in a
checkout on a branch:

```sh
ENV=staging                     # then ENV=production, with that cluster's password
printf "bff password ($ENV): "; read -rs P; echo
kubectl create secret generic events-bff-db -n event-junkie --dry-run=client -o json \
  --from-literal=username=bff --from-literal=password="$P" \
  | sops -e --input-type json --output-type yaml --filename-override deploy/clusters/$ENV/secrets/events-bff-db.yaml /dev/stdin \
  > deploy/clusters/$ENV/secrets/events-bff-db.yaml
unset P
```

Store the password in the Keychain item `event-junkie-<env>-bff-password` too. Commit the file, and Flux applies it at merge.

Last, set `bff.database.existingSecret: events-bff-db` in each cluster's `helm-release.yaml`. Both clusters set it. Without it the BFF uses the shared
login, which still works. Each cluster gets its own password, so a leak on one does not reach the other.

### `event-junkie-mail` — the login the BFF sends transactional mail with

The SMTP login for Scaleway Transactional Email (ADR-054, #3886). **`username` is the Scaleway project ID. `password` is the secret key of an IAM API key.**
Its application has one policy ([CREDENTIALS.md](../CREDENTIALS.md) row 29). The policy grants `TransactionalEmailEmailSmtpCreate` on the project
`event-junkie` only. The key can send over SMTP. It cannot read mail or change the domain. Each cluster gets its own key, so revoking one does not stop
the other.

**Optional, and nothing fails without it.** The chart sets the mail variables only when `mail.existingSecret` names this Secret. Without them the BFF builds
no sender and starts. Sign-in then cannot send its link, which is the only symptom.

```sh
printf 'Scaleway project ID: '; read -r U; printf 'TEM secret key (staging): '; read -rs P; echo
kubectl --context event-junkie-staging -n event-junkie create secret generic event-junkie-mail --from-literal=username="$U" --from-literal=password="$P"
printf 'TEM secret key (production): '; read -rs P; echo
kubectl --context event-junkie-production -n event-junkie create secret generic event-junkie-mail --from-literal=username="$U" --from-literal=password="$P"
unset U P
```

Then set `mail.existingSecret: event-junkie-mail` in each cluster's `helm-release.yaml`. **A rotation** is a new key in the console, a patched Secret and a
BFF restart, because the process reads the value at start. Delete the old key after the restart.

### `event-junkie-push` — the key pair the BFF signs Web Push with

The VAPID key pair of Web Push (ADR-055, #3894). The BFF signs every push with the private key, and a browser subscribes with the public one. The
Secret holds both, as `APP_PUSH_VAPID_PRIVATE_KEY` and `APP_PUSH_VAPID_PUBLIC_KEY`. The private key is [CREDENTIALS.md](../CREDENTIALS.md) row 30.

**Optional, and nothing fails without it.** The chart sets the two variables and opens egress to the push services only when `push.existingSecret`
names this Secret. Without it the BFF builds no sender, and the account page says notifications are not available.

**One pair per cluster, made once.** A subscription is bound to the public key, so a new pair ends every subscription on that cluster. The browsers
then show notifications as off, and each visitor must turn them on again. `scripts/vapid-keys.sh` prints the command with a fresh pair:

```sh
scripts/vapid-keys.sh staging       # prints a kubectl create secret command; run it
scripts/vapid-keys.sh production    # a second pair, not the first one again
```

Then set `push.existingSecret: event-junkie-push` in each cluster's `helm-release.yaml`. The key pair has no expiry. **Replace it only when the private key
leaks**: a new pair, a patched Secret and a BFF restart.

### `event-junkie-mail-quota` — the read-only key the BFF reads the mail count with

The read-only Scaleway key ([CREDENTIALS.md](../CREDENTIALS.md) #29a) and the project ID, as `api-key` and `project-id`. The BFF reads the month's mail
count with it every hour, for `ej-mail-quota-high` (#4017). It reads and sends nothing else.

**Production only.** Both clusters send from one Scaleway project, so one cluster reading the count is enough. The chart sets the two variables and opens
egress to the Scaleway API only when `mailQuota.existingSecret` names this Secret. Without it the BFF builds no reader, and the gauges stay at 0.

`scripts/cluster-secrets.sh production` creates it from the Keychain items `event-junkie-tem-read-key` and `event-junkie-scaleway-project-id`. **A
rotation** is a new key in the console, a new Keychain item, the script, and a BFF restart.

### Registering Signal — deferred, and not a Secret

**The Signal route is deferred** ([#1812](https://github.com/enorm-labs/event-junkie/issues/1812)). A prepaid-SIM registration failed. The route waits for
`signal-cli` to link to an account registered without a phone number, and the watch list is in #1812. The bridge on staging is deployed and unregistered.

`signal-cli`'s registration is **state on a PVC**, not a Kubernetes Secret. It behaves like a hand-made credential in every way that matters. Nothing in this
repository creates it, no deploy brings it, and **losing it stops alerting silently** (PLATFORM_SETUP §4.1, caveat 3). Write the procedure here when the route
is built, and prove it end to end before a rule depends on it.

**Encrypt `events-db`, leave the Hetzner token hand-made.** The token is staging-only, because production solves ACME by HTTP-01 and holds no Hetzner token at
all. It is a two-minute recreation, and it is the one credential where the rebuild-survival argument buys least and the exposure argument costs most.

The alternative, if you want no hand-made objects at all, is a **private** repository holding the Flux secrets, with a second `GitRepository` pointed at
it. That is a real option and a bigger change. It is not worth it for one staging DNS token.

## The procedure

Four steps, in this order, once per cluster.

### 1. Generate the age key

```sh
brew install sops age
mkdir -p ~/.config/sops/age
age-keygen -o ~/.config/sops/age/event-junkie.txt
# prints: Public key: age1....
```

**Back the private key up somewhere that is not this repository and not the cluster.** A password manager is the right place. The file is the entire recovery
story. With it, the repository restores every secret. Without it, the ciphertext in git is noise and every secret has to be regenerated by hand.

`age-keygen` writes the public key as a comment inside the same file, so back up the file rather than the two halves separately.

The public key (the `age1…` line) is safe to publish. It only encrypts.

### 2. `.sops.yaml` and the encrypted files

A `.sops.yaml` at the repository root names the public key as the sole recipient, and restricts encryption to secret values only:

```yaml
creation_rules:
  - path_regex: deploy/clusters/.*/secrets/.*\.yaml$
    encrypted_regex: ^(data|stringData)$
    age: age1...
```

`encrypted_regex` matters more than it looks. It leaves `metadata`, `kind` and `namespace` in plaintext, so a rendered manifest stays reviewable in a diff and
`flux schema validate` can read it. `validate-chart.yml` already relies on that, and says so in a comment.

Then each secret becomes a committed, encrypted file, and the hand-made `kubectl create secret` steps come out of §8.

### 3. Put the private key on each cluster

Flux decrypts with a key it holds in-cluster. This is the one step that must be repeated per cluster, and repeated again after a rebuild:

```sh
cat ~/.config/sops/age/event-junkie.txt |
  kubectl --context event-junkie-staging create secret generic sops-age \
    -n flux-system --from-file=age.agekey=/dev/stdin
```

The key name **must** be `age.agekey` — Flux looks for a `.agekey` suffix and ignores anything else, silently.

### 4. Wire Flux's decryption

The Flux `Kustomization` gains a `decryption` block. **It is added as a patch, not by editing `gotk-sync.yaml`**, which opens with `DO NOT EDIT` because
`flux bootstrap` regenerates it. The documented place is the bootstrap kustomization beside it:

```yaml
# deploy/clusters/staging/flux-system/kustomization.yaml
resources:
  - gotk-components.yaml
  - gotk-sync.yaml
patches:
  - patch: |
      - op: add
        path: /spec/decryption
        value:
          provider: sops
          secretRef:
            name: sops-age
    target:
      kind: Kustomization
      name: flux-system
```

`provider` is an enum whose only value is `sops`, and `secretRef.name` points at step 3's secret.

**Commit this file AFTER `flux bootstrap`, never before.** The tidier-looking order fails:

```
accumulating resources from 'gotk-sync.yaml': no such file or directory
```

`bootstrap` installs the controllers by running `kustomize build` over this directory, and it does that **before** it writes `gotk-sync.yaml`. So a
`kustomization.yaml` committed ahead of time names a file that cannot exist yet. **This ordering is a requirement, not an accident worth improving on.**

#### The deadlock this creates, and the one command that breaks it

Once `flux-system` is on the cluster-level resource list (above), Flux manages its own `Kustomization` — including this patch. That is the desired state and it
has an ugly corollary: **the patch is applied by the very sync that needs it.**

If the encrypted Secret and this patch arrive in the same reconcile on a cluster whose _live_ Kustomization has no `decryption` block, Flux applies neither. A
Kustomization is applied as a set. The encrypted Secret fails the set, and the patch that would fix it is in the set that just failed:

```
Ready=False  Secret/event-junkie/events-db is SOPS encrypted, configuring decryption
             is required for this secret to be reconciled
```

It cannot self-heal, and it looks exactly like the missing-`flux-system` bug above while having a different cause. Break it once, by hand, against the live
object:

```sh
kubectl --context event-junkie-production -n flux-system patch kustomization flux-system --type=json \
  -p '[{"op":"add","path":"/spec/decryption","value":{"provider":"sops","secretRef":{"name":"sops-age"}}}]'
```

From then on the committed patch reapplies it on every reconcile, and nothing needs doing again. You need this only when the encrypted Secret and the
`flux-system` entry land together.

**The clean ordering for a new cluster:** `sops-age` on the cluster → `flux bootstrap` → this patch committed → _then_ the encrypted Secret.
Doing the last two together is what deadlocks.

**A patch is only worth anything if something builds it.** A Flux `Kustomization` pointing at a directory with no `kustomization.yaml` walks it recursively and
picks up `flux-system/` for free. That is how a bootstrapped cluster manages Flux itself. An explicit `kustomization.yaml` at the cluster level **replaces**
that discovery with a literal list. **`flux-system` has to be on that list.** Leave it off and the patch renders correctly, commits, merges, and never reaches
the cluster. The sync then fails on an encrypted Secret it has no key for:

```
Ready=False  ReconciliationFailed: Secret/event-junkie/events-db is SOPS encrypted,
             configuring decryption is required for this secret to be reconciled
```

**Verify by looking at the live object, not the rendered one.** The two disagree for as long as the entry is missing:

```sh
kubectl --context event-junkie-staging -n flux-system get kustomization flux-system \
  -o jsonpath='{.spec.decryption}'          # expect: {"provider":"sops","secretRef":{"name":"sops-age"}}
```

## Verifying it

```sh
flux --context event-junkie-staging reconcile kustomization flux-system --with-source
kubectl --context event-junkie-staging -n event-junkie get secret events-db \
  -o jsonpath='{.metadata.managedFields[*].manager}'      # expect: kustomize-controller
```

**This can only be run once the encrypted file is on `main`.** Flux restores from the repository, so there is nothing to restore from until then. Applying over
the existing hand-made Secret transfers ownership without downtime. The value is identical, because it was encrypted from the live object.

**The manager field is the assertion that matters.** A secret that is still hand-made looks identical to a decrypted one from the outside: same name, same
keys, same value. The only thing that distinguishes "Flux restored this" from "this survived because nobody deleted it" is who owns it. Delete the hand-made
secret and let Flux put it back. That is the test, and the whole point of the exercise.

## Rotating

Rotating the **age key**: generate a new keypair and add it as a second recipient in `.sops.yaml`. Run `sops updatekeys` over each encrypted file, replace the
cluster secret, then drop the old recipient. Two recipients briefly, so nothing is undecryptable mid-flight.

Rotating a **secret's value** is the ordinary path — edit with `sops`, commit, let Flux apply it. For `events-bff-db` and `postgres-exporter`, change the role's password with `\password` first, then the file, then
the Keychain item. Note that the old ciphertext stays in git history forever,
which is the public-repository caveat above, restated: **rotation changes the future, not the past.**

### Rotating the OpenObserve root password

**The password lives in OpenObserve's own database, not in the Secret.** The Secret creates the root user at first boot only. A new value in the Secret does not
change the login of a running instance. So change the password in OpenObserve first, then copy it to the Keychain and the cluster. Do staging first.

**One command does all of it**, and stops at the first check that fails:

```sh
scripts/rotate-o2-root.sh staging --dry-run   # only the checks: the forward, and that the Keychain password logs in
scripts/rotate-o2-root.sh staging
```

It changes the password through the API, and continues only when the new password logs in and the old one does not. Then it writes the Keychain, runs
`scripts/cluster-secrets.sh`, and restarts OpenObserve. The collectors keep running, because they use their own token. It checks that they are the same
pods and Ready, that their logs show no `Unauthorized` since the restart, and that rows arrive. Last, it runs `deploy/alerts/apply.sh` and
`--diff` for the cluster, because the `record-only` alert destination stores the root header. If it stops after the change, it prints the commands that
finish the job. At the end it prints the line that copies the password to the password manager. The run takes about 3 minutes.

**The steps below are the same procedure by hand**, for when the script cannot run. It takes about 15 minutes per cluster.

**From step 3 to step 4, the `flux-system` header is stale.** Do not run an `apply.sh` script in that gap. The collectors are not affected.

1. Open the forward: `scripts/ej.sh up <env>`. OpenObserve is on port `5080` for staging and `25080` for production.

2. Generate the new password in a shell that stays open until step 3. The suffix gives the four character classes OpenObserve requires. It is in single
   quotes because zsh expands `!` in double quotes:

    ```sh
    NEW="$(openssl rand -base64 24 | tr -d '\n/+=')"'Aa1!'
    ```

3. Change the password through the API, and copy it to the Keychain. Set `PORT` and `ENV` first. A `200`, `200`, `401` result means the new password
   works and the old one does not:

    ```sh
    OLD="$(security find-generic-password -s "event-junkie-$ENV-o2-root-password" -w | tr -d '\n')"
    jq -n --arg o "$OLD" --arg n "$NEW" '{change_password: true, old_password: $o, new_password: $n}' |
      curl -s -o /dev/null -w 'change: %{http_code}\n' -u "hello@event-junkie.de:$OLD" \
        -X PUT -H 'Content-Type: application/json' --data @- \
        "http://localhost:$PORT/api/default/users/hello@event-junkie.de"
    curl -s -o /dev/null -w 'new: %{http_code}\n' -u "hello@event-junkie.de:$NEW" "http://localhost:$PORT/api/default/streams"
    curl -s -o /dev/null -w 'old: %{http_code}\n' -u "hello@event-junkie.de:$OLD" "http://localhost:$PORT/api/default/streams"
    security add-generic-password -U -a "$USER" -s "event-junkie-$ENV-o2-root-password" -w "$NEW"
    unset OLD NEW
    ```

    If `change` is not `200`, stop. The old password is still the valid one.

4. Write the two Secret copies and the header, then restart OpenObserve. A running pod keeps the old value:

    ```sh
    scripts/cluster-secrets.sh "$ENV" && scripts/cluster-secrets.sh "$ENV" --check
    kubectl --context "event-junkie-$ENV" -n observability rollout restart statefulset/openobserve-openobserve-standalone
    kubectl --context "event-junkie-$ENV" -n observability rollout status statefulset/openobserve-openobserve-standalone --timeout=5m
    ```

5. Check it. The collector logs show no `401` since the restart, and rows arrive again:

    ```sh
    kubectl --context "event-junkie-$ENV" -n observability logs statefulset/o2c-openobserve-collector-gateway-collector --since=10m | grep -c -i unauthorized
    scripts/o2-query.sh "$ENV" sql 'SELECT count(*) AS n, max(_timestamp) AS last FROM "default"' --hours 1
    ```

6. Apply the alerts again. The `record-only` destination stores the root header, and the restart does not change it. `--env` selects the cluster.
   The `--diff` line for `record-only (destination)` must say `in sync`:

    ```sh
    deploy/alerts/apply.sh --env "$ENV"
    deploy/alerts/apply.sh --env "$ENV" --diff
    ```

7. Copy the password to the password manager from the Keychain, not from the shell history:
   `security find-generic-password -s "event-junkie-$ENV-o2-root-password" -w | tr -d '\n' | pbcopy`.

**The password manager is not the source here.** `scripts/cluster-secrets.sh` reads the Keychain. If the two disagree, the Keychain is the one the cluster
uses. `scripts/cluster-secrets.sh <env> --check` shows whether the cluster still agrees with it.

## What this does not solve

- **A leaked private key exposes everything, retroactively.** That is the trade against Sealed Secrets, taken deliberately.
- **The node's own credentials are out of scope.** `/etc/wal-g/credentials.env`, `/etc/offsite/credentials.env` and the `events` role password on the PostgreSQL side are written by hand,
  because `user_data` is state. SOPS covers what the cluster holds, not what the machine holds.
- **It is not a secrets manager.** No dynamic credentials, no leases, no audit trail beyond `git log`. For one operator that is the right
  size. It stops being so the moment a second person should be able to deploy without being able to decrypt.
