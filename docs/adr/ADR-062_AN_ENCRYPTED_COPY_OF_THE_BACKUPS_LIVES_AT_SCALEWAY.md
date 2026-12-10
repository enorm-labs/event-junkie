# ADR-062: An encrypted copy of the backups lives at Scaleway

## Status

**Accepted (2026-12-10). Every night the production PostgreSQL node copies its wal-g backups and the OpenTofu state to a Scaleway bucket in `fr-par`. The
copy is encrypted on the node, locked against deletion for 30 days, and deleted after 35.**

Decided in [#6298](https://github.com/enorm-labs/event-junkie/issues/6298), by the operator.

**Does not supersede anything.** [ADR-012](ADR-012_CLOUD_PLATFORM.md) chose Hetzner and keeps that decision. ADR-012 left the loss of the Hetzner account as
an accepted risk. This ADR removes that risk for the data, not for the running system. [ADR-054](ADR-054_TRANSACTIONAL_MAIL_THROUGH_SCALEWAY_TEM.md) made
Scaleway a processor. This ADR gives it a second purpose.

## Context

The nodes, the backups and the OpenTofu state are all in one Hetzner account. A lock or a closure of that account removes all three together. A restore at
another provider then has nothing to start from.

**This is not hypothetical.** In December 2026 Better Stack wrote that Hetzner locked some of their servers on a Friday evening as a "netscan". Support did
not restore them, and the company had no route past first-line support. Our traffic is too small to look like a scan. The single point of failure is the
account, whatever locks it.

**The constraints:**

- **An EU company in an EU region.** The copy holds the whole database, so a US provider is a third-country transfer.
- **No new processor if one fits.** Each processor needs an Art. 28 contract and a line in both notices.
- **A compromised node must not be able to delete the copy.** The node's Hetzner key already reaches every bucket of the project.
- **The provider must not be able to read the copy.** The Hetzner backups are not encrypted, which THREAT_MODEL B10 accepts for Hetzner only.
- **Secrets never enter OpenTofu state** ([infra/AGENTS.md](../../infra/AGENTS.md)).

## Decision

1. **Scaleway Object Storage, `fr-par`**, in a Scaleway project of its own. Scaleway is already a processor under its DPA. A Scaleway IAM rule applies to a whole project. A separate project therefore keeps the node's key away from the mail project.
2. **`rclone` on the production PostgreSQL node**, from `offsite.sh`, at 04:00 after the base backup. It copies `event-junkie-backups/production/` and
   `event-junkie-tfstate`. The node already holds the Hetzner key that reads both.
3. **`rclone crypt` encrypts file names and contents on the node.** The password is on the node and in the operator's password manager. Scaleway holds no
   key. Directory names stay plain, so the bucket rules can tell `backups/` from `tfstate/`.
4. **Object Lock in COMPLIANCE mode, 30 days**, on a versioned bucket. No key can delete a copied object in that time, the operator's included.
5. **The node's key can list, read and write, and cannot delete.** The lock already covers an overwrite. The key is made by hand, so its secret stays out
   of state.
6. **The backups expire after 35 days.** That is the ceiling the privacy notice already states for the Hetzner backups. The current OpenTofu state stays.
   Its replaced versions expire after 35 days.
7. **An hourly `offsite check`** pings healthchecks.io when the copy holds a base backup younger than 26 hours.
8. **Production only.** A `--full` re-seed rebuilds staging.

## Considered options

| Option                       | Why not                                                                            |
| ---------------------------- | ---------------------------------------------------------------------------------- |
| OVHcloud, IONOS, Exoscale    | Good EU providers, but each one is a fourth processor and a second DPA for no gain |
| Backblaze B2 EU, AWS S3      | US companies, so a third-country transfer for a copy of the whole database         |
| Cloudflare R2                | ADR-012 excludes Cloudflare                                                        |
| `age` instead of `crypt`     | Public-key encryption, but the node already holds the plain backups. More code     |
| The copy from GitHub Actions | It would need a Hetzner key that reads every bucket, stored as a repository secret |
| A bucket made by hand        | Object Lock must be on at creation. A declared bucket shows that in review         |

## Consequences

- **Scaleway stores the whole database, encrypted.** LEGAL.md §7.3a and both privacy notices say so.
- **A lost crypt password is a lost copy.** RESTORE_RUNBOOK.md says so first, and the restore drill proves the stored copy decrypts.
- **An erasure request does not reach the copy early.** The lock prevents it for 30 days, and the copy expires at 35. That is the route the notice already
  describes for the Hetzner backups.
- **The running system still depends on Hetzner.** A restore at another provider needs new infrastructure code. That is a separate decision.
- **The `bootstrap/` stack gets a second cloud provider** and the operator's direnv a Scaleway key.
- **Cost:** a few euros a month at most. The database volume is 10 GB.
