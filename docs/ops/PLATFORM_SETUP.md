# Platform Setup — Hetzner + k3s

Both environments are **running**. Staging is reachable only through its WireGuard tunnel. Production is installed and reconciling but **dark**: the domain
resolves nowhere until `publish_dns` is flipped at go-live.

This is the reference for what the platform _is_: the inventory, the access paths, the deploy path, and the reasoning behind each. Standing one up is
[CLUSTER_BOOTSTRAP.md](CLUSTER_BOOTSTRAP.md). Using one day to day is [CLUSTER_ACCESS.md](CLUSTER_ACCESS.md) and [DAILY_COMMANDS.md](DAILY_COMMANDS.md). What
happens on every commit is [RELEASING.md](RELEASING.md).

**The decisions it rests on:**

- [ADR-012](../adr/ADR-012_CLOUD_PLATFORM.md) — Hetzner + k3s, no Cloudflare
- [ADR-016](../adr/ADR-016_GITOPS_DELIVERY.md) — pull-based delivery with Flux
- [ADR-015](../adr/ADR-015_OBSERVABILITY_STACK.md) — observability, OpenObserve
- [ADR-014](../adr/ADR-014_RENDERING_STRATEGY.md) — the SEO sidecar
- [ADR-008](../adr/ADR-008_IMPORT_JOB_SCHEDULING.md) — the importer is always-on and single-instance

## The short version

|                    |                                                                                                                     |
| ------------------ | ------------------------------------------------------------------------------------------------------------------- |
| **Staging**        | One `CX33` (4 x86 vCPU / 8 GB / 80 GB). k3s, PostgreSQL and all workloads on the one node                           |
| **Production**     | `CX33` k3s node + `CX23` PostgreSQL node (2 vCPU / 4 GB / 40 GB, no public IPv4), one private network               |
| **Both**           | 10 GB volume for `PGDATA` · Primary IPv4 + IPv6 · Hetzner firewall · daily Hetzner backups on production            |
| **Storage**        | One Object Storage subscription, a bucket per purpose: `…-tfstate`, `…-o2`, `…-backups`, `…-images`, `…-images-own` |
| **In the cluster** | Traefik (k3s), cert-manager, Flux, OpenObserve + OTel collector, and the three application pods                     |
| **Public ports**   | `80`, `443`, and `51820/udp` for WireGuard. `22` and `6443` answer through the tunnel only                          |
| **Deploys**        | Pull-based. CI builds and pushes to GHCR; Flux notices and reconciles. No cluster credential exists in GitHub       |
| **Alerts**         | OpenObserve → e-mail, plus healthchecks.io as a dead-man's switch **outside** the cluster                           |
| **Cost**           | ~€31–33/month, both environments — [COSTS.md](COSTS.md) has the line items                                          |

Everything here is declared in [`infra/`](../../infra) and [`deploy/`](../../deploy) and applied by OpenTofu and Flux. Three things are deliberately hand-made:
the Object Storage state bucket, the GHCR package visibility flip, and the secrets in [SECRETS.md](SECRETS.md).

---

## 1. What runs where

### 1.1 What is reachable from where

The boundaries are the point of this diagram. Almost everything is unreachable from the internet, and the exceptions are deliberate and few.

```mermaid
flowchart TB
    subgraph net["Public internet"]
        vis["Visitors"]
        dev["Laptop / phone<br/>any network, changing IP"]
    end

    subgraph hz["Hetzner Cloud · one project · eu-central"]
        subgraph n1["CX33 — k3s node · public IPv4 + IPv6"]
            f1{{"Firewall<br/>80, 443 → world<br/>51820/udp → world<br/>22, 6443 → tunnel only"}}
            wg(["WireGuard<br/>host service, not a pod"])
            k3s["k3s<br/>Traefik · cert-manager · Flux<br/>OpenObserve<br/>+ the app workloads"]
        end
        subgraph n2["CX23 — PostgreSQL node · IPv6 only, no public IPv4"]
            f2{{"Firewall<br/>no public ingress<br/>5432 ← private network only"}}
            pg[("PostgreSQL 18")]
        end
        pn(["Private network<br/>10.0.0.0/16"])
        os[("Object Storage · S3 · 1 TB<br/>tfstate · o2 · backups<br/>images · images-own")]
    end

    subgraph ext["External, outbound only"]
        ghcr["GHCR<br/>images + chart"]
        le["Let's Encrypt"]
        hc["healthchecks.io"]
        sm["Hetzner SMTP<br/>alerts@"]
        tem["Scaleway TEM<br/>sign-in mail · mail count"]
        wp["Browser push services<br/>Google · Mozilla · Apple · Microsoft"]
        scw[("Scaleway Object Storage · fr-par<br/>encrypted off-site copy")]
    end

    subgraph src["Data sources, outbound only"]
        venues["Venue and ticket sites"]
        mb["MusicBrainz"]
        dc["Discogs"]
        wm["Wikidata · Wikimedia Commons<br/>Wikipedia"]
        ant["Anthropic API"]
        meta["Meta Graph API<br/>Instagram CDN"]
        vbb["VBB GTFS feed"]
        dwd["DWD open data<br/>weather"]
    end

    vis -->|"80 / 443"| f1
    dev -->|"51820/udp"| f1
    f1 --> wg
    f1 --> k3s
    wg -.->|"22, 6443"| k3s
    k3s --- pn
    pn --- f2
    f2 --> pg
    k3s -->|"logs, metrics, images"| os
    pg -->|"wal-g WAL + base"| os
    pg -->|"rclone, nightly, production"| scw
    k3s -->|"pull"| ghcr
    k3s -->|"ACME"| le
    k3s -->|"conditional heartbeat"| hc
    k3s -->|"alerts, 587"| sm
    k3s -->|"BFF mail, 587"| tem
    k3s -->|"BFF mail count, 443, production"| tem
    k3s -->|"BFF push, 443"| wp
    k3s -->|"importer scrape, 443"| venues
    k3s -->|"importer + BFF, 443"| mb
    k3s -->|"importer, 443"| dc
    k3s -->|"importer, 443"| wm
    k3s -->|"importer, 443, production"| ant
    k3s -->|"importer, 443, production"| meta
    k3s -->|"importer, 443, quarterly"| vbb
    k3s -->|"BFF, 443"| dwd
```

**The data sources are the calls the application makes.** The BFF asks MusicBrainz only for the artist search of a watch. The importer calls Anthropic
for translation, classification and flyers, and Meta for Instagram drafts. Both of those are on in production only. The importer
reads the VBB stops once a quarter (#2724). The BFF reads the weather forecast from DWD (ADR-057). [LEGAL.md §7](../LEGAL.md) states what
each call sends.

**Staging is the same picture with both nodes collapsed into one.** It has no public `A` record and no public 80/443 at all — see §6.

**Note which arrows do not exist.** Nothing reaches the PostgreSQL node from the internet, in either direction, at any port. Nothing reaches `6443` or `22`
without the tunnel. And no arrow points _into_ the cluster from GitHub — that is §1.3.

**There is no NAT gateway, deliberately.** The PostgreSQL node reaches the internet over **IPv6** for package updates and, on production, for the nightly encrypted copy to Scaleway
([ADR-062](../adr/ADR-062_AN_ENCRYPTED_COPY_OF_THE_BACKUPS_LIVES_AT_SCALEWAY.md)). If IPv6-only egress ever
turns out to be insufficient, the fallback is one
[`hcloud_network_route`](https://registry.terraform.io/providers/hetznercloud/hcloud/latest/docs/resources/network_route) with `destination = "0.0.0.0/0"`,
pointing at the k3s node. It needs a `MASQUERADE` rule there. Nothing is configured on the database node at all, and no separate NAT server is needed. Hetzner's
[NAT gateway tutorial](https://community.hetzner.com/tutorials/private-network-nat-lb-hetzner-opentofu/) is the recipe, with `infra/AGENTS.md`'s caveats about
what not to copy from it. The coupling that buys: if the k3s node is down, the database node loses `apt`. Acceptable, because nothing in the request path
depends on it.

### 1.2 The access paths — how a request actually gets served

```mermaid
flowchart LR
    subgraph public["Public — anyone"]
        v["Visitor"]
        dns["Public DNS<br/>event-junkie.de<br/>A → node"]
        v --> dns
    end

    tr["Traefik :443<br/>TLS terminates here<br/>concurrency limit + security headers"]
    dns --> tr

    tr -->|"/"| web["events-frontend<br/>nginx serving dist/"]
    tr -->|"/api/**"| bff["events-bff"]
    tr -->|"detail routes"| seo["SEO sidecar<br/>rewrites head"]
    seo --> web
    bff --> db[("PostgreSQL 18<br/>over the private network")]

    imp["events-importer<br/>replicas: 1, Recreate"]
    imp --> db
    imp -.->|"scrapes, outbound"| venues["Venue websites"]

    subgraph tunnel["No Ingress route exists — WireGuard only"]
        adminapi["importer admin API<br/>ClusterIP, no Ingress"]
        adminui["admin frontend<br/>not deployed at launch"]
        stg["staging.event-junkie.de<br/>no public DNS record at all"]
        api6443["k8s API :6443"]
        ssh["SSH :22"]
    end

    wgc["WireGuard client<br/>laptop or phone"] --> tunnel
```

**Same origin is the whole trick.** `/` and `/api` are served by one ingress on one hostname. So there is no CORS configuration anywhere, and session
cookies will be first-party when authentication lands. That property is why the frontend is a container rather than a CDN-hosted static site — ADR-012 §Frontend
hosting.

**The importer is not in the request path at all.** It is a scheduler that talks outbound to venue sites and inbound to the database. No visitor request ever
reaches it. Its admin API is a `ClusterIP` service with no `Ingress` object — not merely firewalled, but never routed.

### 1.3 The deploy path — pull, never push

```mermaid
flowchart LR
    dev["Developer"] -->|"PR → merge"| gh["GitHub<br/>main"]
    gh --> ci["Actions<br/>build · test · scan"]
    ci -->|"push image + chart"| ghcr[("GHCR")]

    subgraph cluster["Inside the cluster"]
        flux["Flux<br/>OCIRepository + HelmRelease"]
        rel["Workloads"]
        test{{"Helm test hooks"}}
    end

    ghcr -.->|"Flux polls"| flux
    gh -.->|"Flux polls"| flux
    flux --> rel
    rel --> test
    test -->|"fail"| rb["Automatic rollback"]
    flux -->|"repository_dispatch"| gha["Actions: deployment-status.yml, flux-source-failure.yml"]
    gha -->|"Deployments API"| gh
```

**Every arrow crossing into the cluster is dashed, and they all start inside it.** That is the entire security argument for Flux: CI holds no cluster
credential, because there is nothing for it to hold. A repository compromise does not imply a cluster compromise.

It is also why the smoke tests are Helm test hooks rather than a job in Actions. CI cannot reach staging or production, by design, so verification has to run
where the workloads do.

### 1.4 The workloads

This is what the chart itself creates, inside one namespace. §1.2 above is the request path. This is the object graph that serves it.

```mermaid
flowchart TB
    tr["Traefik<br/>IngressClass: traefik"]

    subgraph ns["Namespace: event-junkie — everything the chart creates"]
        ing["Ingress/event-junkie<br/>one host, TLS from cert-manager"]
        mw{{"Middlewares<br/>https-redirect · security-headers<br/>rate-limit · in-flight-req · noindex"}}

        svcF["Service/…-frontend"]
        svcB["Service/…-bff"]
        svcI["Service/…-importer<br/>no Ingress route exists"]

        depF["Deployment/…-frontend<br/>nginx + SEO injector sidecar"]
        depB["Deployment/…-bff"]
        depI["Deployment/…-importer<br/>replicas 1 · Recreate · imgproxy sidecar"]

        cm[["ConfigMap/…<br/>ConfigMap/…-seo"]]
        sec[["Secret/events-db<br/>hand-made, not in the chart"]]
        netpol{{"NetworkPolicies<br/>default-deny, then one rule per allowed path"}}
    end

    pg[("PostgreSQL 18<br/>other node, private network")]
    venues["Venue websites"]
    obj[("Object Storage<br/>venue images")]

    tr --> ing
    ing --> mw
    mw -->|"/"| svcF
    mw -->|"/api"| svcB
    svcF --> depF
    svcB --> depB
    svcI --> depI

    cm -.-> depF
    cm -.-> depB
    cm -.-> depI
    sec -.-> depB
    sec -.-> depI

    depF -->|"/api"| svcB
    depB --> pg
    depI --> pg
    depI -->|"scrapes"| venues
    depB --> obj
```

**Every workload is reachable only along an arrow a NetworkPolicy names.** The default policy denies all traffic in the namespace. Each other policy opens one
path. `docs/architecture/*.inventory.txt` lists each policy and the pods it selects, per environment, and CI fails when that list stops matching the chart —
[ADR-034](../adr/ADR-034_ARCHITECTURE_DIAGRAMS.md).

| Workload          | Shape                    | Replicas      | Notes                                                      |
| ----------------- | ------------------------ | ------------- | ---------------------------------------------------------- |
| `events-importer` | JVM, always-on scheduler | **exactly 1** | ADR-008. `strategy: Recreate`, never rolling               |
| `events-bff`      | JVM, stateless HTTP      | 1–N           | The only genuinely scalable thing here                     |
| `events-frontend` | nginx serving `dist/`    | 1–N           | Same origin as the API — ADR-012 §Frontend hosting         |
| admin frontend    | nginx                    | 1             | **Not built.** Must not be publicly routed — §8            |
| SEO sidecar       | head rewriting           | 1             | **Built (#287), enabled by default** — ADR-014, in-cluster |

| Thing           | Choice                                          |
| --------------- | ----------------------------------------------- |
| Ingress + TLS   | **Traefik** (ships with k3s) + **cert-manager** |
| Load balancer   | **None.** k3s ServiceLB binds to the node IP    |
| Registry        | **GHCR**, not Docker Hub — §2                   |
| GitOps / deploy | **Flux**; CI builds and pushes only — §3        |
| Observability   | **OpenObserve** — ADR-015, §4                   |
| Database        | PostgreSQL 18 on its own VM — ADR-012           |
| Backups         | `wal-g` → Object Storage, 30-day PITR           |
| Secrets         | **SOPS + age** — [SECRETS.md](SECRETS.md)       |

**Not ordered, and why:**

- Load Balancer — k3s ServiceLB binds to the node IP on one node
- Floating IPs — for failover between servers, which does not apply
- Storage Box and Storage Share — Object Storage covers all three storage needs
- OpenSearch, Superset and a local LLM — §10

### 1.5 Sizing and headroom

Realistic resident memory, measured in "what it actually uses", not "what the docs say it can survive on":

| Component                                        | RAM         | Note                                    |
| ------------------------------------------------ | ----------- | --------------------------------------- |
| k3s server + CoreDNS, metrics-server, local-path | ~800 MB     | The floor                               |
| Traefik (bundled with k3s)                       | ~100 MB     |                                         |
| cert-manager                                     | ~150 MB     | §6                                      |
| `events-bff` (JVM)                               | ~900 MB     | 379 MB heap, metaspace, native, #6979   |
| `events-importer` (JVM)                          | ~900 MB     |                                         |
| `events-frontend` (nginx)                        | ~32 MB      |                                         |
| admin frontend (nginx)                           | ~32 MB      | Not built yet                           |
| SEO sidecar (ADR-014)                            | ~100 MB     | Built (#287)                            |
| Flux                                             | ~300 MB     | A quarter of ArgoCD, and it is required |
| Observability (OpenObserve + collector)          | ~938 MB     | Measured, §4 — SigNoz would be ~5 GB    |
| **Total**                                        | **~4.5 GB** | Plus OS ≈ **5.0 GB**                    |

On an 8 GB node that leaves **~3.0 GB**. The worst spike is a deploy running a second JVM alongside the one it is replacing, about 900 MB. The floor under
pressure is still ~2.1 GB free. Under load the BFF's HPA adds a third replica, up to 1 GB more ([#1774](https://github.com/enorm-labs/event-junkie/issues/1774)).
A deploy during that scale-up leaves about 1.1 GB.

**The margin is thinner than it looks, and something already hit it.** Staging ran a 2-core / 4 GB `CPX22`, and a global OOM killed OpenObserve while load
reached 99 on two cores ([#271](https://github.com/enorm-labs/event-junkie/issues/271)). 8 GB is the floor for this stack, not a comfort.

**The upgrade path is a single step:** `CX43` (8 vCPU / 16 GB) if OpenObserve outgrows ADR-015's footprint test, or if Grafana joins it. Nothing else in the
design changes. `cx43` is supported in `eu-central` but frequently out of stock. `infra/check-capacity.sh --probe` is the only way to find out, because
Hetzner's advertised availability both lists types it will not sell and omits types it will (§11).

**Keep the two production nodes in one _location_.** Every query crosses that link and inter-location latency lands on every request. The network _zone_ is a
different thing: Hetzner charges nothing for traffic within `eu-central`, so the buckets pin the servers nowhere.

### 1.6 The volume — durability, not capacity

`PGDATA` is on a 10 GB volume mounted at `/var/lib/postgresql`, one per environment. **Capacity was never the problem. The node being replaced was**
([#460](https://github.com/enorm-labs/event-junkie/issues/460)).

A rebuild replaces the node: `tofu apply -replace`, a `server_type` change across architectures, or the destroy/apply cycle. An edit under
`infra/modules/environment/cloud-init/` does not, because `servers.tf` ignores `user_data` (#4129). Each is correct behaviour for a node meant to be disposable, and the volume is what keeps the database out of it.

**Hetzner recommends against this shape, and we do it anyway.**
[Which storage is right for me](https://docs.hetzner.com/storage/general/which-storage-is-right-for-me/) marks _storing my
database_ as not recommended for every product it compares, volumes included. A footnote gives the reason: latency, and
file system and caching guarantees that network storage does not make. It names the local disk of the server as the
alternative.

We accept that, because the alternative is worse here. The local disk belongs to a node that is replaced on
purpose. Losing `PGDATA` at every rebuild costs more than the latency does, and the paragraph above is the
evidence.

**What we accept is not only speed.** A storage layer that ignores `fsync` corrupts a database rather than slowing it. We
have no evidence that Hetzner volumes do that, and nobody measured it here. Our claim is that the durability of the node
matters more, not that the footnote is wrong.

**Revisit** if write latency appears in the R2DBC pool metrics, or if a restore drill finds damage that the volume
explains.

10 GB is Hetzner's minimum and deliberately the floor: growing a volume is online (`hcloud volume resize` plus `resize2fs`), shrinking one is impossible.
**Volumes are location-bound, exactly like the Primary IPs** — moving an environment to another location means dealing with the volume first.

**A volume is not a backup.** It survives the node. It does not survive `DROP TABLE`, a bad migration, corruption written faithfully to disk, or the loss of the
Hetzner project, and it is not off-site. That is [BACKUPS.md](BACKUPS.md): `wal-g` streaming WAL, a nightly base backup, and a 30-day window. The restore is
rehearsed on both a full replay and a point-in-time recovery past a `DROP TABLE`.

**`delete_protection` stops the console and the API, not OpenTofu.** The provider lifts its own locks, so a `tofu destroy` in an environment directory still
removes the volume. It removes the Primary IPs for the same reason. `lifecycle { prevent_destroy }` is the only lock OpenTofu enforces, and it is used on the DNS
zones alone.

### 1.7 Object Storage — one subscription, a bucket per purpose

| Bucket         | Holds                                           |
| -------------- | ----------------------------------------------- |
| `…-tfstate`    | OpenTofu state                                  |
| `…-o2`         | OpenObserve's Parquet data (ADR-015)            |
| `…-backups`    | `wal-g` WAL and base backups                    |
| `…-images`     | Cached venue images (ADR-019)                   |
| `…-images-own` | Photographs we took ourselves, public (ADR-028) |

**€4.99/month base, 1 TB storage and 1 TB egress included**, no per-bucket or per-request charge — buckets are free, so each purpose gets its own. `wal-g` speaks S3 natively,
which is why this replaces the Storage Box the design first called for.

**`…-images` and `…-images-own` have no expiry rule, and that is deliberate.** The others hold history and expire. These
hold live content: an object a page is serving today would be deleted out from under it. An orphan sweep replaces
the rule, and it is load-bearing rather than tidy-up — without it the bucket grows forever (ADR-019 §2.7).

**Three switches, and they only work in this order.** `images.enabled` starts the importer fetching and storing.
`images.imgproxy.enabled` starts it generating the derivatives, which needs an original to derive from.
`images.serving.enabled` makes the API hand out our own URL instead of the venue's.

**The third one has to be last.** An image with no derivative is reported as absent rather than hotlinked. Enabling it
early therefore blanks every card the backlog still covers. The pass runs every five minutes over one batch, so a first
backfill takes hours. Watch `cached_image_variant` stop growing before you turn the third switch on.

**When each switch moved, per environment.** A switch that moved without a date is a switch nobody can reason about
later.

| Switch                    | staging    | production | Note                                                   |
| ------------------------- | ---------- | ---------- | ------------------------------------------------------ |
| `images.enabled`          | 2026-08-28 | 2026-08-30 | Production before its sources were enabled — see below |
| `images.imgproxy.enabled` | 2026-08-28 | 2026-08-30 | Same release as `images.enabled` on both               |
| `images.serving.enabled`  | 2026-08-30 | 2026-08-30 | Staging first, because it had never been true anywhere |
| `images.sweep.enabled`    | 2026-08-30 | 2026-08-31 | Reporting mode ran on both first — see below           |

**Production never served a hotlinked image.** The cache was turned on before its 86 sources were enabled. The fetch
pass then ran five minutes behind the first import, rather than hours behind a backlog. That order was available only
because the sources were seeded disabled (#876). Repeat it on any new environment.

**The backfill took about two hours** for 2,284 images at twelve derivatives each. 52 of the 2,336 distinct images are
not cached. Most are refused rather than failed: one venue's image CDN publishes `Disallow: /`. Those cards show no
image, which is the design.

**Reporting mode came first on both clusters, and the count is the check.** Staging reported 5 unreferenced images and
65 objects. Production reported 3 images and 26 objects. Neither found a stray object. A sweep that suddenly claims
hundreds of images shows a wrong reference query, not a full bucket. `maxDeletes` bounds one pass at 500 objects. A
one-day grace period keeps a freshly fetched object out of reach. A wrong count costs a tick rather than the cache.

**`…-tfstate` is the one genuinely hand-made resource**, because a state backend cannot be managed by the state it holds. `infra/README.md` says so where it
matters.

**Treat every euro figure here as indicative.** Hetzner raised cloud prices twice in 2026, and the CX line's availability moved repeatedly. The _shape_ of the decision is robust to a 30% price move. The
arithmetic is not. [COSTS.md](COSTS.md) is the maintained version.

---

## 2. Container registry — GHCR, not Docker Hub

**Use `ghcr.io`.** Four reasons, one of which is an outage waiting to happen:

- **Docker Hub rate-limits pulls.** A cluster that pulls images on every deploy, from an IP shared with other Hetzner customers, trips anonymous and
  free-tier limits. The failure mode is `ImagePullBackOff` during a deploy you are already halfway through.
- **It is already authenticated.** GitHub Actions gets a token for free. There is no registry credential to create, store or rotate.
- **It speaks OCI artifacts, so the Helm chart lives next to the image.** `helm push` to `oci://ghcr.io/enorm-labs/charts/event-junkie` works, and the chart
  version and image tag are stamped from the same build.
- Free for public images, and these are public.

**Privacy check:** GHCR is GitHub, a US company. It sits in the _build and deploy_ path, not the visitor request path, and contains no personal data. GitHub
is already a named processor in both privacy notices, for issue handling. Nothing to add to the notice.

### Four things that each cost an afternoon if learned the hard way

- **Packages are private on first publish, always** — regardless of the repository's visibility. The symptom is `ImagePullBackOff` on the first deploy, **with
  nothing in the logs naming visibility as the cause**. Flipping each to public is one click in its package settings, once per package, and there are **five**:
  `bff`, `importer`, `frontend`, `injector`, plus the chart. Once public they pull anonymously, so the cluster needs no `imagePullSecret` — which is why the chart's
  `imagePullSecrets` value defaults to empty. It stays in the chart for k3d and for the window before the flip.
- **CI needs no credential to create.** `permissions: packages: write` plus `docker/login-action` with `${{ secrets.GITHUB_TOKEN }}`. The token gets `admin` on
  packages published by its own repository.
- **A local `docker push` or `helm push` needs a _classic_ PAT** with `write:packages`. GitHub Packages does **not** support fine-grained tokens, and the error
  it returns does not say so. Reaching for a fine-grained token is the obvious wrong turn.
- **`LABEL org.opencontainers.image.source` is what attaches the package to this repository**, and it is matched on the canonical name. A URL left pointing at a
  renamed repository still resolves through GitHub's redirect, so the label looks fine and the package silently fails to attach.

### What publishes them — `release.yml`

**One workflow, one computed version, five artifacts, and no path filters.** `.github/workflows/release.yml` runs on every push to `main` (a snapshot) and on a
`v*` tag (a release). It builds the four images, packages the chart, scans the images with Trivy _before_ pushing anything, and pushes images before the
chart.

Five decisions in it are worth not re-deriving:

- **No path filters on the publishing trigger, unlike every other workflow here.** The chart's `appVersion` is the default image tag for all three components,
  so a published chart version requires all three image tags to exist. Filtering the `push` trigger means a frontend-only commit publishes a chart pointing at
  two backend tags that were never built. That surfaces as `ImagePullBackOff` in staging hours later, with nothing naming the cause.
- **It tests itself on pull requests that change it**, because `workflow_dispatch` is offered only for workflows already on the default branch. The dry-run
  button does not exist until the change merges, and merging is what publishes. Publishing is decided by an allowlist (`push`, or a dispatch that asks for it),
  so that self-test trigger cannot become a publishing one by accident.
- **No tests.** They gate the pull request, and re-running them on every push to `main` buys no new information. The accepted cost is that a direct push bypassing a
  PR can publish an unbuilt-on snapshot, which is what branch protection is for.
- **Scanning before publish costs a second build.** A multi-platform image cannot be loaded into the local daemon, so it cannot be scanned before it exists in a
  registry. Each image is therefore built for amd64 and loaded, scanned, then rebuilt for both platforms and pushed. The second build reuses the first's
  cache. The known gap: only the amd64 variant is scanned.
- **The Trivy gate blocks on CRITICAL and HIGH _that have a fix_.** `--ignore-unfixed` is load-bearing. A base-image CVE with no upstream fix would otherwise
  block every release until someone deleted the gate, which is how gates die. Waivers go in `.trivyignore` with a reason and a date.

**Images are multi-arch**: same chart, same tags, digests per platform. That is what keeps the door open to ARM whenever it becomes buyable again (§11).

The versioning scheme is in [DEVELOPMENT.md](../DEVELOPMENT.md#versions-and-cutting-a-release). One number is read from the release tags and the commits
(ADR-032). Snapshots are prereleases _of the coming release_, and `latest` is published but never consumed.

---

## 3. How deploys happen

**Flux, pull-based.** The decision and its consequences are [ADR-016](../adr/ADR-016_GITOPS_DELIVERY.md). The end-to-end path a commit takes, with a diagram,
is [RELEASING.md](RELEASING.md). What matters here is the property it buys:

**The cluster reaches _out_ to GitHub and GHCR, so nothing inbound is required and `6443` need never be publicly reachable at all.** CI holds no cluster
credential, because there is none to hold. ADR-012 named the absence of OIDC against Hetzner as a genuine weakness of the platform choice. Flux removes the
credential that weakness was about.

**What CI does:** build, test, scan, and push the image and chart to GHCR. It does not deploy.

**What is knowingly given up:** the synchronous "the workflow went green so it is live" feedback loop. Deployment is eventually-consistent, so "is it actually
running?" is a question for Flux — which is what the next section puts back on GitHub.

### 3.1 Deployment visibility on GitHub

Flux's **notification-controller** reports back through a `githubdispatch` Provider and three Alerts per cluster, in
`deploy/clusters/<cluster>/notification.yaml`. `github-dispatch` watches the HelmRelease. Its `repository_dispatch` reaches
[`.github/workflows/deployment-status.yml`](../../.github/workflows/deployment-status.yml), which records a deployment on an environment named after the
cluster. The run goes red on the first failure since the last success on that deployment, so a streak of failures sends one email (#4499). `source-failure` watches the OCIRepository at `eventSeverity: error`. Its dispatch reaches
[`.github/workflows/flux-source-failure.yml`](../../.github/workflows/flux-source-failure.yml), which goes red (#1454). A chart that fails verification keeps the last
good artifact installed. One failure ends green: `no signatures found` for a chart that verifies one minute later. That is the publish race
between `helm push` and `cosign sign` (#2031). The HelmRelease turns not-Ready with the source's message but emits no event, so the first Alert alone never reports it.
`apply-failure` watches each Kustomization at `eventSeverity: error`, and its dispatch reaches the same workflow (#4491). While `flux-system` fails, a merged cluster file
does not reach the cluster. The controller counts no reconcile error for it, so no metric shows it. `cluster-assertions.sh` fails when a Kustomization has no route.

**The `github` commit-status provider does not work for this workload and is deliberately absent.** notification-controller's `parseRevision` requires a git
hash. A HelmRelease event reports the _chart version_, and an OCIRepository event reports `<tag>@sha256:<digest>`. The latter passes as a valid-looking SHA-256
and earns a `422` against a commit that does not exist. The mechanism that solves exactly this, `originRevision`, lives in kustomize-controller and has no
counterpart in helm-controller. **The provider is fine. The pairing is not.**

Four things that were not obvious until it was built:

- **The revision Flux reports is a chart version, not a commit.** The workflow parses the commit back out of the version string — both shapes
  `scripts/version.sh` produces encode it. **And it is not quite the string `version.sh` wrote:** helm-controller appends the chart's OCI digest as SemVer build
  metadata, so what arrives is `0.1.1-snapshot.20260819153524.g3b1c09e+97ec754320b5`. That suffix is split off before matching.
- **The dispatch token needs `contents: write`**, which is a strong scope for a cluster to hold. It is therefore one PAT **per cluster**, so revoking one does
  not take the other down. It is also why that secret stays hand-made rather than encrypted into git — [SECRETS.md](SECRETS.md).
- **The failure email depends on the GitHub settings of one person.** GitHub sends the email for a red run to the actor of the run, and the actor is the owner of the
  dispatch PAT. That account must set **Email** for Actions in its notification settings, and its custom routing must name an address that someone reads. No check in
  this repository can read these settings, and a red run does not prove that an email went out. When the PAT gets a new owner, send one test dispatch and look in the inbox.
- **`staging` and `production` exist as GitHub environments, but nothing declares them with `environment:` on a job.** That distinction is the point. A
  job-level `environment:` is what protection rules and environment secrets attach to, and neither is wanted. Promotion to production is a merge, so branch
  protection already gates it in the place the change actually happens. The Deployments tab is a **read-only history, not a gate**. Leave every protection rule
  empty. Verify with `gh api repos/enorm-labs/event-junkie/environments`.

**An environment has no URL field**, which is worth writing down because it looks like it should have one. The link on an environment card comes from
`environment_url` on each deployment status, which is why `deployment-status.yml` sends it. `production` gets `https://event-junkie.de`. `staging` is **omitted
entirely**, because `staging.event-junkie.de` answers only through the tunnel and a link would resolve for nobody. Absent beats broken.

### 3.2 Bootstrapping Flux

`flux bootstrap github` commits Flux's own manifests to the repository and creates a deploy key. It needs a GitHub PAT **once, from your laptop** — not a stored
secret, and not something CI ever holds.

**Two repository settings block it, and neither is a token scope:**

- **Deploy keys must be enabled for the organisation** — `deploy_keys_enabled_for_repositories`. Disabled, bootstrap fails at `422 Deploy keys are disabled for
  this repository`, and no PAT of any shape helps.
- **Bootstrap pushes directly to `main`**, which the branch ruleset forbids. It has to be disabled for two pushes and re-enabled immediately. That window
  matters more than it sounds, because with Flux live, branch protection _is_ the control that replaces the kubeconfig (ADR-016).

**The Git source can fail for a few seconds, and the next poll recovers.** `GitRepository/flux-system` polls GitHub over SSH every minute with the deploy
key. A few times a week a poll fails with `ssh: handshake failed … unable to authenticate`, often on both clusters in the same minute. The deploys come from
the OCIRepository, so no deploy is late. No alert watches it, on purpose. The cause is not known: GitHub's status history and the org audit log show nothing
at those times (#2048). A failure that continues for more than five minutes is a real fault.

The ordered runbook is [CLUSTER_BOOTSTRAP.md](CLUSTER_BOOTSTRAP.md).

---

## 4. Observability — see ADR-015

The full comparison is [ADR-015](../adr/ADR-015_OBSERVABILITY_STACK.md). Operating it is [OPENOBSERVE.md](OPENOBSERVE.md). The short version:

**OpenObserve** is one Rust binary covering logs, metrics, dashboards and alerting. It stores Parquet in Hetzner Object Storage, so log retention stops
competing with the node's disk. Licence is AGPL-3.0, which is fine for unmodified self-hosting.

**The measured footprint:**

|                                                                                   | Resident  |
| --------------------------------------------------------------------------------- | --------- |
| OpenObserve alone, after ingesting 100,000 records                                | **321Mi** |
| The whole metrics path — plus collector gateway, two agents and the OTel operator | **938Mi** |

938Mi passes ADR-015's ~1.5 GB ceiling, but the margin is 63% of the budget rather than 21%. On a node also running two JVMs, that is worth knowing before
anything else is added.

**Two things that are easy to get wrong:**

- **It is the `openobserve-standalone` chart, not `openobserve`.** The plain chart deploys microservices — ingester, querier, router, scheduler, compactor, and
  `o2ai` at two replicas — which is nothing like the figures above. Picking it silently invalidates ADR-015's criterion 2.
- **The app pods are reachable only because the chart says so.** Collection needs `prometheus.io/*` annotations on the pods _and_ a NetworkPolicy allowing the
  collector to the management port. Without the second, discovery works perfectly and every scrape is refused — which looks like nothing at all.

**Accepted to be judged, with five written tests** (ADR-015 §Status), applied after a fortnight on staging and again before go-live. Does the zero-events
alert actually fire? Is the footprint really ~1 GB? Is log search usable at 23:00? Can it chart the business metrics? Are upgrades uneventful? **If any fails,
the exit is VictoriaMetrics + VictoriaLogs + Grafana.** That is a Helm release plus rebuilt dashboards, not re-instrumentation, because §7's instrumentation is
vendor-neutral OpenTelemetry either way.

**The requirement that decides it** is not infrastructure monitoring. It is that a scraper does not fail loudly. When a venue redesigns its site, the importer
keeps reporting success and silently writes zero events, and nobody notices for a fortnight. Catching that needs a **business metric with an alert** — §7.

### 4.1 Where alerts go — e-mail, plus something outside the cluster

**E-mail**, through OpenObserve's e-mail destination. OpenObserve sends through Hetzner's SMTP as `alerts@event-junkie.de`. That role mailbox forwards to the
person who reads the alerts. [deploy/alerts/README.md](../../deploy/alerts/README.md) has the configuration and [SECRETS.md](SECRETS.md) has the credential.

**The mail carries only the alert name, the stream, the value and the environment.** It carries no venue names, error strings or IP addresses. Hetzner is
already a processor. So e-mail adds no new party that can read personal data.

**Signal is the deferred end state** ([#1812](https://github.com/enorm-labs/event-junkie/issues/1812)). It is end-to-end encrypted, so no mail provider can
read an alert. A prepaid-SIM registration failed. The route now waits for `signal-cli` to link to a Signal account registered without a phone number. The
staging bridge is deployed and unregistered, and it is not a destination.

**The trap that actually matters:**

> **An alerting path that runs on the node it monitors cannot tell you the node is dead.** If the cluster is down, OpenObserve is down, no alert mail leaves, and
> the silence is indistinguishable from everything being fine.

So alerting is **two layers, and the second is not optional**:

| Layer                                           | Runs            | Catches                                                                          | Cannot catch                   |
| ----------------------------------------------- | --------------- | -------------------------------------------------------------------------------- | ------------------------------ |
| OpenObserve → e-mail                            | In the cluster  | The app misbehaving: zero-event imports, error rates, disk filling, pod restarts | The cluster being gone         |
| **External uptime monitor + dead-man's switch** | **Off Hetzner** | The node, k3s, or the whole site being down; alerting itself having died         | Nuance — it only knows up/down |

The second layer is two mechanisms rather than one, and [HEALTHCHECKS.md](HEALTHCHECKS.md) is the full picture.
[ADR-021](../adr/ADR-021_PUBLIC_SITE_MONITORING.md) records why it takes both.

**A Better Stack monitor polls the site every three minutes** and alerts on a failure, so a real outage reaches somebody
in about six minutes. It resolves the name via public DNS, fetches over the internet, and asserts 200, valid TLS and
expected content. One monitor therefore covers DNS failure, certificate expiry, ingress misrouting, application errors
and the node being dead.

**A daily probe pings healthchecks.io**, which is **passive**. It never polls the site. It waits for a ping, and
raises the alarm when one fails to arrive. So the ping is made **conditional on the same end-to-end check**, performed
the way a visitor would. Anything that breaks the visitor path suppresses the ping, and silence raises the alarm.

The two share no host, no scheduler and no failure. The monitor is the path that reports an outage. The probe is the
path that keeps the assertions in git and does not share a fate with the monitor. **It was every 15 minutes until
[#889](https://github.com/enorm-labs/event-junkie/issues/889) measured that GitHub delivers 8% of a 15-minute cron.**

**Two things to get right:**

- **Its alerts must never route through OpenObserve**, or both layers die together, which is the exact scenario it exists for.
- **Do not self-host it.** A dead-man's switch hosted on the infrastructure it monitors cannot report that infrastructure's death. This is the one place in this
  document where self-hosting is the wrong answer.

**Four caveats on the deferred Signal route**, for the day it replaces e-mail:

1. **There is no official Signal bot API.** `signal-cli` is unofficial and Signal does not support automation. The account could in principle be restricted.
2. **It needs its own account.** A prepaid SIM did not work. The watch list for numberless registration is in #1812.
3. **Registration state must persist on a PVC.** Lose it and alerts stop _silently_ — the same failure the dead-man's switch exists to catch.
4. **~150–250 MB**, because signal-cli is a JVM. It fits, but it is not free.

**Test the whole chain deliberately, including a real outage.** An alert route that never delivered a message at 23:00 is a hypothesis, not a route.

---

## 5. TLS and ingress

**[cert-manager](https://cert-manager.io/docs/)** with a Let's Encrypt `ClusterIssuer`. Traefik has its own ACME client and it works. But cert-manager stores certificates
as Kubernetes Secrets rather than a file on a PVC, survives Traefik being replaced, and is what the chart depends on.

**Production solves HTTP-01. Staging solves DNS-01**, because staging has no public address for an HTTP-01 challenge to reach (§6). That split is deliberate
rather than incidental. The hcloud token DNS-01 needs is **project-wide**, because tokens cannot be scoped to a zone, let alone to TXT records. So the
credential that issues a certificate could also delete the servers. Staging accepts that because it is rebuildable. Production declines it, and declines the
wildcard with it.

Practical notes that cost a day each:

- **Use the Let's Encrypt _staging_ CA while testing.** Production allows 50 certificates per registered domain per week and 5 duplicates. `event-junkie.de` is
  the same registered domain in both environments, so burning it from staging locks production out too. That is why the chart's default ACME endpoint is the
  staging CA in **every** values file, staging's included.
- **HTTP-01 needs port 80 reachable and the A record already resolving.** The order is DNS → deploy → certificate, and it cannot be reordered.
- **The redirect certificate covers five names** — `www.event-junkie.de`, `event-junkie.com`, `www.event-junkie.com`, `eventjunkie.de`,
  `www.eventjunkie.de` — each an explicit SAN rather than a wildcard. `www.event-junkie.de` is on that list because the apex is canonical and `www` is redirected **at Traefik, not in DNS**.
- **Every one of those names has to resolve to the node before the certificate can issue.** A redirect domain pointing nowhere leaves a Certificate stuck
  pending and an Ingress answering TLS errors — with everything else on the cluster green. The redirect domains' records are `publish_dns`-gated in the same apply as the
  primary's, so they appear together or not at all.
- **Set the CAA record first** (`0 issue "letsencrypt.org"`).

**Use Hetzner's own DNS webhook, and check which one you are looking at.** Hetzner shut down the old `dns.hetzner.com` API and console in **May 2026**, and every
token the old console issued stopped working with it. Six or so community webhooks still rank at the top of a search: `vadimkim`,
`mecodia`, `fionera` and forks. All of them speak that dead API. They install cleanly, report Ready, and fail at challenge time.

|                  |                                                                                                                                 |
| ---------------- | ------------------------------------------------------------------------------------------------------------------------------- |
| Chart            | `cert-manager-webhook-hetzner` from `https://charts.hetzner.cloud`                                                              |
| `groupName`      | `acme.hetzner.com` — the community forks use `.cloud`                                                                           |
| Solver config    | `tokenSecretKeyRef: {name, key}`, **not** the `secretName`/`secretKey` pair the forks take                                      |
| Token            | An ordinary hcloud API token with read+write, the same kind `infra/` uses                                                       |
| Secret namespace | `cert-manager`, **not** the release namespace — a ClusterIssuer resolves secret references against cert-manager's own namespace |

### How the chart splits it

The chart annotates its Ingress with `cert-manager.io/cluster-issuer` and lets cert-manager's ingress-shim create the `Certificate`. It owns no `Certificate`
resource and no `ClusterIssuer`. Two things about the split are decisions rather than defaults:

- **Each cluster holds its `ClusterIssuer`.** The `cluster-issuer` Kustomization applies `deploy/clusters/<env>/issuer/`, so that a Let's Encrypt outage does
  not fail a deploy (#4445). The chart holds only the name of the issuer.
- **The solver is in the issuer file**: `http01` on production and `dns01` on staging. The Hetzner DNS webhook that staging names is installed separately.

**The chart ships no `crds/` directory and must not gain one.** Helm has no story for upgrading or deleting CRDs a chart installed. Owning cert-manager's is
therefore how a chart acquires a resource it can never safely change. The chart renders no cert-manager kind, so `helm install` does not need cert-manager. Without
cert-manager, the Ingress gets no certificate.

The chart uses five Traefik `Middleware` objects, each for something the Ingress API cannot express. Two are redirects. `redirectRegex` sends the
redirect hosts to the apex, and `redirectScheme` sends plain HTTP to HTTPS on the app Ingress (#1891). The others are the security headers, `noindex` and
the rate limit. The HTTPS redirect is per Ingress, not Traefik's global one, because cert-manager's HTTP-01 challenges must still answer on port 80.

**No MetalLB, and probably never.** k3s ships **ServiceLB** (klipper-lb), which binds `LoadBalancer` services straight to the node's IP. On a single node that
is exactly right. MetalLB solves address allocation on bare metal with a pool of IPs, which is not the situation. If a second node ever arrives, the answer is
the **Hetzner Cloud Controller Manager** provisioning a real Hetzner Load Balancer, which ADR-012 already anticipated.

---

## 6. Staging is absent from the public internet

Staging is a real environment that simply cannot be reached from outside the tunnel. Traefik, routing, middlewares and TLS all behave exactly as production.
This is **not** `kubectl port-forward`, which skips Traefik, TLS and the whole routing path, and therefore tests a different topology than the one production
runs.

|                                                    |                                                                               |
| -------------------------------------------------- | ----------------------------------------------------------------------------- |
| **No public `A`/`AAAA` record**                    | `staging.event-junkie.de` does not resolve on the public internet             |
| **Firewall: no public 80/443 on the staging node** | Only `51820/udp` for WireGuard is exposed, and that is silent to scanners     |
| **Ingress listens on the tunnel**                  | Traefik, routing, middlewares and TLS all behave exactly as production        |
| **Name resolution over WireGuard**                 | The tunnel's DNS (or a `hosts` entry) maps the hostname to the tunnel address |

**The one real consequence: TLS must be DNS-01** (§5), because HTTP-01 requires Let's Encrypt to reach the host, which is precisely what this prevents. Staging
gets a real ACME certificate for a hostname that has no public address. Note the shape of that: **the TXT record is public, the `A` record never exists.** It
is **not** publicly trusted, and that is a separate thing. DNS-01 solves reachability, not which CA signs, and staging points at `acme-staging-v02` (§5), whose
root is in no trust store. `curl` fails here without `-k`, and that is correct.

**What it removes:** no password to set, share, rotate or leak, and no `basicAuth` middleware to misplace onto the wrong Ingress. Indexing stops being a managed
risk and becomes an impossibility — a crawler cannot reach what does not resolve. `X-Robots-Tag: noindex, nofollow` and a per-environment `robots.txt` are still
set, as defence-in-depth rather than as the actual control.

**And one thing it breaks:** CI cannot reach staging either, so post-deploy smoke tests cannot run from GitHub Actions. Same shape as the problem that killed
push-based Helm, and the same resolution: run the checks _inside_ the cluster. Flux's `HelmRelease` supports Helm test hooks with `test.enable`, and rolls back
automatically when they fail. That is better than an external smoke test anyway, because the rollback does not wait for a human to notice a red build.
ADR-033 records which routes into staging were refused for Actions, and where each kind of check runs instead.

**If staging ever needs showing to someone else**, a designer or a tester, there are two fallbacks. A WireGuard config for them, or temporarily re-adding a
public Ingress with `basicAuth`.

---

## 7. Instrumentation — logging and metrics in the applications

**Both halves are done.** Metrics in [#415](https://github.com/enorm-labs/event-junkie/issues/415): both apps carry `micrometer-registry-prometheus`, expose
`health,info,prometheus`, and emit every business meter below. Logging in [#380](https://github.com/enorm-labs/event-junkie/issues/380), described next. There
is still no `logback.xml` and there does not need to be. Deliberately **backend-agnostic**: all of it works unchanged whichever backend ADR-015's trial ends
on.

**What is deliberately not done, because it cannot be here:** the zero-events alert. An alert needs somewhere to evaluate it, which is
[#271](https://github.com/enorm-labs/event-junkie/issues/271). The meters exist. The rule does not, and _"an alert that never fired is a hypothesis"_ still
stands.

### JSON structured logging

Spring Boot ships structured logging, so no Logback JSON encoder dependency is needed. It is on through **`LOGGING_STRUCTURED_FORMAT_CONSOLE: ecs` in the
chart's ConfigMap**, not through each module's `application.yaml`, and there is no container profile to look for. `envFrom` becomes an environment variable and
an environment variable outranks `application.yaml`, so the ConfigMap is container-only by construction and a terminal keeps Spring's console layout.

**Three parts, and none of them works alone.** This is the part worth reading before changing any of it:

| Part                | Where                                        | Without it                                                        |
| ------------------- | -------------------------------------------- | ----------------------------------------------------------------- |
| ECS JSON at the app | the chart's ConfigMap                        | the level stays inside a text `body`                              |
| The context         | `EventImportService.importFromSource`        | every line is structured and none says which source produced it   |
| The parse           | `transform/parse_structured_logs`, the agent | the JSON arrives as an unparsed **string** and nothing can filter |

**The third is the one that surprises.** `filelog` moves a container line into `body` as a string. Neither it nor OpenObserve looks inside. The proof was
already in the cluster before any of this. Flux logs JSON by default, and its rows carried perfect unparsed JSON with `severity` still `0`. JSON at the source
is necessary and not sufficient.

**Set once, never at call sites.** `EventImportService.importFromSource` is the funnel every import path reaches. One
`withContext(LogContext.forImportRun(…))` there puts the context on the output of all forty-odd scrapers. None of them knows it exists. Use `MDCContext` and
not `MDC.put`. MDC is thread-local and a coroutine changes threads, so a plain put is gone by the next line. It fails silently, as an absent field.

**The WebFlux trap, which did cost the time it was predicted to.** MDC does not propagate across reactive operators by default. It fails silently. You get
logs, they simply have no correlation fields, and it reads as a configuration problem rather than a threading one. `LogContextConfiguration` in the BFF is the
fix: `Hooks.enableAutomaticContextPropagation()` plus Micrometer's `ContextRegistry`. **It has a boundary, and a test asserts that boundary.** The restored MDC
reaches Reactor's own operators. It does not reach inside a coroutine started by the `mono { }` builder, which is how Spring invokes a `suspend` handler. So a
line logged in a suspend controller carries no `requestId` today. Threading a `CoroutineContext` through the Reactor context is the fix, if it is ever wanted.

**What every log line actually carries.** The first column is what you type into OpenObserve, and it is **not** always what the
code writes — see the warning below the table:

| Column in OpenObserve        | Written as                  | Source                                                          |
| ---------------------------- | --------------------------- | --------------------------------------------------------------- |
| `severity` / `severity_text` | —                           | `log.level`, mapped to real OTLP severity numbers by the agent  |
| `sourceslug`, `importrunid`  | `sourceSlug`, `importRunId` | MDC, set once per import run                                    |
| `requestid`                  | `requestId`                 | MDC, one per BFF request — the same id a `ProblemDetail` quotes |
| `logger`                     | —                           | `log.logger` — exclude a noisy class without excluding its pod  |
| `errortype`, `stacktrace`    | `errorType`, `stackTrace`   | one field each, rather than forty unparented lines              |
| `service_version`            | —                           | the collector's `k8sattributes`, read off the pod's own label   |
| `url`                        | `url`                       | the page being fetched or parsed — `HtmlFetcher`, the importers |
| `httpstatus`                 | `httpStatus`                | **both directions** — see the warning below the next paragraph  |
| `httpmethod`, `path`         | `httpMethod`, `path`        | the BFF's access line, one per request                          |
| `clientkind`                 | `clientKind`                | the BFF's access line: `browser`, `none` or a crawler's name    |
| `eventid`                    | `eventId`                   | our id — a removal, or the event a translation line is about    |
| `eventsourceid`              | `eventSourceId`             | the venue's id — a duplicate skipped, and a stale removal       |
| `dateheading`                | `dateHeading`               | a date heading whose weekday disagrees with its date            |
| `parseddate`                 | `parsedDate`                | the date read from that heading                                 |
| `correcteddate`              | `correctedDate`             | the date stored for it: a neighbouring month, or the same date  |
| `elapsedms`                  | `elapsedMs`                 | milliseconds a radar.squat.net call took before it timed out    |
| `storagekey`                 | `storageKey`                | the object the BFF could not read — two lines only, see below   |

**`eventid` never means "an event we wrote" (#984).** As a payload it is written on two lines. The
created-or-updated line is **DEBUG**, and the cluster runs at INFO, so it never arrives. The stale-removal line is INFO, so it always does. Anyone querying
`eventid` to see what a run wrote gets deletions only. It is also MDC around one call. `LogContext.forEvent` wraps the translation engine, so a line about a
refused or rejected description names the event. The scope closes before anything writes the key as a payload. `forPage` follows the same rule for
`url`.

**The DEBUG level is deliberate and should stay.** That line is written once per event. `admiralspalast` alone would add 227 lines to one run, which is the
noise `RequestLoggingFilter`'s actuator suppression exists to avoid. A removal is also the better moment for the id: it is the one operation that leaves no row
to look up afterwards. Around five removals a day is not volume worth reclaiming.

**`storagekey` is high cardinality, and only two log lines write it (#980).** Both report an object the BFF could not
read. Neither line runs per request. The count and the alarm stay with `images.urls{state}`. The field answers the
question that comes after the alarm. Are the objects under one bucket prefix, or are they scattered?

**OpenObserve lower-cases field names, and a query with the wrong case matches nothing.** It does not error — it returns an
empty result, which reads like "no such data" rather than "no such column". So `sourceSlug` is written in the MDC, appears
as `sourceSlug` in the JSON the pod writes, and is queried as **`sourceslug`**. Verified on staging on 2026-08-31: the row
carried `requestid`, never `requestId`. The camelCase in the Kotlin and in the collector's allowlist is correct and stays —
only the query is lower-case.

**The bottom four rows arrive by a different mechanism (#945).** The first three rows are MDC. They are set
once and carried by every line of a run. The rest are written at the call site:

```kotlin
logger.at(Level.INFO) {
    message = "Page not modified"
    payload = mapOf("url" to url, "httpStatus" to 304)
}
```

SLF4J carries a payload as key-value pairs rather than formatting it into the message. Boot's ECS formatter
writes those to the **same top level** the MDC entries land in. One collector rule shape therefore lifts both,
and nothing downstream has to tell them apart.

**Not `logger.info("… {} …", value)`.** SLF4J's placeholders format the argument _into the message string_.
They produce exactly the unfilterable line they look like they are fixing. The laziness argument for them does
not apply either. All 580 call sites here use kotlin-logging's lambda form, and `at` checks the level before
it invokes the block. `LogContextTest.LoggedPayload` asserts that. A future version that stopped would fail
the test rather than quietly allocate a map per suppressed line.

**Twelve lines carry a payload, not 580.** Every field name costs an entry in `transform/parse_structured_logs`.
Since #953 one copy in `deploy/clusters/base/` serves both clusters. A name that is not there produces no error and
no column, only an empty result.
#624 is what a flatten costs. The names above are meant to match `LogFields` and
`LogContextConfiguration` exactly. **Nothing checks that they do.**

> **`httpstatus` spans inbound and outbound, and a query that forgets it gets a misleading answer.** The
> importer writes the status a **venue's server returned to us**. The BFF writes the status **we returned to a
> browser**. `httpstatus = 500` matches both. "A venue is broken" and "we are broken" are opposite incidents in
> one result set. Filter by `service_name` alongside it. One name is still right, because the value means the
> same thing. Only the subject differs.

**The access line keeps two values as prose on purpose.** `durationMs` stays in the text because
`http.server.requests` already carries latency as a histogram tagged by templated URI. A real percentile beats
one aggregated out of log rows. The **query string** stays in the text for a different reason. `?q=astra` is
user-typed input, and making it a column is a different act from having it in a line. See §7.5 of
[LEGAL.md](../LEGAL.md), the same standing instruction as the one about client IPs. Nothing about what is
_collected_ changes either way. A test asserts both, so a later tidy-up has to choose them rather than drift
into them.

**No `traceId`, and it is not an oversight.** Neither module has Micrometer Tracing, so nothing issues a W3C trace context. `importRunId` and `requestId` are
correlation ids the applications generate. To name one `traceId` would invite joins that cannot work. Real distributed tracing is a separate decision.

**`service_version` is deliberately not set by the application.** `k8sattributes` already puts it on every log row from the pod's own
`app.kubernetes.io/version` label. Two writers on one field resolve by parser order. The pod label is also the better source during a rollout, because it is
per-pod. The two versions running at once stay distinguishable.

**Do not log client IPs without deciding to.** [LEGAL.md](../LEGAL.md) §7.5 — the origin sees real addresses, and nginx's access log is on by default.
`RequestLoggingFilter` is IP-free today by design. Keep it that way.

### Metrics via Micrometer

Free from the framework: JVM memory and GC, HTTP server request rate/latency/status, R2DBC pool utilisation, Flyway migration state.

**The ones that had to be written, because they are the ones that matter.** Infrastructure metrics tell you the pod is alive. These tell you it is _working_:

| Metric                                           | Type                                  | Why                                                                                           |
| ------------------------------------------------ | ------------------------------------- | --------------------------------------------------------------------------------------------- |
| `importer.run.duration`                          | Timer, tagged `source`                | Detects a venue that got slow before it gets fatal                                            |
| `importer.run.outcome`                           | Counter, tagged `source`, `outcome`   | success / not_modified / failed / misconfigured / skipped                                     |
| `importer.events.written`                        | Counter, tagged `source`, `operation` | inserted / updated / skipped                                                                  |
| `importer.events.dropped`                        | Counter, tagged `source`, `reason`    | past / duplicate / unresolved_date / slug_conflict — **what a run threw away**                |
| `importer.enrichment.events`                     | Counter, tagged `source`, `outcome`   | matched / unmatched / ambiguous — an enrichment source's events (ADR-043)                     |
| `importer.enrichment.fields_filled`              | Counter, tagged `source`              | Empty fields an enrichment source filled on the venue's own events                            |
| `importer.scrape.failures`                       | Counter, tagged `source`, `reason`    | Distinguishes HTTP 403 from a parse failure                                                   |
| `importer.source.last_success`                   | Gauge, tagged `source`                | Age of the last good run; also tagged `known_blocked` (#2201)                                 |
| `importer.source.has_succeeded`                  | Gauge, tagged `source`                | 1/0 — **exists for a source that has never worked**, which the row above does not             |
| `importer.source.running`                        | Gauge                                 | Catches the ADR-008 `RUNNING`-forever state a restart can strand                              |
| `importer.sources.failed{reason}`                | Gauge                                 | Sources currently FAILED, per reason, read from the row — one venue's DNS or ours             |
| `importer.source.events_future{source}`          | Gauge                                 | Future events held per source — **the silently-broken-scraper alarm** (#700)                  |
| `importer.source.days_since_future_event`        | Gauge, tagged `source`, `known_quiet` | How long a source has held no future event; a floor, with the known venues marked             |
| `importer.source.last_event_count{source}`       | Gauge                                 | Events the last run read. No series before the first count (#4540)                            |
| `importer.source.collapse_streak{source}`        | Gauge                                 | Runs in a row that would delete over half the rows; `ej-source-collapsed` from 2 (#5934)      |
| `importer.source.unparsed_page_streak{source}`   | Gauge                                 | Runs in a row that read a page they could not parse; `ej-source-page-unparsed` from 3 (#7418) |
| `importer.source.collapses`                      | Counter, tagged `source`              | Runs whose scrape collapsed, so the stale cleanup waited (#5934)                              |
| `importer.source.field_coverage{source,field}`   | Gauge                                 | The partial-failure alarm — alert on a **drop against history**, not a floor                  |
| `bff.events.served`                              | Counter, tagged endpoint              | Is anyone actually using it                                                                   |
| `db.events{horizon="all"\|"future"}`             | Gauge                                 | A future count trending to zero is a broken pipeline seen from the other end                  |
| `data_quality{source=…,metric=…}`                | Gauge                                 | Per-source quality, refreshed daily. Alert on a metric that starts rising                     |
| `data_quality_regression{source=…,metric=…}`     | Gauge                                 | 1/0 — a share over ten points above its 7-day median, unless declared (#2604)                 |
| `data_quality_unexplained{source=…,metric=…}`    | Gauge                                 | The six excusable counts, 0 where an accepted limitation explains the metric (#5002)          |
| `importer.data_quality.suggestions{check,field}` | Counter                               | Suggestion rows a check wrote per field: event-classification's six, flyer-lineup's three     |
| `importer.data_quality.classifications{outcome}` | Counter                               | answered / rejected / failed / unchanged — events the classification check read               |
| `importer.data_quality.flyer_reads{outcome}`     | Counter                               | answered / rejected / failed — flyers the flyer-lineup check read (#5048)                     |
| `importer.data_quality.classification.tokens`    | Gauge                                 | Tokens the classification check used this UTC month, against its budget (#2996)               |
| `importer.classification.token_budget`           | Gauge                                 | The month's token budget, so `ej-classification-budget` can divide (#3645)                    |
| `importer.classification.last_success`           | Gauge                                 | Epoch seconds of the last ended nightly pass; the start time first; 0 while off               |
| `images.urls{state,reason}`                      | Gauge                                 | cached / failed / pending / withheld. `reason` is the cause of a failed one, else `none`      |
| `images.derivatives.backlog`                     | Gauge                                 | Stored images still short of their variants. **No alert** — see below                         |
| `images.fetch{outcome}`                          | Counter                               | fetched / unchanged / failed                                                                  |
| `images.derivatives{outcome}`                    | Counter                               | written / refused, counted in files rather than images                                        |
| `importer.musicbrainz.lookups{state}`            | Counter                               | exact / ambiguous / none / error — the ADR-031 shares, and the rows given up on               |
| `importer.musicbrainz.unchecked`                 | Gauge                                 | Artist rows still owed a verdict. Drains after the columns land; then a flat zero             |
| `importer.musicbrainz.enriched{field}`           | Counter                               | Fields filled from an `EXACT` entity: website … description; `error`, read failed             |
| `importer.musicbrainz.image_refused{reason}`     | Counter                               | A Commons picture not stored: licence / author / source / mime / size                         |
| `importer.wikipedia.refused{reason}`             | Counter                               | An ensemble's Wikipedia lead not stored: birth-data / short / no-article                      |
| `importer.musicbrainz.unenriched`                | Gauge                                 | `EXACT` rows still owed their entity read. Drains 100 per tick; then a flat zero              |
| `importer.discogs.lookups{state}`                | Counter                               | exact / ambiguous / none / inactive / error — MusicBrainz `NONE` rows only                    |
| `importer.discogs.unchecked`                     | Gauge                                 | `NONE` rows still owed a Discogs verdict. 0 where the lookup is off                           |
| `importer.artists.lookup_tick.last_success`      | Gauge                                 | Epoch seconds of the last finished lookup tick; 0 while off                                   |
| `importer.venues.site_check.last_success`        | Gauge                                 | Epoch seconds of the last finished site check; seeded at start from the table                 |
| `importer.transit_stops.import.last_success`     | Gauge                                 | Epoch seconds of the last import that replaced the stations; seeded at start                  |
| `instagram.pass.last_success`                    | Gauge                                 | Epoch seconds of the last ended Instagram pass; the start time first; 0 while off             |
| `images.sweep.candidates{kind}`                  | Gauge                                 | What the last sweep would delete, whether or not it may. rows / strays                        |
| `images.sweep.deleted{kind}`                     | Counter                               | What it removed. Moves only while `app.images.sweep.enabled` is on                            |
| `bff.images.served{outcome}`                     | Counter                               | found / unknown / missing / unavailable — two 404s that mean opposite things                  |
| `bff.images.cache.weight`                        | Gauge                                 | Bytes the serving cache holds. `cache_size` beside it counts entries                          |
| `bff.mail.sent{kind,outcome}`                    | Timer                                 | sent / failed per mail kind, such as `sign-in` (ADR-054). The address is never a tag          |
| `bff.auth.link{outcome}`                         | Counter                               | sent / address_throttled / ip_throttled / mail_unavailable / mail_failed (ADR-053)            |
| `bff.auth.sign_in{outcome}`                      | Counter                               | ok / invalid — an unknown, used and expired link are one outcome, as to the caller            |
| `bff.accounts.cleanup{outcome}`                  | Counter                               | links/sessions/follows_purged, warned, warn_failed, deleted, failed (#3905, #3889)            |
| `bff.accounts.cleanup.last_success`              | Gauge                                 | Epoch seconds of the last cleanup pass with no failed step; the start time first              |
| `bff.account.follow{action,kind}`                | Counter                               | follow / unfollow, per artist / venue / promoter (#3889)                                      |
| `bff.account.watch{action}`                      | Counter                               | watch / unwatch / converted / moved / conversion_failed: acts followed by MusicBrainz id      |
| `bff.account.watch.conversion.last_success`      | Gauge                                 | Epoch seconds of the last watch conversion that held; the start time first                    |
| `bff.account.series{action}`                     | Counter                               | follow / unfollow: recurring nights at one venue (#6935)                                      |
| `bff.musicbrainz.requests{request,outcome}`      | Counter                               | search / artist × ok / cached / not_found / retried / unavailable. Never the term             |
| `bff.accounts.count{state}`                      | Gauge                                 | all / active — active is used in the last 30 days. Same on every replica: take `max`          |
| `bff.accounts.sessions`                          | Gauge                                 | Live sessions, one per signed-in browser. Refreshed every 5 minutes                           |
| `bff.accounts.follows{kind}`                     | Gauge                                 | Follows that exist, per artist / venue / promoter / series                                    |

**Nine things to know before writing a rule against these:**

- **`db.events.total` could not exist.** `_total` is Prometheus' reserved suffix for counters, so Micrometer strips it. The meter published as `db_events`,
  silently, while anything written against the documented name matched nothing. It is one gauge with a `horizon` label — `db_events{horizon="future"}`.
  It reads `NaN` from the importer's start until the first refresh, about a minute. A 0 there fired `ej-catalogue-emptying` on a restart (#7448).
- **`importer.source.last_success` needed a column of its own.** It first published from `event_source.last_import_at`, which is written on failure too, so it
  meant _last attempt_. The series then **disappeared the moment a source started failing**, which is the exact instant the staleness rule is meant to fire.
  `event_source.last_success_at` is written only by a successful run. **Write the rule against the gauge, not against its absence.** A source that never
  succeeded still publishes no `last_success`, deliberately, because a zero would read as 1970.
- **`importer.source.has_succeeded` is how "never worked" is expressible at all** (#618). `last_success` springs into existence on a source's first success. A venue that
  never imported had **no series**, and something with no series cannot be stale, late or failing. It is absent. On staging that read as 86 sources and 84 series.
  The two missing were the only two that were broken, while the dashboard said "0 sources stale". This gauge is refreshed from `event_source`
  for **every** enabled row, so it survives the restart that a per-run counter does not. **`never worked` and `worked and went stale` need different
  responses**, so keep them separate in rules. `importer_source_has_succeeded == 0` is a scraper that never once worked. An old
  `importer_source_last_success` is one that stopped.
- **`importer.events.dropped` counts only what shared code drops, and the gap is deliberate** (#982). Each reason is computed in one shared place. It therefore
  holds for every importer that reaches it: `past` in `EventUpsertService.dropPastEvents`, `duplicate` in `deduplicateScrapedEvents`, `slug_conflict` in
  `EventSlugResolution.resolveBySlug`, and `unresolved_date` in `AbstractTwoPageWebsiteImporter`. **Rows that a scraper skips do not reach the counter.** A row
  that throws goes through `mapSkippingFailures` in `RowParsing.kt`, one place for 135 scrapers. A row with no title or date returns null inside its scraper.
  Counting the rows that throw needs one more reason on this counter. It is not planned, because the logged remainder is small (#2540). Over seven days on staging (October 2026), scraper `WARN … skipping` lines named 40 drops beside 2,370
  counted ones. All 40 were non-events by design: sauna tickets with no date, and calendar entries with no title. A scraper that drops a row without a log
  line stays invisible, so 40 is a lower bound. `past` is usually the scraper working rather than failing — a calendar source republishing last month.

- **A detail scraper that gives up does not drop the event.** `AbstractTwoPageWebsiteImporter` falls back to the overview record, so those ~50
  `"…skipping"` warnings are a **field-coverage** loss, which `field_coverage{source,field}` already measures. Reading them as lost events overstates the
  damage by roughly a factor of two.

- **The silently-broken-scraper alarm is a gauge, not a counter** (#700). `importer.events.written = 0 for N runs` is the obvious form and cannot work. A Micrometer counter lives in the process, so it resets on every deploy and is absent from the exposition until it first increments.
  Against a 24h import interval, `increase(...[48h]) == 0` cannot tell _wrote nothing_ from _was restarted_. `importer.source.events_future` is the same
  question asked of the database. It is refreshed for **every** enabled source, including the ones holding nothing, because a source missing from the
  exposition reads as healthy. **Zero is not broken, though.** A venue on summer break is legitimately empty. So the rule (`ej-source-emptied`) asks for zero _now_ against a
  non-zero recent history for the same series, rather than for a floor. `db.events{horizon="future"}` stays as the aggregate — it catches what no per-source rule
  can, because the importer being down empties every source at once.
- **A source that emptied more than a week ago is invisible to that rule, so a second gauge carries the duration** (#1498).
  `importer.source.days_since_future_event` is today minus the source's newest event date, a run's last day included, re-read from the `event` table every tick. It is a floor —
  `ej-source-quiet` fires past 30 days — and the summer-break objection is answered by its `known_quiet` tag. `KnownQuietSource.kt` in the importer
  names each venue checked by hand, with a date and a reason. The rule selects `known_quiet="false"`. Delete the entry when the venue publishes again.
- **A source whose site refuses us, by a block we accepted, keeps an alert with a longer leash** (#2201). `KnownBlockedSource.kt` names it, and
  `importer.source.last_success` carries `known_blocked="true"`. `ej-importer-stale` selects `known_blocked="false"`. `ej-importer-stale-blocked` fires
  for a marked source after 8 days, because such a source must still succeed by its other route. Delete the entry when the block is lifted.
- **A 304 counts as a success**, for both the column and the gauge. The request went out, the venue answered, and the conditional headers did their job.
  Treating it as "no success" would make a stable venue look broken after three quiet days.
- **A venue forbidding us is a decision, and it gets its own rule** (`ej-robots-disallowed`, #796). `scrape.failures{reason="robots_disallowed"}` is the one
  importer failure that arrives without anything of ours changing. A venue adds `Disallow: /programm` overnight, and the first signal is our own importer
  refusing to fetch. The response is a different URL or removing the source, never a parser change. That is why the tag is a constant of its own rather than
  part of `http_forbidden`. The rule reads `importer_sources_failed{reason="robots_disallowed"}`, the sources FAILED on it now, not the counter. A
  source's first refusal in a pod's life is the counter's first sample, and `increase()` drops it (#7455). It fires on `> 0`, then stays quiet for a day.
  **The notification cannot name the venue.** The template's substitutions are `{alert_name}`, `{stream_name}`, `{org_name}` and `{value}`, and none of them
  is a label. One query gives the answer: `SELECT name, robots_txt_url, last_error FROM event_source WHERE robots_allowed = false`.
- **A `dns` failure is counted across sources, not per source, because the count is the diagnosis** (#708).
  `scrape.failures{reason="dns"}` says a lookup failed, and it lives in the process. `event_source.last_failure_reason` keeps the same
  classification on the row. `importer.sources.failed{reason}` counts the rows currently `FAILED` on each reason every tick, zero included.
  One source is that venue's DNS and needs nobody. `ej-dns-fanout` fires at three, which is the cluster's resolver seen from the importer.
  `deploy/alerts/README.md` carries both readings as SQL.
- **`robots_unreadable` deliberately has no rule.** That is a decision, not an omission. RFC 9309 §2.3.1.4 makes an unreadable `robots.txt` a complete
  disallow. So a venue whose host has a bad day refuses us exactly like one that forbade us, which is why #887 split the tags. But the case worth waking
  someone for is the persistent one. A source stuck there stops advancing `source.last_success` and lands in `ej-importer-stale` by construction — Zenner sat
  three days, well past its 37 hours. A second rule would fire beside that one on the same condition, and be the one that gets muted.
- **`field_coverage` must never be alerted on with a threshold.** A venue that never published a price sits at `0` forever without anything being wrong. The
  signal is a **drop against that source's own history**. That is why the flagging lives in the importer, where the history is, rather than in an alert rule.
  `event_source.flagged_at` is the alertable thing. Alerting on `field_coverage < 0.5` would page on half the corpus on day one. A field that the source
  declares in its `VenueLimitations` keeps its gauge, but it never sets the flag or logs the drop (#4797).
- **A counter that never incremented is not in the exposition, and an absent series cannot fire a rule** (#880). This is `has_succeeded`'s failure one
  layer down. It bites hardest on the outcome a rule is written for: `bff_images_served_total{outcome="missing"}` counts a row promising an object the
  bucket does not have. On a healthy origin it never increments, so the series never appears. Every counter under `images.` and `bff.images.` is therefore
  **registered at zero when the application starts**. That is what makes `rate()` over it return 0 rather than nothing, and `ImageCacheMetricsTest` and
  `ImageServingMetricsTest` assert the property directly.
- **The image backfill gauges are deliberately not alerted on.** `images_urls{state="pending"}` and `images_derivatives_backlog` are large and falling for
  days after a rollout, by design. A threshold therefore either pages through normal operation, or is set high enough to mean nothing. They answer "is the
  backfill done" as a query — which #843 had to answer by counting lines in a log the node rotated mid-run.
- **`importer.run.outcome` has no `partial`.** This pipeline cannot produce one. A run completes and upserts, is skipped, or throws, and the upserts are in one
  transaction, so there is no half-written state. A bucket nothing can emit would be a panel that is always zero, which reads as "never happens" rather than
  "cannot happen".

**Spring Boot forces `management.defaults.metrics.export.enabled` to false in tests**, so `/actuator/prometheus` 404s in any `@SpringBootTest` unless the class
carries `@AutoConfigureMetrics`. It looks exactly like a wrong exposure list. Production is unaffected.

**The exposure list lives in each module's `application.yaml` and nowhere else — the chart deliberately does not set it.** It used to: the shared ConfigMap
restated `health,info`, and because `envFrom` becomes an environment variable it silently outranked both modules. The endpoint therefore 404'd in every cluster
while working perfectly in every test. `invariants_test.yaml` now fails the build if anything in the chart sets `MANAGEMENT_ENDPOINTS_WEB_EXPOSURE_INCLUDE`, by
a `data` key or an `env` entry.

**The endpoint is private by construction rather than by a rule that excludes it.** Actuator lives on its own management port, and no Ingress names it. The
chart's `ingress_test.yaml` asserts positively that `/api` and `/` are the only routed paths, and `http` the only named port. Adding `prometheus` to the
exposure list therefore does not widen the public surface at all.

---

## 8. Security — what k3s gives you and what it does not

**k3s is not secure-by-default in the way one might hope.** It is a sane default. The gaps below are real, and each is cheap to close.

What you get free: NetworkPolicy enforcement is on (kube-router, unless `--disable-network-policy`), the API server needs a token, and secrets are namespaced.

What had to be added:

|     | What                                                                     | Why                                                                                                                                                                                                                          |
| --- | ------------------------------------------------------------------------ | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| 1   | **WireGuard on the host; SSH and 6443 reachable only through it**        | The Kubernetes API on the public internet is the whole game. See §8.1 — an IP allowlist alone does not survive changing networks                                                                                             |
| 2   | **Default-deny NetworkPolicies per namespace**                           | Enforcement being _on_ means nothing while every pod may talk to every pod. Deny, then allow. `event-junkie`, `observability` and `cert-manager`; `flux-system` deliberately not — below                                     |
| 3   | **The importer's admin API is cluster-internal only**                    | ADR-012 is explicit. No Ingress rule, ever. `kubectl port-forward` is the launch answer                                                                                                                                      |
| 4   | **The admin frontend is not deployed at launch**                         | Runs locally against the port-forward. When it _is_ deployed, §8.1's WireGuard is its access control                                                                                                                         |
| 5   | **Pod Security Admission, per namespace**                                | Blocks privileged pods, host mounts, root. Five namespaces at `restricted`, one deliberately not — the table below                                                                                                           |
| 6   | **Non-root, read-only rootfs, drop ALL capabilities**                    | In the Helm chart's `securityContext`. The JVM and nginx images both cope                                                                                                                                                    |
| 7   | **A ServiceAccount per workload, `automountServiceAccountToken: false`** | Default is the namespace's SA with a mounted token — a container escape becomes an API credential                                                                                                                            |
| 8   | **SOPS + age for secrets**                                               | Encrypted in git, decrypted at apply. Simpler than Sealed Secrets for one developer, and it survives a cluster rebuild — which Sealed Secrets does not, since the key lives in the cluster                                   |
| 9   | **Traefik security headers + rate limiting**                             | A CSP, HSTS, nosniff, frame-deny, permissions, and cross-origin policies — below. The rate limit bounds concurrency and per-source request rate, both on since [#268](https://github.com/enorm-labs/event-junkie/issues/268) |
| 10  | **`unattended-upgrades` in cloud-init**                                  | Nobody patches the OS by hand on a Sunday                                                                                                                                                                                    |
| 11  | **Trivy in CI on the built images**                                      | Dependabot and OWASP cover dependencies; neither looks at the base image                                                                                                                                                     |
| 12  | **Resource requests _and_ limits on every workload**                     | On a single node, one leak takes down everything. This is a security control, not a tuning one                                                                                                                               |

**Item 9's limit is two limits, and they bound different things.** `inFlightReq` bounds concurrent requests, grouped by request host, so it applies whatever
address reaches the edge — and it stops nothing that arrives sequentially. A scraper making 500 requests a second one at a time never trips it. `rateLimit`
groups by the client's address and is the half that sees that.

**The per-source half was disabled for a milestone, and #1013 is what turned it on.** ServiceLB was how k3s exposed Traefik. Its `klipper-lb` container
masqueraded every packet before Traefik read it. Traefik's peer was therefore the `svclb` pod for every visitor. The documented fix,
`externalTrafficPolicy: Local`, was not enough. The controller aimed klipper-lb at the node, and klipper-lb masqueraded anyway. What worked is a **hostPort**
on Traefik with the Service at `ClusterIP`, which takes ServiceLB out of the path. See §5, and each cluster's `traefik-host-ports.yaml`.

**Verified on production without turning a log on.** The node's `POSTROUTING` chain carries no `MASQUERADE` of its own. The one masquerade in the host-port
path is `CNI-HOSTPORT-MASQ`. It fires only on the `0x2000` mark, which the portmap plugin sets for localhost and pod-CIDR sources. Hairpin traffic is
rewritten, and an external visitor's address is not. Staging measured the same conclusion directly, from Traefik's access log, for one request.

**The numbers are large because one Ingress carries the whole site.** A page view spends the budget on its assets, fonts and venue images as well as its
queries. The chart's README carries the arithmetic. It also carries the escalation path, if the limit ever has to be tighter than the static surface allows.

**Item 9's headers each carry their reason in `deploy/charts/event-junkie/templates/security-headers-middleware.yaml`.** The Content-Security-Policy is the
one that had to wait for something else to be true, and [#846](https://github.com/enorm-labs/event-junkie/issues/846) added it. While the site hotlinked, any
venue domain could appear in an `<img src>`. The only workable rule permitted the whole web, which is not a rule. Caching the images
([ADR-019](../adr/ADR-019_VENUE_IMAGE_DELIVERY.md)) made a strict one reachable.

| Directive                                    | Value                      | Why                                                                                              |
| -------------------------------------------- | -------------------------- | ------------------------------------------------------------------------------------------------ |
| `default-src`                                | `'self'`                   | The floor that every directive below narrows                                                     |
| `script-src`                                 | `'self'` and one `sha256-` | The theme script in `index.html` runs before first paint. A nonce cannot work in a static header |
| `style-src`                                  | `'self'`                   | No `'unsafe-inline'`. The SPA has no `:style` bindings and no `style` attributes                 |
| `img-src`                                    | derived                    | `'self'` where the site serves its own images, `'self' https:` where it hands out venue URLs     |
| `font-src`, `connect-src`                    | `'self'`                   | The fonts are self-hosted, and the only `fetch` is same-origin                                   |
| `base-uri`, `form-action`                    | `'self'`                   | A relative URL keeps meaning what it says                                                        |
| `object-src`, `frame-src`, `frame-ancestors` | `'none'`                   | Nothing here embeds anything, and nothing embeds this                                            |

**`img-src` is derived from `images.serving.enabled` and configured nowhere.** With serving off, the API hands out the venue's own URL. A fixed `'self'` would
blank every image on the site, and the symptom looks like a broken image cache rather than a wrong header.

**The policy is report-only by default, and both clusters enforce it.** A wrong policy is a blank page rather than a warning, so a new environment starts
with the warning. It enforces after somebody loads every route family, in both locales and both themes, with the browser console open and sees zero
violations ([#854](https://github.com/enorm-labs/event-junkie/issues/854)). Each cluster's `HelmRelease` sets
`ingress.securityHeaders.contentSecurityPolicy.reportOnly: false`. The chart default is untouched.

**It is written twice, and `scripts/csp-parity.sh` is the gate.** The chart sends the header to a visitor. `events-frontend/scripts/csp.ts` applies the same
policy to `npm run preview`, which is the server Playwright runs against on CI. The script also recomputes the `script-src` hash from `index.html`, because an
edit to that script blocks it and the only symptom is a light-mode flash.

**Not needed here:** a service mesh (two services), Falco (no capacity to respond to its findings), and OPA/Kyverno. PSA covers the realistic cases at a
fraction of the effort.

**`flux-system` has no default-deny, deliberately.** Its three `allow-*` policies come from `gotk-components.yaml`. They permit and nothing denies, so they
document intent and enforce nothing. Adding a deny there is the one case where getting it wrong cannot be fixed by a commit. A controller that cannot reach
Git, the OCI registry or the API server cannot apply the change that would relax the rule. The recovery is manual `kubectl`. That is a worse trade than in a
namespace whose failure costs metrics (#662).

**The Pod Security Admission level per namespace**, which is item 5 and is the part a single label never covered:

| Namespace                        | `enforce`        | Why                                                                                               |
| -------------------------------- | ---------------- | ------------------------------------------------------------------------------------------------- |
| `event-junkie`                   | `restricted`     | the chart's workloads were built to it (#426, #448)                                               |
| `cert-manager`                   | `restricted`     | verified against the pinned v1.21.1 render — three Deployments and the startupapicheck Job        |
| `flux-system`                    | `restricted`     | verified against the pinned `gotk-components.yaml` — all four controllers                         |
| `default`                        | `restricted`     | nothing runs there, and enforcing is what stops it becoming somewhere things do                   |
| `observability`                  | `restricted`     | verified by a server dry run of the label on both clusters, once the agent had moved out (#709)   |
| `observability-agent`            | **`privileged`** | the collector agent DaemonSet mounts `/`, `/var/log` and `/var/lib/docker/containers` — see below |
| `kube-system`                    | **exempt**       | k3s's own components need host mounts and privileged pods; a blanket sweep breaks the cluster     |
| `kube-node-lease`, `kube-public` | **exempt**       | no pods, ever. Labelling them buys nothing and adds two objects Flux would then own               |

**`observability-agent` enforces nothing, and its `audit`/`warn` labels are the point.** `hostPath` is a restricted field in `baseline` as well as
`restricted`, so no enforcing level admits the collector agent. Rejecting it means losing every log line in the cluster. PSA has no per-workload exemption, so
the agent has a namespace to itself (#709): one DaemonSet, one ServiceAccount, no credential. `observability` then enforces `restricted` around OpenObserve,
the gateway, the exporter and the bridge. What the agent's namespace does carry is `audit: restricted` and `warn: restricted`. They record every violation
without rejecting it. The agent itself is named on every restart, by design. Anything else added there arrives with its violations named too.

**The dry run is the check, not the label.** `kubectl label --dry-run=server --overwrite ns observability pod-security.kubernetes.io/enforce=restricted`
names every running pod the level would reject. Before #709 it named three. Two of them, the gateway and OpenObserve, were fixed by values rather than by
moving: `allowPrivilegeEscalation: false`, `capabilities.drop: ALL` and a `RuntimeDefault` seccomp profile. Re-run it before bumping either chart.

Two things worth having written down before touching items 2 or 5:

- **`createNamespace: true` cannot carry a PSA label.** It creates a bare namespace, and PSA is enforced _by namespace label_. A namespace that exists is
  therefore not a namespace that is governed, and nothing about the cluster looks wrong. The namespace is its own manifest in each `deploy/clusters/<env>/`. `enforce`
  is pinned to an `enforce-version`, so a cluster upgrade cannot tighten the profile under a running release. `scripts/cluster-assertions.sh`
  enforces the pairing: a release with `createNamespace: true` and no declared Namespace fails the gate (#604).
- **A pod's first packet can leave before the CNI programs the policy that permits it.** k3s's policy controller populates its ipsets from pod labels
  asynchronously. A short-lived pod that connects milliseconds after starting can therefore be denied by a rule that is entirely correct. Measured on k3d, the
  chart's `helm test` hook failed with `curl: (7) … after 0 ms`, and the identical request two seconds later returned 200. It matters more than it sounds, because Flux
  runs that hook with `remediateLastFailure: true`. **A flaky test rolls back a deploy that was fine**, so the hook retries. Anything else added later that
  connects immediately on start needs the same treatment.

### 8.1 Admin access — WireGuard, because `admin_cidr` alone does not survive real life

**The problem with an IP allowlist is not that home addresses rotate. It is that work does not all happen at home.** A hotspot, a café, an office, a train and a
VPN each give a different public address. An `admin_cidr` locked to one of them means a `tofu apply` after every move. It also means no access at all
from anywhere unplanned, including the places where emergency access is most likely to be needed.

|                         | Firewall              | Reachable by                                           |
| ----------------------- | --------------------- | ------------------------------------------------------ |
| `80`, `443`             | Open to the world     | Everyone. It is a public website                       |
| `51820/udp` (WireGuard) | **Open to the world** | Anyone may send packets; only a valid key gets a reply |
| `22` (SSH)              | **Tunnel only**       | You, from any network, at a fixed VPN address          |
| `6443` (k8s API)        | **Tunnel only**       | Same                                                   |

**Opening the WireGuard port to the world is not a weakening — it is the point.** WireGuard does not reply to unauthenticated packets _at all_: without a valid
key, the port is indistinguishable from a closed one to any scanner. It is a far better public-facing surface than SSH, which announces itself, its version and
its willingness to negotiate to anyone who connects.

**Run it on the host via cloud-init, not in the cluster.** Emergency access must not live inside the thing that might be broken — a WireGuard pod is useless
precisely when k3s is the problem.

**`admin_cidrs` still exists, with a narrower job.** The very first `apply` happens before WireGuard is running, so the firewall needs to admit _somewhere_ long
enough to bring the tunnel up. Behind a corporate HTTP proxy it needs **two addresses, not one**: `ifconfig.me` reports the proxy's egress, while SSH and
WireGuard arrive unproxied from another.

```sh
ADMIN="[\"$(curl -s -4 https://ifconfig.me)/32\",\"$(dig -4 +short myip.opendns.com @resolver1.opendns.com | tail -1)/32\"]"
infra/apply.sh production -var "admin_cidrs=$ADMIN"
```

**Force IPv4 on both.** `curl -s https://ifconfig.me` can return an IPv6 address, which makes the `/32` meaningless, and the unforced `dig` can return
nothing at all. After the first apply this is break-glass rather than daily-use, and it can be tightened or removed.

**The fallback below the fallback is Hetzner's browser console** — VNC to the server regardless of firewall, WireGuard or SSH state. It is the reason none of
this is unrecoverable, and it is worth logging into once _before_ you need it.

### 8.2 Keeping the servers patched

**You do not need to `apt update && apt upgrade` after logging in.** cloud-init runs both on first boot, and `unattended-upgrades` takes over from there.
The daily timer applies security updates without anyone deciding to.

Three things that are _not_ automatic:

|                      | Why not                                                                                         | What covers it                                                                                                              |
| -------------------- | ----------------------------------------------------------------------------------------------- | --------------------------------------------------------------------------------------------------------------------------- |
| **Reboots**          | On a single-node cluster an unannounced 04:00 reboot is an outage nobody scheduled              | A deliberate reboot. `ej-reboot-pending` fires once `/var/run/reboot-required` is three days old (#419)                     |
| **k3s**              | Not apt-managed — installed pinned from `get.k3s.io`, and restarting it disrupts every workload | `node-pin-reminder.yml` opens an issue when `k3s_version` falls behind. Take it in place — [K3S_UPGRADE.md](K3S_UPGRADE.md) |
| **Container images** | The applications' libraries come from their images, not the host's apt                          | Rebuild in CI, with Trivy scanning the result — §8 item 11                                                                  |

**[CLUSTER_BOOTSTRAP.md](CLUSTER_BOOTSTRAP.md#rebooting-a-node) § Rebooting a node is the reboot procedure.** It gives the order of the nodes and the
checks after each one.

**A reboot does not update k3s.** It is installed at a pinned version and comes back on the same one. Only `k3s_version` moves it, and nothing else here can see a
release. That is what the weekly reminder is for — see
[ADR-024](../adr/ADR-024_DEPENDENCY_UPDATE_BOUNDARY.md).

**Moving it does not replace the node.** `servers.tf` ignores `user_data` (#4129). The plan only warns that the node booted an older one. k3s upgrades in
place through the same installer the node booted with. [K3S_UPGRADE.md](K3S_UPGRADE.md) is the cheap path, and it is the one to take unless a rebuild is happening anyway.

**The trap worth knowing about is `needrestart`.** It decides whether a service running an updated library actually gets restarted, and its default is
interactive. Run non-interactively from `unattended-upgrades`, that silently falls back to _list only_. The result is a machine that reports itself fully
patched while every running process still has the old library mapped. `harden.sh` therefore sets `$nrconf{restart} = 'a'`, so a patched library takes effect
within the hour rather than at the next reboot. It adds three exclusions to Ubuntu's own list, because restarting them cuts every connection on the node: k3s,
`systemd-networkd` and PostgreSQL (#2318). A `systemd` upgrade still restarts `systemd-networkd` through the package itself, and the R2DBC pools of the BFF and the importer absorb that reset (#3383). The excluded services wait for the next reboot, and the timer below says when one is waiting. **Add keys to `$nrconf{override_rc}`, never assign it a new hash**: that
replaces Ubuntu's exclusions, `dbus` and the apt units among them.

**What tells you a reboot is pending, since nobody logs in for weeks at a time** ([#419](https://github.com/enorm-labs/event-junkie/issues/419)). On every
node `harden.sh` installs `prometheus-node-exporter` bound to the private address, textfile collector only. A timer (`ej-patch-state.timer`, every ten
minutes) writes three ages. `node_reboot_required_age_seconds` is the age of `/var/run/reboot-required`, or 0 when it is absent.
`node_service_restart_pending_age_seconds` is the time since `needrestart -b -r l` first listed a service it did not restart, or 0 when it lists none.
`node_unattended_upgrades_last_run_age_seconds` is the age of the updater's stamp file, or of the timer's first run when that is later. The image ships the stamp weeks old, so without the second date a new node fires at once (#4181). The collector gateway scrapes both nodes on 9100: `prometheus/nodes`
in `collector.yaml`, one target per node in each cluster's `kustomization.yaml`. Three rules in `deploy/alerts/gen_alerts.py` read them: `ej-reboot-pending`
and `ej-service-restart-pending` at three days, `ej-patching-stalled` at two. A fourth, `ej-patch-state-missing`, fires when a node's 9100 target is down for
30 minutes. The other three are silent for a node with no series (#4141). Three days of grace, because the flag appears after most kernel updates. An immediate alert is one that gets
muted. Both route where every other rule does: a mail to `alerts@` and a row in `alert_history`. A kernel CVE with no reboot is otherwise indistinguishable from
being patched.

Live nodes do not get a `harden.sh` change by themselves. [CLUSTER_BOOTSTRAP.md](CLUSTER_BOOTSTRAP.md) § Applying a `cloud-init` fix without rebuilding
carries the hand-apply block for this one.

### 8.3 What the hardening guides changed

Three guides were worked through: [k3s CIS hardening](https://docs.k3s.io/security/hardening-guide),
[k3s secrets encryption](https://docs.k3s.io/security/secrets-encryption), and Hetzner's
[Ubuntu server security tutorial](https://community.hetzner.com/tutorials/security-ubuntu-settings-firewall-tools).

**Taken, and now in `k3s.sh` and `harden.sh`:**

|                                                                                                       |                                                                                                                                                         |
| ----------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `protect-kernel-defaults: true` plus `/etc/sysctl.d/90-kubelet.conf`                                  | The flag makes the kubelet **exit** if those four kernel parameters differ from its defaults, so the sysctls are a prerequisite rather than a companion |
| `secrets-encryption-provider: secretbox`                                                              | The default `aescbc` gives confidentiality with **no integrity**; secretbox is authenticated. Available since v1.33.0+k3s1                              |
| `enable-admission-plugins=NodeRestriction`                                                            | Stops a compromised kubelet editing other nodes or claiming pods it does not run                                                                        |
| `streaming-connection-idle-timeout=5m`, restricted `tls-cipher-suites`, `terminated-pod-gc-threshold` | Cheap, no behavioural cost                                                                                                                              |
| `PubkeyAuthentication yes`                                                                            | Already the default; stating it means a future OS default change cannot quietly weaken it                                                               |

k3s configuration lives in `/etc/rancher/k3s/config.yaml` rather than `INSTALL_K3S_EXEC` flags, because the hardening guide is written in terms of that file.
A future item can then be pasted in and diffed, rather than translated.

**One kubelet setting is there for disk space, not for hardening.** `image-gc-high-threshold=70` starts the deletion of unused images at 70 % disk use, and
`image-gc-low-threshold=60` stops it at 60 %. The default start is 85 %, the point where `ej-node-disk-filling` fires. A rollback to a deleted version pulls
its images again.

**Still deferred**, and to be rehearsed on k3d before production sees them. API server audit logging needs an `audit.yaml` policy. `EventRateLimit` and
PSA-by-default both need an `admission-control-config-file`. Each adds a file whose typo prevents the API server from starting.

**Rejected from the Hetzner guide, with reasons, so they are not proposed again.** It is a good tutorial for a server with SSH open to the internet. Ours is not
that server:

- **Moving SSH to port 2222** — it defends against bots scanning port 22. Ours does not answer on 22 _at all_ from the internet. The tunnel is the only path.
  Moving a closed port would trade a real property for the appearance of one, and break every runbook.
- **`ufw`** — the Hetzner Cloud firewall already denies by default at the network edge, before packets reach the host. Layering `ufw` on top of the iptables
  rules k3s manages is also a known way to break pod networking. The one place it would help is a compromised k3s node reaching PostgreSQL. Any rule
  set would have to allow that anyway.
- **fail2ban** — it bans repeated password failures. `PasswordAuthentication no` means there are none.
- **rkhunter / chkrootkit / AIDE** — the same argument that rejects Falco. A detection tool nobody has the capacity to respond to produces alert fatigue, not
  security. Revisit when someone is on call.
- **2FA via `libpam-google-authenticator`** — an SSH key held on a laptop _plus_ a WireGuard key is already two independent factors. An interactive prompt
  would also break `ssh` in scripts.
- **`apt update && apt upgrade` as a routine** — §8.2: a manual habit is worse because it depends on remembering.

---

## 9. Local testing

Everything below the cloud layer can be exercised without spending money — `/k3d-rehearsal` is the scripted version:

- **k3d** runs the chart, the images, ingress, cert-manager with a self-signed issuer, NetworkPolicies and the observability stack.
  `deploy/charts/event-junkie/values-k3d.yaml` is the values file for it.
- **Flux runs on k3d too**, pointed at the same repository, and this is the part most worth rehearsing. Reconciliation timing, what a failed `HelmRelease`
  looks like, and whether the test hooks actually roll back.
- **What the chart's own gate does and does not prove.** `helm lint --strict`, `helm template`, `flux schema validate` and `helm unittest` with
  `scripts/cluster-assertions.sh` all run in CI on every change to `deploy/`. All four are pure functions of the working tree. They prove the chart parses
  and matches the API schemas. They also prove it does not do a specific list of wrong things. No ingress path reaching the importer
  or `/actuator`, no floating image tag, no selector carrying a label that changes between releases, no hardcoded namespace. They prove **nothing** about whether a pod starts, a
  probe passes or a connection string resolves. The assertions exist because `lint` and schema validation both pass on a chart that is well-formed and wrong.
  They exist too because the selector-label failure they catch does not surface until the _second_ release. That is after the first one already looked like a
  success.
- **`tofu validate` and `tofu fmt`** run without credentials. `tofu plan` needs a token.
- **What cannot be tested locally:** cloud-init, the firewall rules, real Let's Encrypt issuance and DNS. Those are staging's job, and the reason ADR-012
  insisted staging was worth its cost.

---

## 10. Three things nobody needs, and why

**OpenSearch — no, and probably never.** PostgreSQL full-text search is genuinely enough here. `tsvector` plus a GIN index handles tens of thousands of events with
room to spare. `pg_trgm` covers fuzzy venue and artist matching, and `unaccent` handles the German. Against that, OpenSearch is a second JVM wanting 2 GB
minimum, a second datastore to back up, and a second thing to keep in sync. **Revisit when** search-quality complaints arrive that are demonstrably ranking
problems rather than data problems, or when the corpus passes roughly a million documents.

**Apache Superset — no, and the alternative is already in the stack.** Superset is Python, Celery, Redis and its own metadata database, so call it 1.5–2 GB. It does
something **Grafana does with a PostgreSQL datasource for ~200 MB**, and OpenObserve's own dashboards cover the operational half already. If business
dashboards over the events data become a real need, add Grafana pointed at the primary. Keep the query load away from the BFF's connection pool.

**Local LLM / Ollama — no, and this one is not close.** A useful model needs a GPU. On CPU a 7B model wants ~8 GB to itself and produces single-digit tokens per
second. There is also no use case. Genre normalisation, artist-name disambiguation and event deduplication are all handled by deterministic code
(`GenreNormalizer`, `ArtistNameMapping`, `EventFieldMapping`) that is testable, debuggable and free. **Revisit when** a specific problem appears that
deterministic code demonstrably cannot solve — and evaluate a small purpose-built model or a metered API call _first_.

---

## 11. Background and history

None of this is needed to operate the platform. It is here so the same ground is not re-covered.

**Why Flux and not ArgoCD or plain Helm from CI.** Plain Helm was chosen first and withdrawn, because `helm upgrade` from GitHub Actions requires the runner to
reach the Kubernetes API on 6443. Allowlisting GitHub's runners is arithmetically impossible: GitHub publishes **7,297 CIDRs** for Actions (5,658 IPv4) against
a Hetzner firewall's **500 effective rules**. Off by a factor of fourteen, and the list changes.

The remaining push-based options were all worse:

- 6443 open to the internet
- Tailscale — a US SaaS in the deploy path, against the posture the Cloudflare removal established
- a hand-rolled tunnel inside a runner
- a self-hosted runner on the node, ruled out outright. GitHub warns against self-hosted runners on **public** repositories, where a fork PR can execute
  arbitrary code on what would here be the production node.

ArgoCD does the same job as Flux for ~1.2 GB against ~300 MB, and the only thing it adds is a UI. On
an 8 GB node with two JVMs, that difference was the difference between fitting and not.

**Why the nodes are x86 and not ARM.** The design was ARM (`CAX`) from the start. The development laptop is arm64, GitHub's arm64 runners are free for
public repositories, and every component publishes arm64 images. It was abandoned because **ARM cannot be bought in `eu-central` at all**. `cax11` and `cax21`
were refused with `unsupported location for server type` in `fsn1`, `nbg1` and `hel1` alike, across ten days and many attempts. By then it was also the more
expensive plan. `cx33` + `cx23` is €16.63/month against `cax21` + `cax11`'s €19.61, for the same cores, memory and disk. Multi-arch images keep the door open.
Moving back is a rebuild of both nodes, because Hetzner cannot rescale across architectures. The plan renders a tidy in-place update that the API refuses
partway through the apply.

**Hetzner's capacity API cannot be trusted in either direction.** It advertises types it will not sell _and_ omits types it will. `cx33` was absent from
`nbg1`'s `available` list on a day it was successfully ordered there. Twenty minutes after two successful orders, the endpoint reported `cx33` as
`UNAVAILABLE anywhere in eu-central`. That is why `check-capacity.sh` grew a `--probe` mode which places a real order and deletes what it gets. **Only placing
an order settles it** — refusals are free and return in 0.1s. Two refusal codes, and they are not the same news. `resource_unavailable` means supported here
but out of stock, and it may resolve. `unsupported location` never has.

**The staging OOM.** Staging ran a `CPX22` (2 vCPU / 4 GB), chosen because it was the only thing orderable at the time, not because it was sized. A global OOM
killed OpenObserve, load reached 99 on two cores, and the API server flapped for half an hour. The `CX33` that replaced it is twice the node for less than half
the bill, and it restored spec parity with production.

**The commit-status provider that was deleted rather than fixed** is described in §3.1. It was configured first, on the assumption that a commit status was the
baseline and the dispatch route the optional extra. The HelmRelease/OCIRepository pairing makes it impossible, so it was removed.

**GitHub Environments were once a Phase A prerequisite.** At that point CI held a `KUBECONFIG` that environment secrets would scope, and an approval gate
would protect. Flux removed the credential, so both reasons went with it. That is why they exist today as a read-only history and nothing more.

**Two notes on environments that survive**, for anyone who does reach for protection rules. Do not enable _prevent self-review_. As sole maintainer it locks the
environment permanently, and the failure is confusing: the approval UI appears and then refuses. And environment secrets and protection rules are
public-repo-only on Free/Pro/Team plans. This repository is public, so they are free, and going private would need a paid plan.

**`hetzner-k3s` and the autoscaling tutorial.** [`vitobotta/hetzner-k3s`](https://github.com/vitobotta/hetzner-k3s) is a good tool and does HA control planes
and autoscaling well. It is deliberately not used, because it owns the cluster lifecycle. Adopting it means adopting its abstractions rather than OpenTofu's,
and ADR-012's portability argument applies to the infrastructure layer too. The same reasoning rules out the community tutorial's `cluster-autoscaler`, because
there is nothing to autoscale on a fixed single node. Do borrow their k3s flags and firewall rules. Do not adopt their control plane.

**Staging was originally going to be password-protected** with a Traefik `basicAuth` middleware. At that point there was no VPN in the design, and an IP
allowlist could not follow you between networks. WireGuard made staging _unreachable_ instead, which is strictly better. It removed three problems the
basic-auth design had to work around, including the basicAuth-versus-ACME trap, which was the single most likely afternoon-loser in that design.
