# Backups

What protects the database, what each layer actually survives, and how you know any of it is working.

**If something already went wrong, you want [RESTORE_RUNBOOK.md](RESTORE_RUNBOOK.md), not this.** This document is the design and the reasoning. That one is
the procedure, written for someone who is under pressure.

[ADR-012](../adr/ADR-012_CLOUD_PLATFORM.md) chose to own PostgreSQL rather than rent a managed one. It named this **the load-bearing mitigation of that trade,
and the single highest-risk item the decision creates**. Everything here exists because of that sentence.

## The short version

|                 |                                                                                                                             |
| --------------- | --------------------------------------------------------------------------------------------------------------------------- |
| **What**        | PostgreSQL only — WAL streamed continuously, plus a base backup nightly at 02:30                                            |
| **With**        | [`wal-g`](https://wal-g.readthedocs.io/PostgreSQL/) v3.0.10, installed by `infra/modules/environment/cloud-init/backups.sh` |
| **Where**       | `s3://event-junkie-backups/<environment>/`, Hetzner Object Storage, `fsn1`                                                  |
| **Copy**        | Production, nightly at 04:00, encrypted, to Scaleway `fr-par` — §3a                                                         |
| **Window**      | 30 days of point-in-time recovery                                                                                           |
| **RPO**         | ≤ 5 minutes (`archive_timeout = 300`), lower under load                                                                     |
| **RTO**         | ~12 s measured on a 40 MB cluster — see §9, and do not trust that number as it grows                                        |
| **Verified by** | `walg check`, hourly: a backup exists, is younger than 26 hours, and the volume is under 85%                                |
| **Rehearsed**   | 2026-09-09, staging, both full replay and PITR — [#862](https://github.com/enorm-labs/event-junkie/issues/862)              |

## 1. What is backed up, and what is not

**Backed up: the `events` database, and nothing else.** That is the deliberate scope. Everything else in this system is either declared in Git or reproducible
from it. A backup of something reproducible is a second source of truth to keep in sync.

**Not backed up, and none of it is an oversight:**

| Not backed up                         | Because                                                                                                                       | Recovered by                                 |
| ------------------------------------- | ----------------------------------------------------------------------------------------------------------------------------- | -------------------------------------------- |
| The k3s cluster                       | Declared in `infra/`, reconciled by Flux                                                                                      | Rebuild the node, re-bootstrap               |
| Flux's own state                      | It is a mirror of this repository                                                                                             | `flux bootstrap`                             |
| The `events-db` and `hetzner` Secrets | Hand-made, deliberately outside state ([#416](https://github.com/enorm-labs/event-junkie/issues/416) replaces them with SOPS) | Re-created by hand — CLUSTER_BOOTSTRAP.md §8 |
| `/etc/wal-g/credentials.env`          | Same reason, and see §5 — this one bites                                                                                      | Re-created by hand — §8b                     |
| The OpenTofu state bucket             | Versioned instead, 90-day non-current expiry. The off-provider copy (§3a) takes it too                                        | `infra/README.md`                            |
| Scraped source pages                  | Re-scrapable by definition; the importers exist to do exactly this                                                            | An import run                                |

**The last row is worth pausing on.** Losing the database is not losing the data permanently — the importers can rebuild most of it from the venues' own sites.
What it _does_ lose is everything derived and everything historical. Artist and venue identity resolution, the mappings, anything a source took down since,
and the record of what was true when. That is the loss backups are actually preventing, and it is not visible in a row count.

## 2. Three layers, and what each one survives

They fail differently, and none of them substitutes for another. This is the table to read before assuming you are covered.

| Failure                                                     | PGDATA volume                                 | `wal-g` → Object Storage      | Copy at Scaleway (§3a)        | Hetzner server snapshots       |
| ----------------------------------------------------------- | --------------------------------------------- | ----------------------------- | ----------------------------- | ------------------------------ |
| The node dies or is replaced                                | ✅ survives, adopted on next boot             | ✅                            | ✅                            | ✅                             |
| `DROP TABLE`, a bad migration, an importer bug that deletes | ❌ faithfully preserves the damage            | ✅ **point-in-time recovery** | ✅ up to the last nightly run | 🟡 to the last daily snapshot  |
| Filesystem or disk corruption                               | ❌                                            | ✅                            | ✅                            | 🟡 if the snapshot predates it |
| `tofu destroy` on the environment                           | ❌ `delete_protection` does not stop OpenTofu | ✅ off-server entirely        | ✅                            | ❌ taken with the server       |
| Loss of the Hetzner project or account                      | ❌                                            | ❌ same provider              | ✅ **this is its purpose**    | ❌                             |
| A stolen key deletes the backups                            | ❌                                            | ❌ any project key can        | ✅ locked for 30 days         | ❌                             |
| The whole OS, not just the database                         | ❌                                            | ❌ database only              | ❌ database only              | ✅ this is what they are for   |

**A volume is not a backup, and a backup is not a volume.** The volume ([#460](https://github.com/enorm-labs/event-junkie/issues/460)) means a node rebuild is
routine. It means nothing at all about a `DROP TABLE`.

**Server snapshots are on for production and off for staging, both deliberately.** `enable_backups = true` in
`infra/environments/production/main.tf`, and `false` in staging. Production is applied, so the column above describes what runs rather than what is intended.
Staging stays off because it is the environment whose whole job is to be destroyed and rebuilt.

**Only the copy at Scaleway survives losing the Hetzner account**, and only for production ([ADR-062](../adr/ADR-062_AN_ENCRYPTED_COPY_OF_THE_BACKUPS_LIVES_AT_SCALEWAY.md)).
It saves the data, not the running system: the infrastructure code is Hetzner's alone.

## 3. Where it goes

```
event-junkie-backups/          one bucket, fsn1, private
├── staging/                   ← BACKUP_PREFIX, derived from `environment` in cloudinit.tf
│   ├── basebackups_005/
│   └── wal_005/
└── production/
```

**One bucket, two environments, separated by prefix.** The Object Storage subscription is billed per account, so a second bucket buys nothing. The prefix is
derived in `cloudinit.tf` rather than typed anywhere, and that is load-bearing. Staging pointed at production's prefix would delete real backups on its next
retention sweep.

**No versioning on this bucket**, unlike `-tfstate`. Versioning would retain a copy of everything `wal-g` deletes, so the retention window would become
decorative and storage would grow without bound. The bucket gets a plain expiry rule instead (§4).

**S3 credentials are project-scoped, not bucket-scoped** — one key pair reaches the state bucket, the observability bucket and this one. Worth knowing before
assuming the backup bucket is isolated.

**The backups are compressed, not encrypted.** `backups.sh` sets no `WALG_LIBSODIUM_KEY` and no `WALG_PGP_KEY`. Whoever holds an S3 key of the project can
read every base backup and WAL segment. This is an accepted risk, and the [threat model](../security/THREAT_MODEL.md#accepted) records it. A copy of a backup or
a dump is not encrypted either.

## 3a. The off-provider copy

```
event-junkie-offsite/          Scaleway, fr-par, project event-junkie-offsite, Object Lock
├── backups/production/        ← event-junkie-backups/production/, names and contents encrypted
│   ├── basebackups_005/
│   └── wal_005/
└── tfstate/                   ← event-junkie-tfstate, the whole bucket
```

**`offsite.sh` installs it on the production PostgreSQL node** (`offsite_copy = true`). It pins rclone like wal-g, and `node-pin-reminder.yml` watches that pin like wal-g's (#6721). It writes `/etc/offsite/rclone.conf` and
two timers: `offsite-copy` at 04:00, after the base backup, and `offsite-check` hourly. `/usr/local/bin/offsite copy | check` is the dispatcher.

**A new rclone pin is installed in place, as wal-g's is.** `servers.tf` ignores `user_data`, so a merged bump does not reach the running node. After
the merge, with the tunnel up (`scripts/ej.sh up production`), run:

```sh
scripts/rclone-upgrade.sh production --dry-run   # installed against pinned, and bootstrap.env's lines; changes nothing
scripts/rclone-upgrade.sh production
```

The script reads the tag and both checksums from `variables.tf`. It checks the `.deb` against the pinned SHA-256 and installs it with `dpkg -i`. Then it
patches the three `RCLONE_` lines of `bootstrap.env` and reads them back. Last, it runs `offsite check`, which lists the copy with the new binary. The
script does not install while `offsite-copy` runs. §8 says why it patches `bootstrap.env` and does not run the boot script. The header of the script
gives the exit codes.

**Encrypted on the node, with `rclone crypt`.** The password lives in `/etc/offsite/credentials.env` and in the operator's password manager. **Without it
the copy is unreadable, to Scaleway and to us.** Directory names stay plain, so the bucket's rules can tell `backups/` from `tfstate/`.

**The node's Scaleway key can list, read and write, and cannot delete.** The bucket has a COMPLIANCE lock of 30 days, so an overwrite keeps the locked
version. No key shortens it, the operator's included. The key is made by hand (CLUSTER_BOOTSTRAP.md §8c) and never enters state.

**Retention:** a copied backup expires after 34 days and its version is gone a day later: 35, the ceiling the notice states. The current state copy stays. Its replaced versions expire after 35 days. All of it is in `infra/bootstrap/offsite.tf`.

**`offsite check`** passes when the copy holds a base-backup file younger than 26 hours. The copy keeps the source's time, so it proves both that wal-g made
a backup and that it arrived. It pings `offsite-production` on healthchecks.io.

**The restore from the copy alone** is RESTORE_RUNBOOK.md § Restoring from the off-provider copy.

## 4. Retention — 30 days, enforced twice

**30 days of point-in-time recovery**, decided 2026-08-18. Long enough that corruption noticed weeks later is still recoverable, and a defensible figure to put
in front of a data subject.

**This is a number the privacy notice has to state** ([#277](https://github.com/enorm-labs/event-junkie/issues/277)), which is why it is enforced in two places
rather than one:

1. **`wal-g delete before FIND_FULL <now − 30d> --confirm`**, in the nightly `walg-basebackup.service`. This is the mechanism that understands backup chains.
2. **A bucket lifecycle rule expiring objects at 35 days.** It is the backstop for whenever the node is down and the sweep does not run.

**The five-day gap is deliberate and must not be closed.** The lifecycle rule does not understand backup chains. Expiring at exactly 30 would let S3 remove a
WAL segment that a still-valid 30-day-old base backup depends on. The result is a chain that lists perfectly and cannot be restored. Give the sweep room to do the
job properly and let the rule catch only what it never reached.

**`FIND_FULL` is not optional either.** `wal-g delete before` without it will remove a base backup a later delta still needs, with the same symptom.

**Changing the number means changing the privacy notice.** Both, in the same breath.

## 5. The credential is not in the configuration, and that has a cost

`wal-g` needs an S3 access key. It would reach the node through `user_data`, which goes into OpenTofu state, and **nothing secret goes into state**. So the
split is:

- **The machine installs the mechanism** — `backups.sh` fetches the binary, writes `/etc/wal-g/wal-g.env`, turns on `archive_mode`, enables the timers.
- **The operator supplies the authority** — `/etc/wal-g/credentials.env`, mode 0640 `root:postgres`, written by hand at CLUSTER_BOOTSTRAP.md §8b.

**The cost is real and worth stating plainly.** A rebuilt node comes back with the timers running and no credential. wal-g is installed, `archive_mode` is on, and
every archive attempt fails. Nothing about the node looks wrong. It is the same shape as the `events` role's password, which already dies with a rebuild.

That is not mitigated by remembering. It is mitigated by §6.

## 6. How you know it is working

`walg-check.timer` runs `walg check` hourly. It deliberately does **not** ask "did the last job error" — it asserts three things and fails if any is false:

| Assertion                               | Catches                                                                                              |
| --------------------------------------- | ---------------------------------------------------------------------------------------------------- |
| A base backup exists                    | Never configured; credential missing; wrong prefix                                                   |
| The newest is younger than **26 hours** | Archiving stopped quietly; the nightly job stopped running                                           |
| `/var/lib/postgresql` is under **85%**  | A stalled `archive_command` filling `pg_wal` — on a 10 GB volume, that eventually stops the database |

Only if all three pass does it ping `$HEALTHCHECK_URL`. That conditionality is the whole point, and it matches the argument PLATFORM_SETUP.md §11 makes about
the site monitor. An unconditional heartbeat proves only that the heartbeat ran.

> **`HEALTHCHECK_URL` is set per environment**, and where it is not, `walg check` now says so on every hourly run rather than passing silently:
>
> ```
> warning: HEALTHCHECK_URL is unset in /etc/wal-g/credentials.env — this check passes into a void.
> ```
>
> That line is [#518](https://github.com/enorm-labs/event-junkie/issues/518)'s smallest and most useful part. A dead-man's switch that is not wired up reports
> exactly what a healthy one does, which is nothing. The two states are therefore indistinguishable from outside, and the mechanism can sit built and pointed
> at nothing indefinitely. **A node whose check prints that warning is not monitored**, however green its timers look. The setup, and the drill that proves the
> notification actually arrives, are [HEALTHCHECKS.md](HEALTHCHECKS.md).

Checking by hand:

```sh
ssh ops@<tunnel-address> 'sudo -u postgres /usr/local/bin/walg check'
# ok: newest 2026-08-18T09:58:28Z, disk 2%

ssh ops@<tunnel-address> "sudo -u postgres psql -x -c 'select archived_count, failed_count, last_failed_time, last_archived_wal from pg_stat_archiver'"
# A *rising* failed_count is the earliest warning there is. The number alone is not the signal.
```

> **`failed_count` is cumulative since `stats_reset`, so a non-zero reading is not a fault on its own.** Production reads 39, and all 39 landed in the 17
> minutes after the node was created. That is the credential gap [§5](#5-the-credential-is-not-in-the-configuration-and-that-has-a-cost) describes.
> `last_failed_time` is what separates that history from a live problem.

## 7. What it costs

|                          |                                                                                                                                                    |
| ------------------------ | -------------------------------------------------------------------------------------------------------------------------------------------------- |
| Object Storage           | €4.99/month base, 1 TB storage and 1 TB egress included — shared with `-tfstate` and `-o2`, so the marginal cost of backups is **zero** until 1 TB |
| Actual usage             | 12.2 MiB for staging on 2026-08-18: two base backups and 8 WAL segments, brotli-compressed                                                         |
| Hetzner server snapshots | 20% of server price, production only                                                                                                               |
| PGDATA volume            | ~€0.44/month, 10 GB                                                                                                                                |
| Scaleway copy            | Billed per GB stored, a few euros a month at most at this size. A locked version is billed until it expires                                        |

**Storage is not the constraint here and will not become one soon.** The constraint is the 10 GB volume, which is what `walg check`'s 85% assertion watches.
`pg_wal` filling up is a far more likely failure than the bucket filling up.

## 8. Keeping `wal-g` current

**A version pinned as a plain string belongs to no ecosystem.** Dependabot covers `gradle`, `npm`, `docker`, `github-actions` and `opentofu`. A tool version in
an OpenTofu variable default is none of those, so it rots silently. `k3s_version` next to it has the same shape. That was this repository's blind spot until
[#1068](https://github.com/enorm-labs/event-junkie/issues/1068).

The pin lives in `infra/modules/environment/variables.tf`:

```hcl
variable "walg_version"   { default = "<release tag>" }
variable "walg_checksums" { default = { amd64 = "<sha256>", arm64 = "<sha256>" } }
```

**What watches it: [`node-pin-reminder.yml`](../../.github/workflows/node-pin-reminder.yml).** Weekly, it opens an assigned issue when either pin falls behind
upstream. It opens no pull request, and [ADR-024](../adr/ADR-024_DEPENDENCY_UPDATE_BOUNDARY.md) § _Why the node pins get a reminder_ says why. Ask the same
question by hand at any time:

```sh
scripts/upstream-node-pins.sh
```

It prints both pins against upstream, exits 1 when either is behind, and computes the two replacement checksums.

**Two things make a `wal-g` bump different from every other pin in that table.**

**It carries checksums, so the bump is not a one-line edit.** Both architectures are pinned, because the node picks its own at boot, and both must be refreshed
together from the release's own `.sha256` files. Both nodes are x86 today:

```sh
V=v3.0.10
for a in amd64 aarch64; do
  printf '%-8s %s\n' "$a" "$(curl -fsSL "https://github.com/wal-g/wal-g/releases/download/$V/wal-g-pg-24.04-$a.tar.gz.sha256" | cut -d' ' -f1)"
done
```

The `aarch64` asset name maps to the `arm64` key in `walg_checksums`. The script picks by `dpkg --print-architecture`. Pinning the checksum in Terraform rather
than fetching it beside the tarball is the point. A checksum fetched from the host that served the file verifies only that the download completed.

**It changes `user_data`, which no apply delivers.** This is the one that matters. Bumping Trivy edits a workflow. Bumping `wal-g` changes what every node that
runs PostgreSQL boots with, production included. `servers.tf` ignores `user_data` (#4129). So the new version reaches a running node only through
`scripts/walg-upgrade.sh` or at its next rebuild. So:

- **Do not take it because it is available.** The reminder says a newer release exists, and that is all it says. Bump for a reason — a fix you need, an
  advisory — and install it with `scripts/walg-upgrade.sh` (below) or take a rebuild deliberately. Keep `docs/ops/CLUSTER_BOOTSTRAP.md` § _Rebuilding a
  node_ open while you do.
- **Or install ahead of the rebuild.** Bump the variable, install the new binary on the running node, and let the next natural rebuild find the work already
  done. _Installing ahead of the rebuild_ below is the procedure. Every plan warns `booted another user_data` after the bump, which is honest, because
  `user_data` genuinely differs.
- **Never let the pin drift from what is installed.** A node rebuilt six months later would silently downgrade to whatever the variable still says.

### Installing ahead of the rebuild

Both nodes took `v3.0.9` this way on 2026-09-04 ([#1091](https://github.com/enorm-labs/event-junkie/issues/1091)) and `v3.0.10` on 2026-11-24
([#5433](https://github.com/enorm-labs/event-junkie/issues/5433)). Bump `walg_version` and both `walg_checksums` first. Then, with the tunnel up, run:

```sh
scripts/walg-upgrade.sh staging --dry-run   # installed against pinned, and bootstrap.env's lines; changes nothing
scripts/walg-upgrade.sh staging
scripts/walg-upgrade.sh production
```

The script reads the tag and both checksums from `variables.tf`. It finds the node from `database.host` in the cluster's `helm-release.yaml`, as `db-dump.sh`
does. Staging's database is on its k3s node. Production's database is a separate node, and the script reaches it through the k3s node
(`-J ops@10.10.0.1`). On the node, the script does these steps:

1. It prints the installed version, the pinned version and the three `WALG_` lines of `/etc/event-junkie/bootstrap.env`.
2. It downloads the release asset for the node's architecture and checks it against the pinned SHA-256. On a mismatch, it stops before the install.
3. It installs the binary to `/usr/local/bin/wal-g`.
4. It patches the three `WALG_` lines in `bootstrap.env` and reads them back.
5. It writes one WAL record, switches the segment and waits for `archived_count` to rise.
6. It runs `sudo -u postgres walg check`.

When the binary is current, the script skips steps 2 and 3. When `bootstrap.env` is current, it skips step 4. So a second run only proves the archive
again. The header of the script gives the exit codes.

**The script does not run `/opt/event-junkie/backups.sh`.** That script ends with `systemctl restart postgresql@18-main`, because `archive_mode` needs a
restart rather than a reload. That is correct at boot and too much here. The binary is the only part that a version bump changes. The env file, the `walg`
dispatcher and the two systemd units are byte-identical at any version.

**The script also patches `bootstrap.env`.** The file holds the node's own copy of `WALG_VERSION`, rendered from `user_data` at boot. Installing
a binary does not change it. A stale copy makes the guard in `backups.sh` read a mismatch on the next run, and then it reinstalls the **old** version. `sed`
succeeds when no line matches, so the script reads the lines back and fails when they differ.

**The proof is that a segment archives, not that the version string changed.** A version string proves the download. Only a segment that goes through
`archive_command` proves the backup path, and a stale or broken binary breaks that path silently. **On an idle database `pg_switch_wal()` does nothing.** At a
segment boundary it returns an address like `0/B6000000`, because there is no WAL to switch. Production did exactly that, an hour after its last write. So the
script first calls `pg_logical_emit_message`, which writes a WAL record and changes no data. `failed_count` counts every failure since `stats_reset`. The script
prints `last_failed_time` and `stats_reset` beside it, so you can tell an old failure from a new one.

**The floor on staleness is lower than it looks.** `wal-g` is on the recovery path, not the request path. Nothing about a stale version shows up in monitoring,
and the moment you find out is the moment you are already restoring. Re-read this section when the quarterly drill comes round
([#519](https://github.com/enorm-labs/event-junkie/issues/519)). That is the natural cadence for it.

## 9. The drill

**A backup nobody ever restored is a belief about a backup.** The procedure is [RESTORE_RUNBOOK.md](RESTORE_RUNBOOK.md). Running it against a scratch cluster
on a schedule is what keeps it true.

**Owner: @enorm. Quarterly**, and additionally whenever `backups.sh`, `postgres.sh`, `offsite.sh` or the PostgreSQL major version changes. There are two
drills: the Hetzner bucket (RESTORE_RUNBOOK.md §4 and §5) and the copy at Scaleway (§9). The quarterly issue asks for both.

**What nags you: [`.github/workflows/restore-drill-reminder.yml`](../../.github/workflows/restore-drill-reminder.yml)** ([#519](https://github.com/enorm-labs/event-junkie/issues/519)).
It opens the drill as an assigned issue on the first of January, April, July and October. It opens one again on any push to `main` that touches `backups.sh`,
`postgres.sh` or `offsite.sh`. A change to one of them means the last run proved a version that no longer runs. A change to `offsite.sh` asks for the §9 drill
only, and a change to the other two asks for §4 and §5 only. A skipped quarter is therefore an open issue on the board rather
than nothing at all. That is why it is an issue and not a calendar entry. It is idempotent. A dispatch, a re-run and a late schedule all converge on
one issue, and a _closed_ one is never reopened.

**One gap, still open: the issue does not reliably reach the project board.** `GITHUB_TOKEN` cannot write to an organisation project, so this workflow cannot
place the card itself. The board's `Auto-add to project` workflow is meant to cover that. It is enabled, and it still misses issues. Six of 151
open issues sat off the board when #1092 measured it. Two of the six are this workflow's own, #561 and #862. Enabling the setting was recorded here as the
fix, and that was wrong.

**So check the card after a run.** The fallback is one command:

```sh
scripts/issue-board.sh status <n> Ready
```

[#1092](https://github.com/enorm-labs/event-junkie/issues/1092) carries the gap, including whether anything can be done about it from this side.

**The PostgreSQL major version is the one trigger that stays a note rather than a gate.** It lives in `var.postgres_version`, in a variables file that moves for
a dozen unrelated reasons. A path filter there would open a drill issue on every unrelated edit, and teach everyone to close them unread.

**[`scripts/restore-drill.sh`](../../scripts/restore-drill.sh) is the run.** It follows RESTORE_RUNBOOK.md §4, §5 and §7 in order, asserts what each phase
claims, and prints the timings this section records. The runbook stays the procedure a human reads during an incident. The script is the rehearsal of it. It
refuses to run anywhere but staging without `--force`. §5 needs a destructive statement against a live database, which is the reason for that door.

**[`scripts/offsite-drill.sh`](../../scripts/offsite-drill.sh) is the run for the copy.** It runs on the operator's Mac and calls `restore-drill.sh --offsite` on
staging. That mode reads only Scaleway and the crypt password, writes nothing to a live database, and removes everything it installed or downloaded.

**Each run records its timings in its own issue first**, in the table the workflow puts there, and then overwrites the table below. That ordering matters: the
numbers exist somewhere durable before anyone has to remember to update a document.

### Recorded runs

**2026-12-07 — staging — passed, both halves.** Run for [#5878](https://github.com/enorm-labs/event-junkie/issues/5878), after
[`3e7d852`](https://github.com/enorm-labs/event-junkie/commit/3e7d85285918) changed `backups.sh` and `restore-drill.sh`. The same run is the 2026 Q4
drill, [#2263](https://github.com/enorm-labs/event-junkie/issues/2263).

A base backup was restored from the bucket alone into a scratch cluster and replayed forward. 15,485 events, 13,331 artists and 332 venues came back exactly.
**The restored copy included a marker row written 18 seconds after the base backup started.** That marker proves WAL archiving, not only a file copy.
Then the drill dropped `public.restore_drill` on the live database. PITR recovered the table to a timestamp before the drop. The log said `recovery stopping
before commit of transaction 1337623`. The live database stayed without the table. The live counts were the same before and after the run.

**The archiver shows 4 failures, and none of them is recent.** The last failed segment is still `000000010000001900000053`. The archiver counts 17,600
archived segments, up to `000000010000004400000077`, which the drill itself forced.

| Step                               | Time                           |
| ---------------------------------- | ------------------------------ |
| Base backup                        | 18 s                           |
| `backup-fetch`                     | 12 s                           |
| Replay and promote                 | 1 s                            |
| **Restore to serving, end to end** | **≈ 13 s** on a 217 MB cluster |

**The run found no error in the runbook.**

**2026-12-10 — staging — the copy at Scaleway, passed.** `scripts/offsite-drill.sh`, run for [#6302](https://github.com/enorm-labs/event-junkie/issues/6302).
It read only Scaleway and the crypt password, through a key that the run created and deleted. 16,377 events, 14,190 artists and 332 venues came back. **The
copy held 94 imports from after the 02:48 base backup**, and its newest write was 18:02, when the copy job started. That proves WAL replay from the copy. The
OpenTofu state came back too, 3 files. The run left no file, package or key behind.

| Step                               | Time                             |
| ---------------------------------- | -------------------------------- |
| Download and decrypt (2.2 GB)      | 104 s                            |
| `backup-fetch`                     | 11 s                             |
| Replay and promote                 | 19 s                             |
| **Restore to serving, end to end** | **≈ 134 s** on a 234 MB database |

**None of this extrapolates linearly, and an RTO measured on a smaller database is not an RTO.** Re-measure every run and overwrite the table above. The recorded figure then always
reflects the database's current size, rather than the day it was first small.

## 10. Known gaps, named rather than hidden

- **No alerting yet.** §6 — [#518](https://github.com/enorm-labs/event-junkie/issues/518).
- **The drill recurs, and the count is two.** §9 — the reminder workflow exists and is idempotent. What it cannot prove is that a quarter's issue gets
  worked rather than closed. That is what the open-issue-on-the-board visibility is for.
- **Production runs all of this.** `walg check` passes on its database node. Base backups run nightly on the timer. The dead-man's switch points at a
  URL that fired in a drill.
- **The cloud-init delivery path is proven, on production.** The node booted with `backups.sh` in `user_data` and takes nightly backups nobody installed.
  Staging's copy reached the node by hand, so production is the proof.
- **Nobody ever performed a full in-place restore**, only restores into a scratch cluster. RESTORE_RUNBOOK.md §6 says so at the point where it matters.
- **The off-provider copy covers production only, and saves the data, not the system.** §2, §3a.

---

**See also** — [RESTORE_RUNBOOK.md](RESTORE_RUNBOOK.md) · [CLUSTER_BOOTSTRAP.md](CLUSTER_BOOTSTRAP.md) §8b ·
[ADR-012](../adr/ADR-012_CLOUD_PLATFORM.md) · [infra/AGENTS.md](../../infra/AGENTS.md) § Backups ·
[wal-g PostgreSQL documentation](https://wal-g.readthedocs.io/PostgreSQL/) — every `wal-g` command and variable used here
