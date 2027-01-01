# Alert rules

The rules [#271](https://github.com/enorm-labs/event-junkie/issues/271) requires, as OpenObserve v2 alert objects.

```sh
./apply.sh                          # create or update every rule, on staging
./apply.sh --check                  # evaluate each rule's query against live data, change nothing
./apply.sh --diff                   # compare the cluster's rules to the generated rules, change nothing
./apply.sh --env production         # any of the three, against production
```

**`--env` selects the cluster and defaults to staging.** Both environments run an OpenObserve since
[#880](https://github.com/enorm-labs/event-junkie/issues/880), and one generator writes the rules for each — nothing reconciles them, so the two can differ.
A rule's `staging_threshold` is the only difference `gen_alerts.py --env staging` makes. The committed `alerts.json` holds production's rules.
Forget `--env production` on a production run and the command succeeds, reports what it pushed, and writes to staging again. Each run prints the cluster
it resolved, `cluster: event-junkie-<env> (http://127.0.0.1:<port>)`, before it reads the credential.

**It reaches OpenObserve through the forward `scripts/ej.sh up` holds**: 5080 for staging, 25080 for production. When nothing answers there, it starts
its own `kubectl port-forward` through the context `event-junkie-<env>` and stops it on exit (`scripts/o2-forward.sh`). It reads the root header from
`flux-system/openobserve-credentials` through the same context, into a variable that is never printed or written. The Python helpers run on your machine;
no mode opens SSH or copies a file to the node, so an agent can run all three (#6265). An `EJ_NODE` left in the environment from the old way of selecting
the cluster makes it refuse, with a line that names `--env`.

**Edit `gen_alerts.py`, not `alerts.json`.** The JSON is generated, `apply.sh` regenerates it before doing anything, and the same argument the dashboards make
applies here: forty lines of scaffolding per rule, and a typo in one copy is invisible.

## What `--check` answers that the UI does not

Four states, and they are different questions:

|              |                                                                                                                |
| ------------ | -------------------------------------------------------------------------------------------------------------- |
| `NO DATA`    | the query matches no series — **the rule can never fire**, and looks exactly like health                       |
| `quiet`      | a rule marked `failure_only`: its series appears on the first failure, and the stream it is attached to exists |
| `WOULD FIRE` | the query crosses its threshold right now                                                                      |
| `ok`         | returns data, below the threshold                                                                              |

**`quiet` needs the mark.** `gen_alerts.py` passes `failure_only=True` for the rules whose series a failure creates, and
`gen_alerts.py --failure-only` lists them for the check. Unmarked, the same silence stays `NO DATA`, because a typo in a metric name looks exactly like a
counter that has not incremented yet — the #1964 defect. The mark is a claim, and a drill is what backs it.

`WOULD FIRE` is not necessarily wrong. On staging today `ej-importer-stale` is one, because `loge` genuinely has not succeeded in 70 hours.

**A drill reads `--check` at once, and the mail later.** `WOULD FIRE` evaluates the query now, but the rule itself runs every `frequency` minutes,
so the mail arrives up to that long after: an hour for `ej-mail-quota-high` (#4208's drill). Keep the drill's change in place until the mail is in, then
revert it. The firing also starts the rule's `silence`, 24 hours for that rule, so a real crossing inside that window sends nothing.

**After a rollout, `--check` reads the old pods for about five minutes.** Every rule takes `max()` or `sum()` over all series, and a replaced pod's last
sample stays in the query window until it ages out. A gauge the new pods already report differently reads unchanged until then. Query it per pod
(`scripts/o2-query.sh <env> promql '<metric>'`) to see the new value sooner.

**This check earned its place immediately.** The first version of `ej-ingest-shedding` was one rule summing two counters:

```promql
sum(rate(otelcol_exporter_send_failed_metric_points_total[5m]))
  + sum(rate(otelcol_exporter_enqueue_failed_metric_points_total[5m]))
```

`--check` returned `NO DATA` for it while both halves were healthy. A collector only exports `enqueue_failed` once something has failed to enqueue, so after a
restart the series does not exist — and **a binary operation with an empty side yields an empty result, not the other side's value**. The rule was therefore
un-fireable during exactly the normal operation it was meant to watch, and nothing in the UI would have said so. It is now two rules, each on one series, never a sum across an
absent side.

**Since collector 0.158 `send_failed` is a failure-only series too** (#1964): no `_total`, and no series until the first failure. `ej-ingest-shedding`
therefore reports `quiet` on a healthy cluster, and is attached to `otelcol_exporter_queue_size`, which always exists. A
staging drill proved it is the right counter: with the collector cut off from OpenObserve for 10 minutes, 9973 points were dropped through `send_failed`,
the queue reached 10% and `receiver_refused` stayed 0.

**An apply skips a rule whose stream does not exist yet.** OpenObserve answers `404 Stream … not found` until a stream's first point arrives.
`apply_alerts.py` applies the other rules, lists the skipped ones and exits 3. On a new cluster, run `apply.sh` again after the first import
cycle. Any other refusal still stops the run at once.

## What `--diff` answers that `--check` cannot

**`--check` validates the file. `--diff` validates the deployment.** They read alike and the difference is the whole of
[#702](https://github.com/enorm-labs/event-junkie/issues/702):

`ej-site-down` was rewritten on 2026-08-23 because the `up`-based form fired on every rolling deploy. The commit landed. The cluster kept running the old rule
until `apply.sh` was next run by hand — over a day later — and in between `alert_history` collected **17 firings of a rule this repository had already
replaced**. Throughout, `--check` said `ej-site-down ok`, because the query in the file was fine. Nothing in here could see the gap, and the gap is the one that
matters: an alert nobody trusts is an alert nobody reads.

`--diff` fetches every rule from the API and compares it field by field against the rules `gen_alerts.py --env <env>` generates:

```
ej-site-down                   DIFFERS     1 field
    stream_name
        alerts.json: kube_deployment_status_replicas_available
        cluster:     up
ej-importer-stale              in sync
…
10/11 rules match this repository
```

**It covers the delivery path as well as the rules, and reports it first** (#704). A rule that matches this repository perfectly still tells nobody anything if
the destination is wrong, and that failure looks more like health than any other: the UI shows the alert firing, `last_satisfied_at` advances, and no row is
written anywhere.

```
event-junkie (template)        in sync
event-junkie-email (template)  in sync
record-only (destination)      in sync
email (destination)            in sync
heartbeat (template)           in sync
heartbeat (destination)        in sync
alerts@event-junkie.de (account) in sync
…
25/25 objects match this repository (18 rules, three templates, three destinations, the recipient)
```

**The recipient is checked as well.** OpenObserve checks that `alerts@event-junkie.de` is a member of the org when the destination is saved, not when it sends.
An account deleted afterwards leaves an `email` destination that looks valid and mails nobody.

**The destination's header values are compared by fingerprint and cannot be printed.** It carries the OpenObserve root credential, and the API returns it in
full — measured, 74 characters, unredacted — so a field diff of the kind this does everywhere else would put that credential into a terminal, a scrollback and
possibly a pasted issue comment. Both sides are hashed and only `sha256:` prefixes are shown: enough to detect drift, incapable of disclosing it. **Every**
value under `headers` is treated that way rather than `Authorization` by name, so a destination that later carries an `X-Auth-Token` is covered without anybody
remembering to extend a list. A value the server returns empty or asterisked reports `cannot compare` rather than a verdict, because silence that reads as
health is the failure this whole check exists to remove.

**The URL of the `heartbeat` destination is hashed as well.** A healthchecks.io ping URL is itself the credential. Without the Secret
`openobserve-heartbeat`, `--diff` reports the destination as `MISSING`, and an apply leaves out `ej-heartbeat` and prints `NO HEARTBEAT`.

**A root-password rotation leaves `record-only` on the old password until `apply.sh` runs.** The destination stores the header, and no restart touches it,
so `scripts/rotate-o2-root.sh` runs `apply.sh` and `--diff` for its cluster and stops unless `record-only` is in sync (#5425).

`test_diff_alerts.py` is what holds that property down — it fabricates two credentials, asserts neither appears in the output, and needs no cluster.
`validate-python.yml` runs it on every pull request that touches a `.py` file. By hand:

```sh
python3 test_diff_alerts.py
```

**Both `apply.sh` and `--diff` read the expected templates, destinations and recipient from `alert_objects.py`**, one definition for both. Two copies of the same expected
object, edited in one place and silently not the other, is the bug this entire directory has spent a week on.

**It compares a subset, deliberately.** The server fills in defaults (`ignore_case`, `cron`, `align_time`), stamps identity (`id`, `owner`, `last_edited_by`)
and records state (`last_triggered_at`). Comparing whole objects would report every rule as drifted for ever, which is a check nobody keeps running. Every
field this repository declares must match; anything the server added on top is not our business. A rule in the cluster and **not** in `alerts.json` is reported
too — that is the direction this file already worried about, somebody adding or editing a rule in the UI.

**A stream change is a delete and a recreate, because a PUT silently will not do it.** The output above is the first thing `--diff` ever found, and it was not
what it looked like: today's `apply.sh` had already updated that rule's query, reported `200`, and left `stream_name` at `up`. Nothing errored. The only symptom
was `alert_history` rows carrying the old stream — which is worse than an error, because a diagnostic reading that label dates a firing to a rule that is no
longer installed, and one did. `apply_alerts.py` now detects a changed stream and recreates the alert; the cost, stated because it is real, is that the rule
loses its silence window and can fire again immediately.

**An apply re-arms only the rules it changes.** A PUT restarts a rule's silence window just as the recreate does, so `apply_alerts.py` compares each rule
with the cluster's copy first, by the comparison `--diff` makes, and skips a rule that matches with `unchanged`. A rule it does change can fire again at its
next evaluation if its condition is true when the apply runs (#3445). `test_apply_alerts.py` holds this down with a stubbed cluster.

## The rules

| Rule                           | Fires when                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                     | #271 item          |
| ------------------------------ | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ | ------------------ |
| `ej-heartbeat`                 | always, while metrics arrive; the healthchecks.io check `o2-<environment>` mails when the pings stop ([#7929](https://github.com/enorm-labs/event-junkie/issues/7929))                                                                                                                                                                                                                                                                                                                                                                                                         | —                  |
| `ej-site-down`                 | an application Deployment has zero available replicas                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                          | site down          |
| `ej-container-restarted`       | a container in `event-junkie`, `observability` or `observability-agent` restarted in the last hour ([#6980](https://github.com/enorm-labs/event-junkie/issues/6980), [#7924](https://github.com/enorm-labs/event-junkie/issues/7924))                                                                                                                                                                                                                                                                                                                                          | —                  |
| `ej-scrape-target-down`        | an annotated pod was scraped for 20 of 30 minutes and never succeeded, which is what a scrape over `sample_limit` does ([#4326](https://github.com/enorm-labs/event-junkie/issues/4326))                                                                                                                                                                                                                                                                                                                                                                                       | —                  |
| `ej-scrape-near-limit`         | an annotated pod's scrape passes 80% of `sample_limit`, which `gen_alerts.py` reads from `deploy/clusters/base/collector.yaml` ([#4326](https://github.com/enorm-labs/event-junkie/issues/4326))                                                                                                                                                                                                                                                                                                                                                                               | —                  |
| `ej-importer-stale`            | the stalest source not known to be blocked passes 37h against a 24h interval; a source enabled again counts from the enable (#5806); a disabled source has no series (#6282)                                                                                                                                                                                                                                                                                                                                                                                                   | importer failing   |
| `ej-importer-stale-blocked`    | a source known to be blocked has not succeeded for 8 days ([#2201](https://github.com/enorm-labs/event-junkie/issues/2201))                                                                                                                                                                                                                                                                                                                                                                                                                                                    | importer failing   |
| `ej-source-never-succeeded`    | a source enabled for two hours has never once completed a run ([#618](https://github.com/enorm-labs/event-junkie/issues/618))                                                                                                                                                                                                                                                                                                                                                                                                                                                  | importer failing   |
| `ej-catalogue-emptying`        | future events fall below 500, from a normal ~3,000                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                             | zero events        |
| `ej-source-emptied`            | one source holds zero future events after holding more than twenty in the last two days ([#700](https://github.com/enorm-labs/event-junkie/issues/700))                                                                                                                                                                                                                                                                                                                                                                                                                        | zero events        |
| `ej-source-quiet`              | a source not known to be quiet has held zero future events for 30 days ([#1498](https://github.com/enorm-labs/event-junkie/issues/1498))                                                                                                                                                                                                                                                                                                                                                                                                                                       | zero events        |
| `ej-source-scrapes-nothing`    | a source has read no event for three days while it holds rows ahead ([#4540](https://github.com/enorm-labs/event-junkie/issues/4540))                                                                                                                                                                                                                                                                                                                                                                                                                                          | zero events        |
| `ej-source-collapsed`          | on two runs in a row, a source's stale cleanup would have deleted more than half of the 20 or more upcoming events it holds, so it waits for the third ([#5934](https://github.com/enorm-labs/event-junkie/issues/5934))                                                                                                                                                                                                                                                                                                                                                       | zero events        |
| `ej-source-page-unparsed`      | on three runs in a row, a source read a page that loaded but held nothing its parser reads, as sisy.fan did for Sisyphos after its markup changed ([#7418](https://github.com/enorm-labs/event-junkie/issues/7418))                                                                                                                                                                                                                                                                                                                                                            | —                  |
| `ej-data-quality-regression`   | a source's undeclared `QualityIssue` share is >10 points above its 7-day median ([#2604](https://github.com/enorm-labs/event-junkie/issues/2604)); `missingPrice` counts only the events that start in the next 30 days ([#4420](https://github.com/enorm-labs/event-junkie/issues/4420))                                                                                                                                                                                                                                                                                      | —                  |
| `ej-translations-failing`      | more than half of 24 hours' translation attempts failed, over at least five ([#1301](https://github.com/enorm-labs/event-junkie/issues/1301))                                                                                                                                                                                                                                                                                                                                                                                                                                  | —                  |
| `ej-node-disk-filling`         | less than 15% of the node's filesystem is free                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                 | disk filling       |
| `ej-node-inodes-filling`       | less than 15% of a node filesystem's inodes are free ([#7128](https://github.com/enorm-labs/event-junkie/issues/7128))                                                                                                                                                                                                                                                                                                                                                                                                                                                         | —                  |
| `ej-cache-cleanup-stale`       | the nightly `openobserve-cache-cleanup` job has not succeeded in 28 hours ([#7128](https://github.com/enorm-labs/event-junkie/issues/7128))                                                                                                                                                                                                                                                                                                                                                                                                                                    | —                  |
| `ej-certificate-expiry`        | the soonest certificate is inside 14 days                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                      | certificate expiry |
| `ej-ingest-shedding`           | the collector is dropping metric points it could not deliver ([#625](https://github.com/enorm-labs/event-junkie/issues/625))                                                                                                                                                                                                                                                                                                                                                                                                                                                   | —                  |
| `ej-ingest-queue-saturated`    | the collector's export queue is over 80% full                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                  | —                  |
| `ej-k8s-events-stalled`        | the collector accepted no Kubernetes event in an hour ([#3198](https://github.com/enorm-labs/event-junkie/issues/3198))                                                                                                                                                                                                                                                                                                                                                                                                                                                        | —                  |
| `ej-image-objects-missing`     | a variant row named an object the bucket does not have ([#880](https://github.com/enorm-labs/event-junkie/issues/880))                                                                                                                                                                                                                                                                                                                                                                                                                                                         | —                  |
| `ej-image-store-unreachable`   | the BFF failed to read Object Storage twice in 15 minutes ([#6090](https://github.com/enorm-labs/event-junkie/issues/6090))                                                                                                                                                                                                                                                                                                                                                                                                                                                    | —                  |
| `ej-dns-fanout`                | three or more sources are FAILED on a name lookup at once ([#708](https://github.com/enorm-labs/event-junkie/issues/708))                                                                                                                                                                                                                                                                                                                                                                                                                                                      | importer failing   |
| `ej-robots-disallowed`         | a source is FAILED because its venue's robots.txt now forbids a path the importer reads, from the `importer_sources_failed` gauge ([#796](https://github.com/enorm-labs/event-junkie/issues/796), [#7455](https://github.com/enorm-labs/event-junkie/issues/7455))                                                                                                                                                                                                                                                                                                             | —                  |
| `ej-musicbrainz-failing`       | more than 60 % of the artists 24 hours' MusicBrainz lookups asked about failed, retries left out. Staging fires above 65 % over 48 hours, which tolerates a start forgetting the backoff and counting a waiting artist as an error again ([#5224](https://github.com/enorm-labs/event-junkie/issues/5224), [#6951](https://github.com/enorm-labs/event-junkie/issues/6951), [#7327](https://github.com/enorm-labs/event-junkie/issues/7327), [#7434](https://github.com/enorm-labs/event-junkie/issues/7434), [#7910](https://github.com/enorm-labs/event-junkie/issues/7910)) | —                  |
| `ej-musicbrainz-backlog-stuck` | in two days the lookup backlog never reached zero and no lookup finished, or the entity-read backlog never reached zero ([#1900](https://github.com/enorm-labs/event-junkie/issues/1900), [#7895](https://github.com/enorm-labs/event-junkie/issues/7895))                                                                                                                                                                                                                                                                                                                     | —                  |
| `ej-discogs-failing`           | more than a quarter of 24 hours' Discogs lookups failed ([#2043](https://github.com/enorm-labs/event-junkie/issues/2043))                                                                                                                                                                                                                                                                                                                                                                                                                                                      | —                  |
| `ej-discogs-backlog-stuck`     | the Discogs lookup backlog has not reached zero in two days ([#2043](https://github.com/enorm-labs/event-junkie/issues/2043))                                                                                                                                                                                                                                                                                                                                                                                                                                                  | —                  |
| `ej-artist-lookup-tick-stale`  | the artist lookup tick has not finished in an hour ([#2059](https://github.com/enorm-labs/event-junkie/issues/2059))                                                                                                                                                                                                                                                                                                                                                                                                                                                           | —                  |
| `ej-venue-site-check-stale`    | the monthly venue site check has not finished a pass in 33 days ([#3147](https://github.com/enorm-labs/event-junkie/issues/3147))                                                                                                                                                                                                                                                                                                                                                                                                                                              | —                  |
| `ej-transit-stops-stale`       | the quarterly VBB stop import has not replaced the stations in 95 days ([#4596](https://github.com/enorm-labs/event-junkie/issues/4596))                                                                                                                                                                                                                                                                                                                                                                                                                                       |
| `ej-classification-stale`      | the nightly event classification has not ended a pass in 28 hours ([#3645](https://github.com/enorm-labs/event-junkie/issues/3645))                                                                                                                                                                                                                                                                                                                                                                                                                                            | —                  |
| `ej-instagram-stale`           | the daily Instagram pass has not ended in 28 hours ([#3645](https://github.com/enorm-labs/event-junkie/issues/3645))                                                                                                                                                                                                                                                                                                                                                                                                                                                           | —                  |
| `ej-instagram-access-refused`  | the Instagram pass was refused access in the last 24 hours ([#3366](https://github.com/enorm-labs/event-junkie/issues/3366))                                                                                                                                                                                                                                                                                                                                                                                                                                                   | —                  |
| `ej-classification-budget`     | event classification has used 80 % of the month's token budget ([#3645](https://github.com/enorm-labs/event-junkie/issues/3645))                                                                                                                                                                                                                                                                                                                                                                                                                                               | —                  |
| `ej-signin-mail-failing`       | a sign-in link failed to go out in the last 15 minutes ([#4034](https://github.com/enorm-labs/event-junkie/issues/4034))                                                                                                                                                                                                                                                                                                                                                                                                                                                       | —                  |
| `ej-signin-abuse`              | more than 50 sign-in link requests were refused with a 429 in an hour ([#4034](https://github.com/enorm-labs/event-junkie/issues/4034))                                                                                                                                                                                                                                                                                                                                                                                                                                        | —                  |
| `ej-account-cleanup-failing`   | the daily account cleanup had a failed step or a refused warning in 24 hours ([#4034](https://github.com/enorm-labs/event-junkie/issues/4034))                                                                                                                                                                                                                                                                                                                                                                                                                                 | —                  |
| `ej-account-cleanup-stale`     | the daily account cleanup has not ended a clean pass in 26 hours ([#4034](https://github.com/enorm-labs/event-junkie/issues/4034))                                                                                                                                                                                                                                                                                                                                                                                                                                             | —                  |
| `ej-watch-conversion-stale`    | the watch conversion has not held a run in an hour ([#5456](https://github.com/enorm-labs/event-junkie/issues/5456))                                                                                                                                                                                                                                                                                                                                                                                                                                                           | —                  |
| `ej-mail-quota-high`           | the Scaleway project has sent 80 % of the month's mail quota ([#4017](https://github.com/enorm-labs/event-junkie/issues/4017))                                                                                                                                                                                                                                                                                                                                                                                                                                                 | —                  |
| `ej-mail-quota-stale`          | the BFF has not read the Scaleway mail count in 26 hours ([#4017](https://github.com/enorm-labs/event-junkie/issues/4017))                                                                                                                                                                                                                                                                                                                                                                                                                                                     | —                  |
| `ej-rate-limit-storm`          | Traefik's rate limits rejected more than 20 requests in every 5-minute window for 15 minutes, a storm that lasts and not a scanner's burst ([#1455](https://github.com/enorm-labs/event-junkie/issues/1455), [#6252](https://github.com/enorm-labs/event-junkie/issues/6252))                                                                                                                                                                                                                                                                                                  | —                  |
| `ej-4xx-flood`                 | client errors other than 421, 429 and 499 average more than 5 a second for 30 minutes ([#1455](https://github.com/enorm-labs/event-junkie/issues/1455), [#6649](https://github.com/enorm-labs/event-junkie/issues/6649))                                                                                                                                                                                                                                                                                                                                                       | —                  |
| `ej-reboot-pending`            | a node has had `/var/run/reboot-required` set for more than three days ([#419](https://github.com/enorm-labs/event-junkie/issues/419))                                                                                                                                                                                                                                                                                                                                                                                                                                         | —                  |
| `ej-service-restart-pending`   | a node has had a service waiting more than three days for a restart onto an updated library ([#2318](https://github.com/enorm-labs/event-junkie/issues/2318))                                                                                                                                                                                                                                                                                                                                                                                                                  | —                  |
| `ej-patching-stalled`          | a node's `unattended-upgrades` has not completed a run in two days ([#419](https://github.com/enorm-labs/event-junkie/issues/419))                                                                                                                                                                                                                                                                                                                                                                                                                                             | —                  |
| `ej-patch-state-missing`       | the gateway has not reached a node's node_exporter for 30 minutes ([#4141](https://github.com/enorm-labs/event-junkie/issues/4141))                                                                                                                                                                                                                                                                                                                                                                                                                                            | —                  |

**The zero-events failure is two rules, and keeping both is deliberate.** ADR-015's criterion 1 is per-source — a venue whose scraper still returns 200 while
writing nothing — and `ej-source-emptied` is that rule at last, on the `importer_source_events_future` gauge
[#700](https://github.com/enorm-labs/event-junkie/issues/700) added. It is refreshed from the database rather than accumulated in the process, the way
[#618](https://github.com/enorm-labs/event-junkie/issues/618) did for `has_succeeded`, because the obvious signal — `importer_events_written_total` — is a
Micrometer counter that resets on every deploy and is absent until it first increments, against a 24h import interval.

`ej-catalogue-emptying` stays alongside it rather than being replaced, because the two see different failures: a per-source rule cannot see the importer being
down, the scheduler stopping, or a database restored empty, since those empty every source at once and none of them individually looks different from the rest.

**Zero is not the same as broken, and that is the whole difficulty of the per-source rule.** A venue with nothing on for three weeks — summer break, a
refurbishment — sits at zero legitimately with a perfectly healthy scraper. So the rule asks for zero _now_ against a non-zero recent history for the **same**
series:

```promql
sum((max by (source) (importer_source_events_future) == bool 0)
  * (max by (source) (max_over_time(importer_source_events_future[2d])) > bool 20))
```

Both halves come from one metric, so the vector match is one-to-one on `source` and a gap in some _other_ metric cannot make it misfire — the failure
`has_succeeded` exists to avoid. **The 2-day lookback fails closed**: an ingest gap shortens the history side and the rule goes quiet rather than crying wolf,
which is the right direction given #625 dropped roughly half of all metric points for days.

**Two days, not seven** ([#5793](https://github.com/enorm-labs/event-junkie/issues/5793)). A source imports once a day, so the day before a collapse still
holds its old count, and two days cover one missed import. Seven days read the whole stream, 3.4 GB on production, and took 24 to 166 s per evaluation.
That is over the 60 s `check_alerts.py` allows. Two days answer in about a second.

**The same lookback makes the rule blind for its first two days, and that is worth knowing before trusting it.** The history side has nothing to read until
`importer_source_events_future` has been ingested for a while, so a source already sitting at zero when the metric ships has no `> 20` past to be contrasted
against and will not be named. Only a source that collapses _after_ the deploy fires it. That is inherent to telling _broken_ from _legitimately empty_ — the
distinction is entirely historical, so a rule with no history cannot make it — and it is a reason to check the per-source numbers by hand once, rather than a
reason to widen the rule. `ej-source-never-succeeded` covers the other end: a source that has never worked at all needs no history.

**A collapse is not zero, so `ej-source-emptied` cannot see it** ([#5934](https://github.com/enorm-labs/event-junkie/issues/5934)). A scrape whose stale
cleanup would delete more than half of the 20 or more upcoming rows a source holds skips the cleanup, so the rows stay. The judgement counts what would be
deleted, after re-keyed rows are set aside, so a parse that reads teasers as events under new ids is a collapse too, and so is a re-key that renames every
title. The importer counts such runs in a row on `event_source.collapse_streak` and republishes it as `importer_source_collapse_streak`.
`ej-source-collapsed` fires when the streak is two or more, at most once a day. The third run accepts the lower count and deletes the rest, so the rule
names the source one run before that. **A manual or forced import counts as a run, so the third one can follow within minutes.** Two imports inside one
30-minute evaluation move the streak from 1 to 3 unseen, so the rule matches two or more, not exactly two: the mail then arrives after the delete, but it
arrives ([#6166](https://github.com/enorm-labs/event-junkie/issues/6166)). An empty source deletes nothing and its streak keeps rising, so the rule names it
once a day beside `ej-source-scrapes-nothing`. Its WARN, `Skipped the stale cleanup`, names both counts.

**37h, not 24h**, for the reason [#617](https://github.com/enorm-labs/event-junkie/issues/617) gives about the dashboard panel: the interval _is_ 24h, so a 24h
threshold flags the whole catalogue every day as a matter of routine, and a rule that fires every day is a rule that gets muted. **Not 36h either**: a
failed source retries after 6 hours, so two failures in a row put the second retry at 24 + 6 + 6 = 36h, and a source that succeeded on it still mailed
([#6049](https://github.com/enorm-labs/event-junkie/issues/6049)).

## `ej-rate-limit-storm`: who sent the requests

**A firing is a storm that lasts.** The rule fires when every 5-minute window across 15 minutes holds more than 20 rejections, with a period of 20 minutes.
The limit stops a probe scanner in one burst of 250 to 300 rejections inside one scrape, sometimes two a few minutes apart. Such a burst does not fire the
rule: a 15-minute total of the same counter mailed for six of them in seven days, and this form stayed at 0 over the same eight days (#6252). A shared
address of real visitors mails about 15 to 20 minutes after its storm starts. A scanner that keeps coming back for 15 minutes mails too.

No log holds a client's address. Traefik logs 4xx without one, and nginx writes `ej_no_ip` ([LEGAL.md](../../docs/LEGAL.md) §7). The user agent is what is left, in the frontend's access lines.
The storm started up to 20 minutes before the mail. Put those minutes into the `regexp_like`, in nginx's format; a prefix such as `13:0` matches ten of them at once:

```sh
scripts/o2-query.sh production sql "SELECT regexp_replace(body, '^.*\"([^\"]*)\"\$', '\$1') AS agent, COUNT(*) AS n FROM default \
  WHERE k8s_app_component = 'frontend' AND regexp_like(body, '^\[04/Nov/2026:13:03') GROUP BY agent ORDER BY n DESC LIMIT 5" --hours 6
```

nginx writes UTC, and the mail's time is local, so subtract one hour in winter and two in summer. The paths and status codes of the same minute:

```sh
scripts/o2-query.sh production sql "SELECT regexp_replace(body, '^[^\"]*\"([A-Z]+ [^ ?]*)[^\"]*\" ([0-9]{3}).*\$', '\$1 \$2') AS req, COUNT(*) AS n FROM default \
  WHERE k8s_app_component = 'frontend' AND regexp_like(body, '^\[04/Nov/2026:13:03') GROUP BY req ORDER BY n DESC LIMIT 25" --hours 6
```

**These lines hold only the requests the limit let through.** A 429 ends at Traefik, so the rejected requests are in Traefik's own lines, not in these.
The query in [`ej-4xx-flood`](#ej-4xx-flood-whose-requests-traefik-answered) reads them. The sender can also write any name it likes.

- **One scanner's name over many 403s and 404s** is the limit working. On 2026-11-04 that query returned 638 lines for `TLM-Audit-Scanner/2.0`, in eight seconds. Change nothing.
- **Browser agents over probe paths** — `/.env`, `/wp-config`, `/aws-credentials` — are a scanner that rotates its agent, and the limit working too. On 2026-12-05
  one rotated Chrome, Firefox and Safari agents over about 500 probes in four seconds. **The paths decide, not the agents.** Change nothing.
- **Browser agents across ordinary pages** suggest a shared address, such as a carrier NAT. Only then is `ingress.rateLimit` worth weighing.

## `ej-4xx-flood`: whose requests Traefik answered

**A host that is not ours gets 421 and does not count.** A request whose host matches no Ingress reaches no app, so it can find nothing. A catch-all route
in `deploy/clusters/<env>/traefik-catchall.yaml` answers it with `421 Misdirected Request`, and the rule leaves 421 out (#6649). That covers the bare
address and another domain whose DNS points at us. On 2026-12-15 `dip.org.ua` did that, and one client fetched its images at 3 to 10 a second.

**A 421 is in the access log and not in the metric.** The catch-all's service is `noop@internal`, and Traefik counts no request to an internal service
in `traefik_entrypoint_requests_total`. It logs one only because `accessLog.addInternals` is on in `traefik-host-ports.yaml`. So the query below
finds the foreign hosts, and no dashboard does.

**What fires the rule is a 4xx on our own hosts.** Read Traefik's own lines first. Traefik writes one JSON line for each 4xx, with no address
([LEGAL.md](../../docs/LEGAL.md) §7.5.1). The frontend's lines show only the part that reached nginx. The hosts and status codes of the last hour:

```sh
scripts/o2-query.sh production sql "SELECT regexp_replace(body, '^.*\"RequestHost\":\"([^\"]*)\".*\$', '\$1') AS host, \
  regexp_replace(body, '^.*\"DownstreamStatus\":([0-9]+).*\$', '\$1') AS status, COUNT(*) AS n FROM default \
  WHERE k8s_container_name = 'traefik' AND str_match(body, '\"DownstreamStatus\"') GROUP BY host, status ORDER BY n DESC LIMIT 10" --hours 1
```

Replace `RequestHost` with `RequestPath` or `request_User-Agent` for the paths or the agents. Then decide by the host:

- **A host that is not ours, with 404 rather than 421**: the catch-all is not in place. Check that `kubectl -n kube-system get ingressroute catchall-https` exists.
- **Our own host**, many probe paths: a scanner. Check that no probe path got a 200 in the frontend's lines, then change nothing.
- **Our own host, ordinary pages**: a link or a client that asks for pages that do not exist. Find the referrer in the frontend's lines.

## `ej-image-store-unreachable`: usually Hetzner

**When this rule fires, the cause is usually Hetzner Object Storage in fsn1.** It answers 503 after all SDK retries, so the BFF serves no image and the site
shows events without one. Nothing is lost: the objects stay in the bucket, and the images come back when fsn1 recovers. Do not restart the BFF or import again.

**Read [status.hetzner.com](https://status.hetzner.com/), the maintenance entries too.** A maintenance window can cause the 503s, as on 2026-12-15, and the
status page can show an incident some minutes after the 503s start. OpenObserve stores its own data in fsn1 too, so its queries can fail or come back empty
during the outage. The BFF's own log still has the failures:

```sh
kubectl --context event-junkie-production -n event-junkie logs deploy/event-junkie-bff --since=1h | grep -c 'Could not read the object'
```

**A firing with no 503 is a finding.** A 403 or a missing object is a defect in the BFF, not an outage (#1807, #6174).

## The account rules, and what to do when one fires

Sign-in is the only way into an account, and the daily cleanup is the deletion route the privacy notice promises (LEGAL.md §7.1). Both fail without a sound
otherwise: the visitor gets a 503, and the cleanup counts a failed step and goes on. The mail reaches `alerts@` through Hetzner, so a Scaleway TEM outage is
still reported.

**`ej-signin-mail-failing`.** `bff_auth_link_total{outcome="mail_failed"}` is a link the relay refused or did not answer. The BFF log has
`Could not send sign-in mail` with the exception. Check the Scaleway TEM status page and the month's quota (ADR-054). `mail_unavailable` is a BFF with no mail
sender: the `event-junkie-mail` Secret is gone or `mail.existingSecret` is unset. Both clusters set it, so this outcome is always a defect.

**`ej-signin-abuse`.** One client gets 20 links an hour per BFF pod, then a 429. More than 50 refusals in an hour is several clients, or one client that keeps
trying. No mail goes out for a refused request, so nobody's inbox fills. The BFF logs no client address, only `Sign-in link request: ip_throttled`. Read the
volume and the hours before changing `LINKS_PER_CLIENT_PER_HOUR` in `SignInLinks.kt`.

**`ej-account-cleanup-failing`.** `failed` is a step that threw and `warn_failed` a deletion warning the relay refused. The BFF log has
`Account cleanup: the <step> step failed` as a WARN with the exception. The rows of a failed step wait for the next pass. An unsent warning is released and
retried, and its account is not deleted until a warning has gone out.

**`ej-account-cleanup-stale`.** The cleanup counters move only when a pass deletes rows, so a quiet day reads like a dead job. So the job stamps
`bff_accounts_cleanup_last_success` at the end of a pass with no failed step, and seeds it with its start time, so a release that breaks the job ages from
the deploy. 26 hours covers the 25-hour day of the autumn clock change. When it fires, look for `Account cleanup started` in the BFF log at 04:30
Europe/Berlin: no line is a scheduler that did not run, and a line without `Account cleanup finished` is a pass that failed a step or died.

**`ej-watch-conversion-stale`.** The job turns a watch into a follow every five minutes on every replica, and `converted` reads 0 on an idle run and on a
failing one alike. So the job stamps `bff_account_watch_conversion_last_success` after a run that held, and seeds it with its start time, as the cleanup
does. `bff_account_watch_total{action="conversion_failed"}` counts the runs that threw. When it fires, read the BFF log: a failed run is a
`Watch conversion failed` WARN with the exception, and no `Watch conversion:` line at all is a scheduler that did not run.

## Where the notifications go

Every rule but `ej-heartbeat` notifies two destinations, both declared in `alert_objects.py`:

|               |                                                                                                                         |
| ------------- | ----------------------------------------------------------------------------------------------------------------------- |
| `record-only` | POSTs the firing back into OpenObserve as a row in the `alert_history` stream. The queryable record of every firing     |
| `email`       | mails `alerts@event-junkie.de`, a role mailbox that forwards to whoever reads the alerts. The one that reaches a person |

**`ej-heartbeat` notifies only `heartbeat`**, the ping URL of the healthchecks.io check `o2-<environment>`
([#7929](https://github.com/enorm-labs/event-junkie/issues/7929)). It fires on every run by design, so a firing is the healthy state and `--check` prints
`beats` for it. Never give it `email`: it would mail every five minutes. [HEALTHCHECKS.md](../../docs/ops/HEALTHCHECKS.md) says what a ping proves.

**The mail goes out through Hetzner's SMTP as `alerts@`**, configured by `ZO_SMTP_*` in each cluster's `openobserve.yaml`. The password is the hand-made
`openobserve-smtp` Secret ([SECRETS.md](../../docs/ops/SECRETS.md)), and `observability-netpol.yaml` lets the pod reach port 587 and no other mail port.
**Port 587 with STARTTLS, not 465**: Hetzner Cloud blocks outbound 25 and 465 on every server. OpenObserve then reports `Network is unreachable`.
OpenObserve refuses an `email` destination while SMTP is off (`SMTPUnavailable`) and a recipient who is not a member of the org (`UserNotPermitted`), so
`apply_alerts.py` first creates `alerts@` as a service account. The open-source build allows no read-only role (`Custom roles not allowed`), and a
service account has no password and no UI login. Its API token appears in every service-account listing, so the scripts read only the `email` field.

**The subject names the environment**, `[event-junkie production] ej-site-down`, because both clusters send from the same address to the same inbox.

**E-mail is the interim route; Signal is the deferred one** ([#1812](https://github.com/enorm-labs/event-junkie/issues/1812)). The prepaid-SIM registration
failed, and the route now waits for `signal-cli` to link to an account registered without a phone number. The staging bridge stays deployed and
unregistered until then. The e-mail template carries only the alert name, the stream, the value and the environment, so the mail holds nothing the Signal
reasoning in PLATFORM_SETUP §4.1 was protecting.

**OpenObserve's SSRF guard applies to webhook destinations only**, and two flags govern it (`config.rs:1177`). They are not equivalent:

|                          |                                                                                    |
| ------------------------ | ---------------------------------------------------------------------------------- |
| `ZO_SSRF_ALLOW_LOOPBACK` | the process may notify **itself** and nothing else. What `record-only` uses        |
| `ZO_SKIP_SSRF_CHECKS`    | removes the check for **every** destination. Set on staging, with the policy below |

On staging the guard is off and the containment is the network: `deploy/clusters/staging/observability-netpol.yaml` lets the OpenObserve pod reach CoreDNS,
the public internet on 443 (Hetzner Object Storage) and 587 (SMTP), and `signal-cli:8080`, and nothing else. PostgreSQL on the private network, the Kubernetes
API, the kubelet and every other pod are unreachable from it, so a destination aimed at them fails at the network rather than at a check somebody can turn
off. A URL allowlist inside a process constrains the feature; an egress policy constrains anything the pod can be made to do. Production sets neither the
flag nor the bridge allowance, because it has no bridge to reach; [OPENOBSERVE.md](../../docs/ops/OPENOBSERVE.md) carries the per-cluster table.

**What the policy does not fix, stated rather than glossed:** a destination may still point at any _public_ address, so whoever holds the root credential can
exfiltrate alert bodies. That is inherent to having a webhook feature, and that credential already reads every metric and log in the system.

A destination is mandatory, incidentally: `POST /api/v2/{org}/alerts` with `destinations: []` returns `Alert destination or workflows is required`, with or
without `creates_incident`.

## `ej-dns-fanout` claims the fleet-wide reading, not the single venue

A `dns` failure has two causes with opposite responses, and the row for one source cannot tell them apart
([#708](https://github.com/enorm-labs/event-junkie/issues/708)). A venue whose domain lapsed or whose records moved is that venue's outage; the retry cadence
absorbs it and nobody needs to hear. The cluster's resolver failing is ours, and it shows as every import that ran during the outage failing the same way —
which, read one row at a time, looks like a dozen unrelated venue problems. `loge` on 2026-08-21 is the worked example: the logs of that morning were lost to
[#625](https://github.com/enorm-labs/event-junkie/issues/625), `event_source.last_error` survived, and the one question that mattered — did the others fail
too — had nothing to be read from.

**The durable record is the row, not the counter.** `importer_scrape_failures_total{source,reason}` is a Micrometer counter: per process, reset by every
deploy, and absent until it first increments. The importer now also writes the same classification to `event_source.last_failure_reason` on every failed
run and clears it on the next success, and `importer_sources_failed{reason}` is the count of enabled sources currently `FAILED` on each reason, refreshed
from the database every tick and published for every reason the classifier knows, zero included — the [#618](https://github.com/enorm-labs/event-junkie/issues/618)
property, so a quiet week and an ingest gap do not read the same.

**The rule detects the fleet-wide case only.** `max(importer_sources_failed{reason="dns"}) > 2`: three sources FAILED on a name lookup at the same time. The
scheduled imports are staggered over about four hours, so a resolver outage of ten minutes catches a handful, and a source stays FAILED until its next
attempt, so the count holds for hours rather than for one scrape interval. A single source failing is deliberately not a rule — it would fire on every
venue that mismanages its DNS and be muted before the day it is needed. The single-source reading is a query, and both readings are:

```sql
-- which sources, and when they last tried
SELECT slug, last_import_at, last_error
FROM event_source
WHERE status = 'FAILED' AND last_failure_reason = 'dns';

-- how many distinct sources failed on a name lookup in the last hour
SELECT count(*)
FROM event_source
WHERE last_failure_reason = 'dns' AND last_import_at > now() - interval '1 hour';
```

`last_import_at` is the time of the last attempt, which for a `FAILED` row is the failure. A row reset from a stuck `RUNNING` carries no reason: there was no
exception to classify.

## This is where GitOps stops, again

Alerts are OpenObserve API objects, not Kubernetes ones, so Flux cannot reconcile them — the same seam `../dashboards/` sits on, with the same consequences:
nothing notices if somebody edits a rule in the UI, and nothing restores these after a node rebuild unless `apply.sh` is run.
[`CLUSTER_BOOTSTRAP.md`](../../docs/ops/CLUSTER_BOOTSTRAP.md) is what has to remember, and it now lists both.

## `ej-site-down` watches availability, not scrape health

The first version was `sum(up == bool 0) > 0` — any scrape target down. **It fired on the first deploy after it went live**, and would have fired on every one
after that: a rolling update leaves the replaced pod's target failing for about five minutes while it ages out of service discovery. The alert was correct and
useless, which is the combination that gets a rule muted.

Neither `avg_over_time(up[10m]) == 0` nor `min_over_time` fixes it. When a target _disappears_ rather than reporting failure, the only samples inside the window
are the zeros, so a "down for the whole window" test still passes.

`kube_deployment_status_replicas_available{deployment=~"event-junkie.*"} == bool 0` is the deploy-stable form: a rolling update keeps at least one replica
available by definition, and zero available replicas is what "the site is down" actually means. Checked against the 13:07 deploy on 2026-08-23 — 61 samples
across the hour, every one of them zero-unavailable, while `up` went to 0 twice.

## Every rule is due on the full hour

OpenObserve aligns each rule to its own frequency, so at minute 0 every rule is due together. On staging, `ZO_ALERT_SCHEDULE_CONCURRENCY` in
`deploy/clusters/staging/openobserve.yaml` lets five run at once. The scheduler claims the oldest due rules first, every 10 seconds. So a rule can start
about 100 seconds late on the hour, and `ej-site-down` can skip one evaluation. Production still runs the chart's 50
([#7864](https://github.com/enorm-labs/event-junkie/issues/7864)).

A rule that is slow in the log on the hour is not always an expensive query. Time it alone with `scripts/o2-query.sh` before you change it.

## The traps these rules are written around

Every one was established by running things against the live instance, and every one fails **silently**: the rule looks configured, and it does nothing or
says something untrue.

1. **`time()` is frozen at the query window's start.** An age is `timestamp(x) - x`. The `time()` form under-reports by the whole window width and goes negative
   for anything newer than the window start.
2. **`count(expr == bool 0)` counts every series, always.** Measured: `count(up == bool 0)` returns 18 — the number of scrape targets — while
   `sum(up == bool 0)` returns 0, the number that are down. A site-down rule written with `count` fires permanently.
3. **`frequency` is in minutes, whatever the documentation says.** The OpenAPI schema annotates it `(seconds)` and the source carries a TODO claiming alerts
   are in seconds. Measured on this deployment: an alert created with `frequency: 1` evaluated at 11:32:00, 11:33:10, 11:34:20, 11:35:30 — a 70-second cadence,
   one minute plus scheduler slack. The first version of these rules used seconds, so `ej-site-down` asked for 60 and got **one evaluation an hour**, and
   `ej-certificate-expiry` asked for 3600 and would next have run in **two and a half months**. Nothing errored; the rules simply sat there.
4. **A `<` or `<=` condition fires when it matches zero rows, and delivers nothing.** `handlers.rs` says it outright — "payload is empty (`<`/`<=` matching zero
   rows)" — and the scheduler logs `Alert fired without notification (Deliver, payload empty: true)`. Three rules written as `value < threshold` fired seconds
   after being created, with their thresholds nowhere near crossed, told nobody, and then silenced themselves for six to twenty-four hours. **That is the worst
   combination available**: the UI shows a firing, no one is paged, and the silence window swallows the real firing behind it. Every rule here is therefore a
   `>` against an inner `< bool` comparison — `sum(x < bool 15) > 0` is 1 when a real series is below 15, and 0 rather than empty when the series is missing.
5. **A filter on a label the stream does not have is silently ignored**, widening a rule to everything rather than narrowing it to nothing. Measured:
   `count(up)` is 20 — and so are `count(up{job="kube-state-metrics"})` and `count(up{job="nonexistent-xyz"})`, because `job` is not a stored label on `up`. A
   filter on a label that _does_ exist behaves normally: `count(up{service="kube-state-metrics"})` returns nothing. So misspelling the **value** is loud and
   misspelling the **label** is silent, and only one of those is the mistake people make. Every scoping label here was checked by filtering it to a value that
   should match nothing and confirming an empty result.
6. **`trigger_condition.operator`/`threshold` gate on the ROW COUNT, not the value**, and must be `>= 1`. The value comparison has already happened — the
   scheduler rewrites the query as `({promql}) {operator} {value}` and runs that, so what comes back is "the series that crossed the line". Setting this pair to
   the rule's own operator means `ej-importer-stale` asked for **more than one** matching series and never fired, while its query returned 71 hours against a 36
   hour threshold for eight minutes straight. One field changed to `>=` produced `Alert conditions satisfied` → `Alert notification sent` →
   `POST /api/default/alert_history/_json 200` on the very next evaluation.
7. **`and` does not drop the steps where its right side is false.** `ej-artist-lookup-tick-stale` was written as `age and (max(gauge) > 0)`, to stay quiet
   before the first tick. Over a range where the gauge was 0 for two minutes and then set, the query returned the left side at every step, the whole epoch
   in minutes where the gauge was 0. The rule fired on a pod's first two minutes. A right side that is false at **every** step does empty the result, which
   is why a test against a constant looked right. Guard by arithmetic instead: `age * (max(gauge) > bool 0)` is 0 where the guard is false (#2059).
8. **`increase` misses the first sample of a counter that appears on failure, and `or vector(0)` cannot fill it.** Traefik exports its 429 counter at the
   first rejection. A staging drill put all 949 rejections into that first sample, and `increase(…[15m])` read 0. The usual fix,
   `x - (x offset 15m or vector(0))`, returns an empty result here: OpenObserve answers any `or vector(0)` with nothing, although `vector(0)` alone works.
   `ej-rate-limit-storm` therefore misses a burst shorter than one scrape, and counts every later 5-minute window in full (#1455).
9. **The period adds to a window inside the query.** A rule is a range query over its period, and one matching point is enough. The start is always the end
   minus the period, never the end of the previous run. So `increase(…[1h])` with a period of an hour reaches back two hours: on 2027-01-01
   `ej-container-restarted` mailed about a restart that was 95 minutes old. With a window of 30 minutes or more, keep the period at the frequency
   ([#7941](https://github.com/enorm-labs/event-junkie/issues/7941)). `test_gen_alerts.py` fails for a rule that does not.

**What a working firing looks like**, from `alert_history` on 2026-08-23:

```json
{"alert":"ej-importer-stale","stream":"importer_source_last_success","value":"71.94","environment":"staging"}
```

`{alert_name}`, `{stream_name}`, `{org_name}` and `{value}` substitute; **`{timestamp}` does not** — it arrives as the literal string. The ingest timestamp is
already on the row as `_timestamp`.
