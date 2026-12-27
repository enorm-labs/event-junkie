# Operating OpenObserve

Logs, metrics and dashboards, on both clusters. **Getting in is [CLUSTER_ACCESS.md](CLUSTER_ACCESS.md) §6b** — port-forward and the root credentials. This
page is what to know once you are in, and what to do when it misbehaves.

**Two instances, not one**, and they share nothing but a bucket. Each holds its own root credential, metadata DB and copy of the rules. So every command
below takes a `--context`, and against the other cluster each one is wrong. Where a value differs, §Two instances has it.

Why OpenObserve at all, and what the alternatives cost, is [ADR-015](../adr/ADR-015_OBSERVABILITY_STACK.md). This page assumes that decision and does not
re-argue it.

## The short version

```sh
kubectl --context event-junkie-staging -n observability \
  port-forward svc/openobserve-openobserve-standalone 5080:5080     # then http://localhost:5080/
flux --context event-junkie-staging get helmrelease openobserve -n flux-system
scripts/o2-query.sh staging sweep                                  # the last day's errors, warnings, events and alerts; /log-check
scripts/o2-query.sh production traffic --hours 336                 # page loads and sessions per day, for all 14 days kept; /traffic
scripts/o2-query.sh production renderers --hours 24                # which crawlers run the SPA, and so must leave the sessions
scripts/o2-query.sh production accounts --hours 336                # accounts, sessions, follows; sign-ins per day; /traffic
```

The production forms are the same commands with `--context event-junkie-production`, over that cluster's tunnel (`10.10.0.1`, CLUSTER_ACCESS.md §Two
environments). Both tunnels can be up at once, so the context is the only thing that says which store answered.

- **Cost tracks the number of metric _names_, not the volume.** A thousand idle names is expensive. §The one thing that will bite you.
- **The metadata DB dies with the node.** Dashboards and alerts live in git and are pushed by hand after every rebuild.
- **Changing the Secret restarts nothing**, and both `flux reconcile` and `rollout status` report success anyway.
- **Both clusters, one bucket**, each under its own key prefix. Nothing writes at the root any more. §Two instances.
- **A new instance takes a new prefix**, `<env>-<n>/`, and the old prefix expires as a whole. §Changing the prefix.

## The shape of it

|              |                                                                                                                                                             |
| ------------ | ----------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Chart        | `openobserve-standalone`, pinned to one version on both clusters. A major goes to staging first and holds a night there                                     |
| Mode         | `ZO_LOCAL_MODE=true` — **single-node, not single-disk**. The flag chooses standalone-vs-cluster; storage is the line below it                               |
| Storage      | `ZO_LOCAL_MODE_STORAGE=s3` → `event-junkie-o2` in `fsn1`. The corpus is in the bucket                                                                       |
| Key prefix   | `ZO_S3_BUCKET_PREFIX` — `production-2/` and `staging/`. A new instance takes the next generation. **Changing it needs the PVC wiped**, §Changing the prefix |
| Local disk   | A 5 GB PVC for the write-ahead log, cache and metadata DB — **not** the corpus                                                                              |
| Retention    | `ZO_COMPACT_DATA_RETENTION_DAYS=14`                                                                                                                         |
| Ingestion    | The OTel collector gateway, over OTLP. Nothing writes to it directly                                                                                        |
| Environments | **Both**, since [#880](https://github.com/enorm-labs/event-junkie/issues/880). Separate instances, one shared bucket                                        |

### Two instances, and where they differ

|                       | Staging                                                      | Production                                                                                                      |
| --------------------- | ------------------------------------------------------------ | --------------------------------------------------------------------------------------------------------------- |
| Bucket keys           | `staging/` (`ZO_S3_BUCKET_PREFIX`)                           | `production-2/` (`ZO_S3_BUCKET_PREFIX`)                                                                         |
| S3 credential         | the OpenObserve keypair, shared with production              | the same; it still reaches every bucket                                                                         |
| Alert destinations    | `record-only` into `alert_history`, and `email` to `alerts@` | the same                                                                                                        |
| Signal bridge         | deployed, unregistered, not a destination                    | **not deployed** — the Signal route: deferred ([#1812](https://github.com/enorm-labs/event-junkie/issues/1812)) |
| `ZO_SKIP_SSRF_CHECKS` | set, for the bridge                                          | **not set** — nothing in-cluster to allow                                                                       |
| SMTP                  | port 587 to `mail.your-server.de`, `openobserve-smtp` Secret | the same                                                                                                        |
| Database metrics      | `postgres-exporter` → the k3s node                           | `postgres-exporter` → the dedicated node, `10.0.1.21`                                                           |

**Why one bucket rather than two.** The same separation `s3://event-junkie-backups/<environment>/` and the images bucket already make. It keeps one
lifecycle backstop covering both, which is what [LEGAL.md](../LEGAL.md) §7.5 rests on when a compactor stops running.

### Changing the prefix

**The file list stores keys relative to the prefix, so the prefix cannot be changed on its own.** Staging held the bucket root for months because nobody
answered that question against a live store. The first production instance answered it. It ran `ZO_S3_BUCKET_PREFIX: "production/"` and still recorded
`files/default/metrics/<name>/…` in its own logs, identical in form to what a prefix-less instance records. The prefix is applied at the S3 client, below
the file list.

**So editing the value alone points every indexed Parquet at a key that does not exist.** The corpus goes unreadable while new ingest carries on normally —
it fails while looking healthy, which is the worst shape available. The value moves only together with a wipe of the PVC that holds the file list:

```sh
kubectl --context event-junkie-staging -n observability delete statefulset \
  openobserve-openobserve-standalone --cascade=orphan
kubectl --context event-junkie-staging -n observability delete pod \
  openobserve-openobserve-standalone-0
kubectl --context event-junkie-staging -n observability delete pvc \
  data-openobserve-openobserve-standalone-0
flux --context event-junkie-staging reconcile helmrelease openobserve -n flux-system --force
```

**`--force` is the word that matters, and leaving it out costs an outage.** A plain `flux reconcile helmrelease` re-evaluates the release, finds the stored
revision already equal to the desired chart and values, and does nothing. It then prints `applied revision 1.0.1` and exits 0.

Drift detection would notice the missing StatefulSet. It is not enabled on either cluster — `spec.driftDetection.mode` is unset. So nothing puts the
workload back. The Service keeps answering with `ENDPOINTS: <none>`, and the collectors retry into it. Measured on 2026-09-01: four minutes of refused
ingest, which began with a success message.

**The pod restarts on its own when the prefix changes**, so the broken window opens before you reach the commands. The chart puts a `checksum/config`
annotation on the pod template, and a ConfigMap change therefore rolls the StatefulSet. This is the opposite of the Secret behaviour in §Credentials below.
The two are easy to conflate: the Secret reaches the pod through `envFrom` with nothing watching it, and the ConfigMap is in the checksum.

Then re-apply both, because they are metadata and metadata was on that PVC:

```sh
cd deploy/dashboards && ./apply.sh
cd deploy/alerts && ./apply.sh
```

Expect one burst of `ArrowJsonEncodeError` a few seconds after boot. The Arrow schema for a stream is still being inferred while its first rows arrive. It
resolves on the retry and does not recur. Seen once on 2026-09-01: four lines in one second, and none after.

**The bucket holds the live prefixes of both clusters, a retired prefix while a `retire-*` rule empties it, and the orphaned `files/` root corpus.** One other object,
`o2_test/check.txt`, was a 19-byte connectivity probe from the ADR-015 setup. It was deleted on 2026-09-01, so the check above has no known exception.
Its metadata showed `rule-id="backstop-expiry"`. That is the useful part: the 90-day lifecycle rule covers the whole bucket, not only the corpus.

**No compactor ever deletes the old objects.** Retention marks entries in the instance's own file list, and only those objects are removed. It never
lists the bucket. A rebuilt instance starts with an empty file list, so its predecessor's Parquet is orphaned. The 90-day backstop would clear it, but
the privacy notice promises 14 days (LEGAL.md §7.5, #4302).

**So a new instance takes a new prefix, and the old prefix expires as a whole.** The prefix carries a generation: `production/` and `staging/` are the
first, then `production-2/`, `production-3/` and so on. A rebuilt instance has an empty PVC anyway, so the new prefix costs nothing at that moment.

1. The PR that builds or switches to the new instance sets the next `ZO_S3_BUCKET_PREFIX`. For the second pair, that is the switch PR.
   `scripts/cutover.sh <env> prepare` then wipes the new instance's PVC in its `logs` step. It refuses a switch PR that keeps the old prefix. For a
   rebuild in place, merge the new prefix just before the apply. The running instance then restarts on a prefix that its file list does not match.
   Its console can show no data until the rebuild.
2. When nothing can write to the old prefix any more, add a rule to `minio_s3_bucket_lifecycle.o2` in `infra/bootstrap/storage.tf`. For the second
   pair, that is after `finish`, because `rollback` needs the old instance until then:

    ```hcl
    rule {
      id     = "retire-production"
      status = "Enabled"

      filter {
        prefix = "production/"
      }

      expiration {
        days = 14
      }
    }
    ```

    Put it after `backstop-expiry`, because the server returns the rules sorted by id. Each object expires 14 days after it was written, and the
    last one was written before the cutover.

3. After 15 days, list the old prefix. It must be empty. Then remove the rule.

The history lost is at most a fortnight, as before.

**The metadata DB is on that PVC, which means it dies with the node.** Users, dashboards and saved views are metadata. The data is not. A rebuild therefore
comes back with an empty console and a full bucket. That is why the root password can be regenerated freely: the Secret re-seeds it at first boot. It is
also why dashboards live in git rather than in the tool.

## The one thing that will bite you: streams, not rows

**OpenObserve partitions its in-memory table per stream, and a stream is a metric _name_.** Cost tracks the number of distinct names, not the volume of data
under them. A thousand near-idle metric names is expensive. A million samples of one name is cheap.

This is not academic. On 2026-08-21 staging stopped accepting data for three hours:

```
ERROR openobserve_core::metrics::otlp: ingestion error: Error# MemoryTableOverflowError
-> HTTP 503 to the collector, which retries with backoff and then drops
```

**It reads like a memory limit and is not one.** The pod was overflowing at ~700Mi of a 1536Mi limit. Raising the limit bought three minutes. What fixed it was
deleting 362 idle `pg_*` streams that `postgres-exporter` was producing for one metric anybody queries — 60% of all ingestion ([#624](https://github.com/enorm-labs/event-junkie/issues/624)).

**So when ingestion misbehaves, count streams before you touch memory.** The residual is [#625](https://github.com/enorm-labs/event-junkie/issues/625).

## What is filtered, and why each rule exists

Everything is dropped at the **collector gateway**, not at OpenObserve — `deploy/clusters/base/collector.yaml`, processor `filter/drop_infrastructure_noise`.
One file serves both clusters since [#953](https://github.com/enorm-labs/event-junkie/issues/953), so a rule added here reaches each of them.
`openobserve.yaml` and `observability-netpol.yaml` are still copies, and a rule added to one of those does still miss the other.
Dropping at the edge means the bytes never cross the network and never occupy a memtable slot.

| Rule                                                                           | Why                                                     | Issue |
| ------------------------------------------------------------------------------ | ------------------------------------------------------- | ----- |
| `^(go\|rest_client\|workqueue)_`                                               | Go runtime and Kubernetes client-library internals      | #615  |
| `apiserver_request_duration_seconds`                                           | The single biggest stream in the system                 | #615  |
| `controller_runtime_reconcile_time_seconds`, `gotk_reconcile_duration_seconds` | Controller histograms nothing queries                   | #615  |
| `^otelcol_.*_batch_send_size$`                                                 | The collector measuring itself, at histogram resolution | #615  |
| `^pg_` except an allowlist                                                     | 362 streams for one queried metric                      | #624  |

**`process_` is deliberately absent**, and that is a correction rather than an oversight. It is a mixed namespace, where the Go Prometheus client and Micrometer both
publish. A prefix drop silently took five of the BFF's and importer's own metrics with it
([#616](https://github.com/enorm-labs/event-junkie/issues/616)).

**Adding a rule:** edit the values, then validate before merging. An OTTL syntax error takes the gateway down, and the gateway is the only thing shipping
anything:

```sh
docker run --rm -v "$PWD:/cfg" otel/opentelemetry-collector-contrib:0.138.0 validate --config=/cfg/minimal.yaml
```

Extract the rules into a minimal config first. The HelmRelease values are not a collector config.

## Traffic: requests, not visitors

`scripts/o2-query.sh <env> traffic` counts the site's traffic per day, from two logs. Nothing in either log identifies a visitor. So the script gives
upper bounds, not a visitor count. Counting unique visitors needs new processing, and [Privacy & GDPR](../../AGENTS.md#privacy--gdpr--re-check-when-infrastructure-or-features-change)
makes that a product decision.

```sh
scripts/o2-query.sh production traffic --hours 336 | jq '.totals'
scripts/o2-query.sh production traffic --hours 336 | jq -r '.days[] | [.day, .frontend.page_loads, .bff.sessions] | @tsv'
```

| Column                          | What it counts                                                                                                                                                               |
| ------------------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `frontend.page_loads`           | nginx answers 200 to a GET for an HTML route from a browser user agent, less the agents in `CLOAKED_RENDERERS` and `direct_details`. Scanners and Lighthouse desktop stay in |
| `frontend.direct_details`       | Direct loads of a detail page from desktop Chrome, counted as a crawler's                                                                                                    |
| `frontend.in_burst`             | Lines in an hour with over `burst_threshold` (600) lines not from a crawler or own monitoring. DAST runs cause these                                                         |
| `frontend.own_monitoring`       | Better Stack, Lighthouse, headless Chrome, the injector and the `node` health check                                                                                          |
| `frontend.crawlers`             | Search and AI crawlers that name themselves                                                                                                                                  |
| `frontend.rendered_by_crawlers` | Pages that a crawler in `RENDERERS` or `CLOAKED_RENDERERS` fetched, and `direct_details`. It runs the SPA on them, so they also call the BFF                                 |
| `bff.meta`                      | `/api/meta` calls. The SPA calls it once when it starts                                                                                                                      |
| `bff.named_crawler_meta`        | `/api/meta` calls whose `clientkind` is not `browser`. They are not in `bff.sessions`                                                                                        |
| `bff.sessions`                  | `bff.meta` less the calls in a renderer's window, scaled up for the seconds the windows cover                                                                                |
| `bff.night_sessions`            | `bff.sessions` from 00:00 to 04:00 UTC. A steady count here is a renderer not yet in the list                                                                                |
| `bff.lists`                     | List and search calls. Only the SPA makes them                                                                                                                               |
| `bff.details_by_people`         | Detail calls less one per detail page that a renderer fetched and one per detail page a non-person agent fetched                                                             |
| `bff.images`                    | Image calls. Rendered pages from crawlers are still in this count                                                                                                            |

**nginx sees only the first page of a visit.** The SPA changes pages in the browser, so later pages reach only the BFF. That is why `bff.sessions` and
`bff.lists` are the better signal of use.

**Crawlers that run the SPA are subtracted from `bff.sessions`.** A crawler that names itself is left out by the BFF line's `clientkind` (#4783).
A crawler that sends a browser agent reads `browser`, and rows before #4783 read null, so for those the script matches by time. Each crawler in
`RENDERERS` has a window: the seconds after its page load in which its SPA calls the BFF. A `/api/meta` call inside a window is the crawler's. A
person's call inside a window is lost too, so each hour's remainder is divided by the share of the hour that no window covers.

**Find a new renderer with `renderers`.** The injector calls the detail endpoint once for each detail page that nginx serves. A second call for the
same slug within 60 seconds comes from the SPA. `renderers` counts these per agent and gives the 5th to 90th percentile `delay`. An agent with a high
`share` and `subtracted: false` is a candidate for `RENDERERS`, with `delay` as its window. Use `--hours 24`: a short window misses slow crawlers.

**A high `share` alone does not prove a renderer.** The second call can come from another crawler that read the same slug within the 60 seconds.
Check the agent's `/api/meta` calls before you add an entry. Count the `browser` calls in the seconds after its page loads, and compare that count
with the number that chance gives. If the two are close, add nothing: the window would remove real visitors.

**A crawler that sends a browser agent goes into `CLOAKED_RENDERERS`, by its whole agent.** It works only for an agent that no visitor sends. The
match is exact, so a new version string in the agent stops it, and `night_sessions` rises again. `renderers` lists each cloaked agent in full, so its
window is measured like the others. The `/traffic` skill, Step 2, shows how to find such an agent.

**A crawler that rotates agents that visitors send is matched by its page load** (#7102). `DIRECT_DETAIL` holds the match. It is an event, artist,
venue or promoter page loaded with no query, or the sign-in link of such a page (`/sign-in?next=…`). The load has no referrer and comes from Chrome
on a Mac or on Windows. The version does not matter, because the crawler follows Chrome's releases. Its window is 0 to 5 seconds.

**The crawler also loads the sign-in links of the RSVP, report and follow buttons.** It ignores the `robots.txt` rule and the `nofollow` on them.
Each load starts the site, so it counted as a session until the match took it.

**This match also removes a few visitors.** A person who opens a shared link in desktop Chrome can send no referrer either. From 2026-12-09 to
2026-12-15, before the crawler came, 9 to 19 page loads a day matched. `frontend.direct_details` says how many loads the match took. If the crawler starts to send a referrer,
the match stops and `night_sessions` rises again.

| Renderer                     | Pages a day | Share rendered | Window (s) |
| ---------------------------- | ----------- | -------------- | ---------- |
| AhrefsBot                    | 5,700       | 99%            | 0–1        |
| ShapBot                      | 3,800       | 97%            | 1–5        |
| ElevenlabsCrawler            | 3,000       | 60%            | 0–3        |
| Reflectionbot                | 1,000       | 93%            | 1–6        |
| Baiduspider                  | 700         | 87%            | 3–23       |
| Googlebot                    | 230         | 67%            | 2–12       |
| ExaSearchBot                 | 200         | 89%            | 1–5        |
| Linux Chrome 159 (cloaked)   | 2,500       | 98%            | 0–2        |
| Windows Chrome 145 (cloaked) | 470         | 96%            | 0–5        |
| Windows Chrome 48 (cloaked)  | 240         | 96%            | 1–4        |

**A crawler that fetches every few seconds covers most of the hour.** AhrefsBot loads a page every 15 seconds, so its window alone covers 13% of the
time. The scaling keeps the estimate unbiased, but its noise grows with the share covered. Read `frontend.page_loads` beside it.

**Retention sets the limit.** OpenObserve keeps 14 days, so `--hours 336` is the longest useful window. Older traffic is gone.

### Accounts

`scripts/o2-query.sh <env> accounts` reads the BFF's account metrics. Unlike the traffic counts, these numbers are exact. They are counts only. No
metric carries an address.

| Field                 | What it counts                                                                             |
| --------------------- | ------------------------------------------------------------------------------------------ |
| `now.accounts.all`    | Accounts that exist now. `bff.accounts.count{state="all"}`                                 |
| `now.accounts.active` | Accounts with a sign-in or a renewed session in the last 30 days                           |
| `now.sessions`        | Live sessions. One signed-in browser is one session                                        |
| `now.follows`         | Follows that exist now, per kind                                                           |
| `days[].accounts`     | The highest value of each account gauge on that day                                        |
| `days[].links`        | Sign-in links asked for, per outcome. `sent` is a mail that went out                       |
| `days[].sign_ins`     | Sign-in links used. `ok` is a sign-in. The first sign-in of an address creates its account |
| `days[].follows`      | Follows and unfollows                                                                      |
| `days[].cleanup`      | What the daily cleanup did. `deleted` is accounts removed after 24 months without use      |
| `today`               | The counters from 00:00 UTC to `until_utc`                                                 |

**Every BFF replica publishes the same gauges.** Each replica refreshes them from the database every five minutes. The script takes the `max` over the
pods. A `sum` counts each account once per replica.

**A counter restarts with its pod.** `increase` absorbs the restart, but it also extrapolates. The script rounds the counts, so a day can be off by one.

## Dashboards are in git, and pushed by hand

**This is where GitOps stops, and it is a real seam.** OpenObserve dashboards are API objects, not Kubernetes ones, so Flux cannot reconcile them.

```sh
cd deploy/dashboards
./apply.sh                                  # import (or replace) every dashboard, on staging
./apply.sh --check                          # run every panel query against live data, change nothing
./apply.sh --diff                           # compare the cluster's dashboards to the files
./apply.sh --env production                 # the same, against production
```

**`--env` selects the cluster, and it defaults to staging.** The dashboards, streams and alerts scripts reach the API the same way, described under the
alert rules below. Forget the flag and the command pushes to staging again, with no sign that you meant production.

`is-it-healthy.json` is **generated** by `gen_dashboard.py` — edit the generator, never the JSON. The README there records the PromQL limitations that cost the
most time. `time()` is frozen at the window start, `sort_desc` is unimplemented, and `or vector(0)` does not backfill a missing series.

**`--check` fails on a freshly rebuilt cluster and that is correct** — the panels query data that does not exist yet. Run it once there is a day of history.

**Re-import after any rebuild.** Dashboards are metadata, and metadata is on the PVC.

## Stream settings are in git, and pushed the same way

```sh
cd deploy/streams
./apply.sh                                  # set every stream in streams.json, on staging
./apply.sh --check                          # compare the cluster's settings to streams.json, change nothing
./apply.sh --env production                 # the same, against production
```

**One stream has a retention of its own: `smoke_test`, 60 days** (#2393). The agent collector sends the smoke hook's rows there on both clusters
(`deploy/clusters/base/collector.yaml`). Every other stream keeps the global 14 days.

**A retention above 14 days is a privacy statement.** Only a stream that holds no personal data can have one, and `docs/LEGAL.md` §7.5 names each. **The
ceiling is 90 days**: the `o2` bucket's lifecycle rule deletes older files under the index, which corrupts the store.

**OpenObserve makes a stream on its first row.** The script refuses a stream that does not exist yet. Apply after the first row arrives in it, and
again after any rebuild, because stream settings are metadata on the PVC.

## Alert rules are in git too, and have the same seam

```sh
cd deploy/alerts
./apply.sh                                  # create or update every rule gen_alerts.py writes for the cluster, on staging
./apply.sh --check                          # evaluate each rule's query against live data, change nothing
./apply.sh --diff                           # compare the cluster's rules to the generated rules
./apply.sh --env production                 # the same, against production
```

**`--env` selects the cluster, and it defaults to staging.** Each script reaches the API through the forward of `scripts/ej.sh up`: 5080 for staging,
25080 for production. If no forward answers, it starts one through the kube context and stops it on exit. It reads the root header through the same
context and does not print it. It opens no SSH, so an agent can run it. A set `EJ_NODE` makes it stop with a message that names `--env`.

**One generator writes the rules for each cluster. They differ only in a rule's `staging_threshold` and `staging_promql`.**
Nothing reconciles them: a rule edited here reaches a cluster when somebody runs this,
and `--diff` is the only thing that reports the gap ([#702](https://github.com/enorm-labs/event-junkie/issues/702)). Run it against both.

`alerts.json` is **generated** by `gen_alerts.py`, exactly like the dashboard. `--check` answers the question the UI cannot: whether a rule's query matches any
series at all. One that matches none never fires, and is indistinguishable from health. It caught a rule summing two counters that was silently
un-fireable whenever either counter was quiet.

**Each firing goes to two destinations.** `record-only` writes a row into the `alert_history` stream. `email` sends a mail to `alerts@event-junkie.de`,
which forwards to the person who reads the alerts. The subject starts with `[event-junkie <environment>]`, because both clusters use the same address.
[deploy/alerts/README.md](../../deploy/alerts/README.md) § _Where the notifications go_ has the configuration.

**OpenObserve refuses the `email` destination in two cases.** It refuses it when SMTP is off (`SMTPUnavailable`). It refuses a recipient that is not a member
of the org (`UserNotPermitted`). `apply.sh` creates `alerts@` as a service account first, and `--diff` reports it when it is missing. A service account
has no password and cannot log in to the UI. The open-source build has no read-only role to use instead.

**OpenObserve's SSRF guard applies to webhook destinations only.** On staging `ZO_SKIP_SSRF_CHECKS` is set for the Signal bridge, **and paired with an egress
NetworkPolicy** (`deploy/clusters/staging/observability-netpol.yaml`). That policy lets this pod reach CoreDNS, the public internet on 443 and 587, and the
Signal bridge. Nothing else — not the database, not the Kubernetes API. `deploy/alerts/README.md` has the reasoning.

**Production does not set the flag.** It has no bridge to reach. Its only webhook is the loopback `record-only` destination, which needs only
`ZO_SSRF_ALLOW_LOOPBACK`. The Signal route is deferred ([#1812](https://github.com/enorm-labs/event-junkie/issues/1812)). When it comes, the bridge, the flag
and the egress rule arrive together.

**Re-apply after any rebuild**, for the same reason as the dashboard: alerts, destinations and templates are all metadata.

### Delivery drills

A configured route is not a working route (#704). Each row is the first rule that fired on a cluster and a mail that a person received. A later firing
proves nothing new, so it gets no row. The `alert_history` stream holds every firing. What to do when `ej-image-store-unreachable` fires is in
[deploy/alerts/README.md](../../deploy/alerts/README.md).

| Date       | Cluster    | Induced                                                              | Mail arrived                                   |
| ---------- | ---------- | -------------------------------------------------------------------- | ---------------------------------------------- |
| 2026-09-24 | staging    | `ej-site-down`: frontend scaled to zero at 07:57Z                    | yes — fired 08:03Z, mail at the forward target |
| 2026-09-24 | production | none: `ej-image-store-unreachable` fired on its own after `apply.sh` | yes — fired 08:08Z, mail at the forward target |

**The production row is a real firing, not an induced one.** It went through the same template, destination, SMTP login and egress rule as any other rule.
It was a false alarm, see #1807.

**Scaling a deployment down does not trip a rule on production.** The `event-junkie` HelmRelease has drift detection on, so helm-controller restores the
replica count within minutes. `ej-site-down` needs five minutes at zero. To induce it there, suspend the HelmRelease first and resume it after. Staging's
drift detection is `warn`, so a scale-down holds.

**A send failure is in the pod log, not in `alert_history`.** The row is written whether the mail leaves or not. Look for `Error sending` in
`kubectl -n observability logs openobserve-openobserve-standalone-0`. On 2026-09-24 that line showed `Network is unreachable (os error 101)`, which was
port 465. Hetzner Cloud blocks outbound 25 and 465, so the route uses 587.

## Credentials

The full inventory is [SECRETS.md](SECRETS.md). Two operational traps belong here.

**`openobserve-credentials` exists twice, in `flux-system` and `observability`**, with the same contents. `valuesFrom` resolves in the HelmRelease's namespace.
The chart's `existingRootUserSecret` reads from the release's target namespace instead. Reaching for the wrong copy produces a flat 401 that reads like a wrong password.

**The collectors ingest with a token, not with the root login.** They read a `Basic` header at start from `openobserve-collector-auth` in their own
namespace. It holds an ingestion token (`o2oi_…`), which can post to the OTLP routes and nothing else (#5484). A root rotation does not touch it, and the
collectors keep running. OpenObserve generates the token, so a new OpenObserve has none: an empty metadata DB makes the collectors' token invalid, and
they post into `401`s. `scripts/o2-ingestion-token.sh <env>` creates a token and switches them.
[SECRETS.md § openobserve-collector-auth](SECRETS.md#openobserve-collector-auth--the-collectors-ingestion-token) has the procedure.

**The `record-only` alert destination stores the header too.** `deploy/alerts/apply.sh` writes the root header into the destination, and a restart does not
change it. After a rotation, OpenObserve refuses the POST that writes a firing to `alert_history`. Run `apply.sh` for the cluster again after each rotation.
`scripts/rotate-o2-root.sh` does this, and stops when `apply.sh --diff` does not report `record-only` in sync.

**Changing the Secret restarts nothing.** The S3 keys reach the pod through `envFrom`, which references a Secret by name. The running pod therefore keeps the old value
until something replaces it. `flux reconcile` will report success and `rollout status` will say the rollout is complete, both truthfully, with the old credential
still in place:

```sh
kubectl --context event-junkie-staging -n observability rollout restart statefulset/openobserve-openobserve-standalone
```

## Keeping it up to date

**Renovate watches every chart and image version under `deploy/clusters/`** (#384, ADR-024). Dependabot has no Helm ecosystem, so a `version:` inside a Flux `HelmRelease` belongs to none of its six.
That is why `.github/renovate.json5` exists, and why it enables the `flux` and `kubernetes` managers. An upstream release opens a pull request the same day.
**Nobody needs to check the versions by hand.** A hand check only produces a second proposal for the same bump.

What still needs a person is the review, because a bump here changes what is running in the cluster. The pins in those files are the only record
of the versions.

**Read the rendered diff of a collector bump before you merge it.** Helm merges maps and replaces lists. A pipeline the chart adds to its values arrives in our
collectors with no change in this repository. A change to a list that `collector.yaml` restates is lost without an error. Only a render shows either.

```sh
scripts/collector-chart-diff.sh          # on the Renovate branch: origin/main's pin against the branch's pin
```

It prints the rendered diff of the `o2c` and `o2c-agent` collectors. Then it runs `otelcol validate` on each new config, in the image the chart renders.
A nonzero exit means that the chart does not render with our values, or that a collector would refuse to start. Every pin is in `base/` or in both overlays, so that stops logs and metrics on both clusters at once.

`Lint & render` runs the script on each pull request that changes `collector.yaml` or the script, and a nonzero exit blocks the merge. The check does not
judge the diff. Read it in the log of the step `Render and validate the collector chart`. Renovate's pull request says the same.

A major OpenObserve release goes to staging first and holds a night there, with a copy of the data volume taken before each
cluster moves. The application migrates its metadata sqlite forward on start, and a rollback across that is untested.

Renovate groups the three observability charts into one pull request, because they move as a set. The operator owns the CRDs that the collector's custom
resources need. A collector ahead of its operator is therefore a reconcile error, not a version mismatch. `cert-manager` is grouped across both clusters for the same
class of reason. A version difference between environments stops staging being a rehearsal for production.

**Read the chart's changelog for `ZO_*` defaults before approving one**, because this deployment relies on several of them being what they are.
`ZO_LOCAL_MODE` in particular is easy to misread as choosing storage rather than topology.

**And the pin is not laziness.** ADR-015's measurements were taken against 0.92.2, and criterion 2 is a claim about _that_ build. Approving an OpenObserve
bump therefore means two things. Re-check resident memory against the ~1.5 GB ceiling, and record the result. That is the one thing an automated pull request
cannot do for you.

**A chart bump restarts the pod too, even when `appVersion` stays the same.** The `checksum/config` annotation hashes the ConfigMap, and the ConfigMap
carries the chart version in its `helm.sh/chart` label. So re-check memory after every chart bump. Read it again an hour after the restart, because the
first reading includes the start-up replay.

If you ever do need the versions by hand — Renovate paused, or checking whether a proposal is current:

```sh
helm repo add openobserve https://charts.openobserve.ai && helm repo update
helm search repo openobserve/openobserve-standalone --versions | head -5
```

## When it misbehaves

Read in this order. Each step rules something out that the next one would otherwise waste time on.

```sh
flux --context event-junkie-staging get helmrelease openobserve -n flux-system
kubectl --context event-junkie-staging -n observability logs openobserve-openobserve-standalone-0 --since=5m | grep -E 'ERROR|WARN'
kubectl --context event-junkie-staging -n observability logs o2c-openobserve-collector-gateway-collector-0 --since=5m | grep -c 503
kubectl --context event-junkie-staging top pod -n observability
```

| Symptom                                | Almost always                                                                                                                                          |
| -------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------ |
| Release failed, never started          | `openobserve-credentials` missing or malformed. Intended shape — a missing credential should stop the deploy, not produce a server nobody can log into |
| `MemoryTableOverflowError`, 503s       | Stream count. **Not** the memory limit — see above                                                                                                     |
| Collector 401s, OpenObserve fine       | The token is disabled, or this OpenObserve never created it (an emptied PVC). `scripts/o2-ingestion-token.sh <env> --dry-run` says which               |
| Collector `CreateContainerConfigError` | `openobserve-collector-auth` missing in that namespace. `scripts/o2-ingestion-token.sh <env>` writes it                                                |
| Console empty after a rebuild          | Expected. Metadata is on the PVC; re-import the dashboards                                                                                             |
| Panels empty, no errors                | Either no data yet, or the query. `apply.sh --check` distinguishes them                                                                                |
| Ingestion stopped, no errors anywhere  | Check the bucket. Objects written per data-hour tell you whether it is behind or refusing                                                              |

Bucket-side check, which is the one that settles "is it actually storing anything":

```sh
cd infra && direnv exec . sh -c \
  'aws s3api list-objects-v2 --bucket event-junkie-o2 --prefix staging/files/default/ --query "Contents[].Key" --output text' \
  | tr '\t' '\n' | grep -oE '2026/[0-9]{2}/[0-9]{2}/[0-9]{2}' | sort | uniq -c | tail -6
```

**`--prefix production-2/files/default/` for the other cluster.** The prefix is also the check that each instance is configured at all. Both clusters now
have one, so **any** object at the root means a dropped setting. Which cluster wrote it is a separate question.

A healthy system writes into the current hour. Hours that trail off are a backlog. Hours that stop are a refusal.

## What it does not do yet

- **An alert mail is not end-to-end encrypted.** It goes over TLS to Hetzner and then to the forward target. The template carries only the alert name, the
  stream, the value and the environment, so the mail holds no personal data. Signal would remove the exposure, and that route is deferred
  ([#1812](https://github.com/enorm-labs/event-junkie/issues/1812)).
- **The two instances are copies, not one source.** The rules, one dashboard and two collector filter lists exist twice, kept in step by hand. `--diff`
  catches a cluster that drifts from the repository. Nothing catches the two clusters drifting from each other.
