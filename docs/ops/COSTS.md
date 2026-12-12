# What this costs to run

Every recurring charge, where the number comes from, and which ones are guesses. Figures are **gross** (19% German VAT included), because that is what the
invoice says.

**Measured from the Hetzner API rather than from the price list.** See §Re-deriving at the bottom, because a costs page nobody can check goes stale silently
and confidently.

## The short version

|                                                                   | Per month         | Per year    | Source                                |
| ----------------------------------------------------------------- | ----------------- | ----------- | ------------------------------------- |
| **Hetzner Cloud** — servers, backups, volumes, addresses          | **€33.21**        | €398.55     | Measured, the API                     |
| **Hetzner Webhosting S** + external domain — role mailboxes       | €2.67             | €31.99      | Invoice, 2026-10                      |
| **Postflex** — the imprint address                                | €3.33             | **€39.90**  | Contracted                            |
| healthchecks.io                                                   | €0.00 (free tier) | €0.00       | Free tier                             |
| Scaleway TEM — transactional mail                                 | €0.00 (free tier) | €0.00       | Free tier                             |
| Scaleway Object Storage — the off-provider backup copy (ADR-062)  | ~€0.05            | ~€0.60      | Price list                            |
| **Hetzner Object Storage** — logs, backups, images, state         | **€7.72**         | €92.68      | Invoice, 2026-10                      |
| Domains (`event-junkie.de`, `event-junkie.com`, `eventjunkie.de`) | €1.16             | **€13.95**  | Contracted                            |
| Anthropic API — translation, data check, Instagram drafts         | ~€1.70            | ~€20.40     | Measured for translation only (#1301) |
| **Known total**                                                   | **€49.84**        | **€598.07** |                                       |

**The `Source` column is the point of this page.** _Measured_ means re-derivable from the API by the script at the bottom. _Invoice_ means read off a Hetzner invoice, net plus 19%.
_Contracted_ means a price agreed when the thing was ordered. It is a fact, but one that lives on an order confirmation rather than in any system this
repository can query. Re-check it against an invoice once.

**The Anthropic row is a floor, not a ceiling.** About $2 a month is the measured translation spend (#1301), converted to euros. The data check and the
Instagram drafts use the same workspace and are not measured. The workspace limit of $20 a month ([ADR-041](../adr/ADR-041_AI_ASSISTED_DATA_QUALITY.md))
caps all three, so the worst month adds about €15 to the total.

**Postflex and the domains are billed annually and the monthly figures are derived**, which is why their year is bold. Postflex is also the only line here that
buys a legal capability rather than compute. It is a _ladungsfähige Anschrift_ for § 5 DDG, without which the site cannot lawfully be published at all
([LEGAL.md](../LEGAL.md) §8.3, [#273](https://github.com/enorm-labs/event-junkie/issues/273)). At €39.90 it is 7% of the annual bill and the cheapest go-live
blocker to clear — no engineering, no dependency, just an order.

## Hetzner Cloud, line by line

| Resource                                | Type          | Monthly    | Note                                                                                  |
| --------------------------------------- | ------------- | ---------- | ------------------------------------------------------------------------------------- |
| `staging-k3s`                           | `cx33`        | €10.10     | 4 vCPU / 8 GB. No backups — staging is the environment that gets destroyed on purpose |
| `production-k3s`                        | `cx33`        | €10.10     | 4 vCPU / 8 GB                                                                         |
| ↳ backups                               | 20%           | €2.02      | Hetzner's automated daily snapshots                                                   |
| `production-postgres`                   | `cx23`        | €6.53      | 2 vCPU / 4 GB, dedicated database node                                                |
| ↳ backups                               | 20%           | €1.31      |                                                                                       |
| `staging-pgdata`                        | Volume, 10 GB | €0.68      | `PGDATA`, so the database outlives the node (#460)                                    |
| `production-pgdata`                     | Volume, 10 GB | €0.68      |                                                                                       |
| Primary IPv4 × 3                        |               | €1.78      | €0.595 each. **IPv6 is free**, which is why every node has one                        |
| Networks, subnets, firewalls, DNS zones |               | €0.00      | Not billed                                                                            |
| **Total**                               |               | **€33.21** |                                                                                       |

**Two things worth noticing in that table.**

The **backup line is production-only and deliberate.** It is 20% of the server price for daily snapshots. The volume already survives a node
rebuild, and `wal-g` archives continuously to Object Storage. It is the third copy, not the first — [BACKUPS.md](BACKUPS.md) has the reasoning.

**Traffic is absent because it is included.** Every plan ships 20 TB, and traffic inside the `eu-central` network zone is free. That is why a node in `nbg1`
reaching a bucket in `fsn1` costs nothing, and why the buckets pin no server anywhere.

## What is not in the API, and therefore not measured here

**Object Storage is a separate subscription** and does not appear in `/v1/pricing`. The 2026-10 invoice bills it at €6.49 net a month, flat. That base price includes 1 TB of storage and 1 TB of traffic, and the month used 74 of the 720 included TB-hours. What it stores:

| Bucket                 | Objects    | Size         |
| ---------------------- | ---------- | ------------ |
| `event-junkie-o2`      | 94,791     | 689.4 MB     |
| `event-junkie-backups` | 114        | 46.6 MB      |
| `event-junkie-tfstate` | 3          | 0.0 MB       |
| **Total**              | **94,908** | **736.0 MB** |

Comfortably inside the included tier, so this is a flat line rather than a growing one — **for now**. The object count is the number to watch, not the size.
94,791 objects accumulated in about nine hours of observability, which is what #625 is about.

**Domains are at INWX, not Hetzner**, so they are invisible to everything else in this repository. Each of the three renews annually at €4.65.

**The mailboxes and the imprint address are contracts, not resources.** Neither appears in any API. Webhosting S is €1.90/month, plus €0.76 for
`event-junkie.de` as an external domain. That domain is registered at INWX, so Hetzner charges to host mail for it ([EMAIL.md](EMAIL.md) §2). Postflex is
€39.90/year, billed annually. The 2026-10 invoice confirms the webhosting at €1.60 and €0.64 net. Postflex
still comes from the order. Correct it the first time a real invoice disagrees, and do not quietly promote it to "measured".

**Transactional mail is billed per mail, by Scaleway** ([ADR-054](../adr/ADR-054_TRANSACTIONAL_MAIL_THROUGH_SCALEWAY_TEM.md)). The first 300 mails a month
are free. From 2027-01-01, each further 1,000 mails cost €0.40 net, up from €0.25. `scripts/tem-quota.sh` prints the month's count against both limits.

**The backup copy is billed per stored GB, by Scaleway** ([ADR-062](../adr/ADR-062_AN_ENCRYPTED_COPY_OF_THE_BACKUPS_LIVES_AT_SCALEWAY.md)). Standard
Multi-AZ in `fr-par` costs €0.01606 net per GB and month. Requests and uploads are free, and the first 75 GB of downloads a month are free. The copy holds
about 34 days of backups, so it is a little larger than the Hetzner backups: 2.5 GB on 2026-12-10. The row says _Price list_ until an invoice confirms it.

## What changes the number

| Change                      | Effect                                                                                                                                                                                   |
| --------------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| **Go-live**                 | **Nothing.** Publishing DNS costs €0. The full production stack is already running and billed — that is what standing it up dark means                                                   |
| Observability on production | Roughly staging's shape again — no new servers, but memory pressure on the k3s node is what would eventually force a bigger one                                                          |
| Returning to ARM            | **Costs more**, as of 2026-08-21: `cax21` + `cax11` is €19.61 against `cx33` + `cx23`'s €16.63                                                                                           |
| A rebuild or a cutover      | The old and the new servers both bill until the old ones go. The 2026-10 cutover ran two production pairs for three days: €55.63 that month, against €43.60 of Hetzner in a normal month |
| A second production node    | +€6.53 and up. Nothing needs one; #460's volume already decouples the database from the node                                                                                             |
| Mail past 300 a month       | €0.40 net per further 1,000 mails from 2027-01-01. About €2 at 5,000 a month, €18 at 45,000. The quota stops sending at 10,000                                                           |
| Object Storage past 1 TB    | The first line item that would grow on its own. #625's stream reduction is the lever                                                                                                     |

**The cheapest thing here is the thing most likely to be cut first, and it should not be.** Staging is €10.10 of €33.21, about a third, and it is where the
destroy/apply cycle, the rebuild drill and every risky change get proven. The production apply hit three separate faults that staging had already taught us how
to read.

## Re-deriving these numbers

Do not trust this page. Regenerate it. Hetzner Cloud comes from the API. Object Storage and the webhosting come from an invoice, and the domains, Postflex and the Anthropic spend from their own accounts:

```sh
cd infra && direnv exec . python3 - <<'PY'
import json, os, subprocess
T = os.environ["HCLOUD_TOKEN"]
def get(p):
    return json.loads(subprocess.run(
        ["curl", "-sS", "-H", "Authorization: Bearer " + T,
         "https://api.hetzner.cloud/v1/" + p], capture_output=True, text=True).stdout)

pricing = get("pricing")["pricing"]
types = {t["name"]: t for t in get("server_types?per_page=100")["server_types"]}
ipv4 = float(next(p["price_monthly"]["gross"]
                  for e in pricing["primary_ips"] if e["type"] == "ipv4"
                  for p in e["prices"] if p["location"] == "nbg1"))
gb = float(pricing["volume"]["price_per_gb_month"]["gross"])

total = 0.0
for s in get("servers")["servers"]:
    loc = s["datacenter"]["location"]["name"] if s.get("datacenter") else "nbg1"
    price = float(next(p["price_monthly"]["gross"]
                       for p in types[s["server_type"]["name"]]["prices"]
                       if p["location"] == loc))
    backup = price * float(pricing["server_backup"]["percentage"]) / 100 if s.get("backup_window") else 0.0
    total += price + backup
    print("%-24s %-6s EUR %6.2f%s" % (s["name"], s["server_type"]["name"], price,
                                      "  + %.2f backups" % backup if backup else ""))
for v in get("volumes")["volumes"]:
    total += gb * v["size"]
    print("%-24s %2dGB   EUR %6.2f" % (v["name"], v["size"], gb * v["size"]))
n4 = sum(1 for ip in get("primary_ips")["primary_ips"] if ip["type"] == "ipv4")
total += n4 * ipv4
print("%-24s x%-5d EUR %6.2f" % ("primary IPv4", n4, n4 * ipv4))
print("\nTOTAL EUR %.2f / month, EUR %.2f / year" % (total, total * 12))
PY
```

Bucket usage, which the pricing API does not cover:

```sh
cd infra
for b in event-junkie-tfstate event-junkie-o2 event-junkie-backups event-junkie-images; do
    direnv exec . sh -c "aws s3 ls s3://$b --recursive --summarize" | tail -2 | tr '\n' ' ' \
      | awk -v b="$b" '{printf "%-24s %8s objects  %10.1f MB\n", b, $3, $6/1048576}'
done
```

## Where the comparison lives

Why this platform rather than a PaaS is [ADR-012](../adr/ADR-012_CLOUD_PLATFORM.md), which priced the same workload at **€28.80/month per GB-of-RAM container**
on Scalingo and $25 on Render. The whole stack here — three nodes, two databases, backups, object storage — costs about what one managed container would.

The sizing arithmetic, and why Flux rather than ArgoCD is what keeps this on 8 GB nodes, is [PLATFORM_SETUP.md](PLATFORM_SETUP.md) §1.
