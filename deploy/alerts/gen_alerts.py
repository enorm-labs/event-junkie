#!/usr/bin/env python3
"""Generate the alert rules #271 asks for, as OpenObserve v2 alert objects.

Written as a generator for the same reason `../dashboards/gen_dashboard.py` is:
the JSON repeats forty lines of scaffolding per rule, and a typo in one copy of
it produces an alert that never fires rather than an error.

## The five #271 requires, and the two that came out of building them

    site down                      -> ej-site-down
    importer failing repeatedly    -> ej-importer-stale
    a known block, and its fallback -> ej-importer-stale-blocked  (#2201)
    a source importing zero events -> ej-catalogue-emptying   (aggregate; see below)
    database disk filling          -> ej-node-disk-filling
    certificate expiry             -> ej-certificate-expiry
    a source that never worked     -> ej-source-never-succeeded   (#618)
    a source that emptied out      -> ej-source-emptied           (#700)
    a source quiet for a month     -> ej-source-quiet             (#1498)
    a source that scrapes nothing  -> ej-source-scrapes-nothing   (#4540)
    a source whose scrape collapsed -> ej-source-collapsed        (#5934)
    a data-quality share regressed -> ej-data-quality-regression  (#2604)
    metrics being dropped          -> ej-ingest-shedding          (#625)
    Kubernetes events not arriving -> ej-k8s-events-stalled       (#3198)
    translation failing open       -> ej-translations-failing      (#1301)
    Instagram access refused       -> ej-instagram-access-refused   (#3366)
    MusicBrainz failing or stuck   -> ej-musicbrainz-failing, ej-musicbrainz-backlog-stuck (#1900)
    Discogs failing or stuck       -> ej-discogs-failing, ej-discogs-backlog-stuck (#2043)
    artist lookup tick stopped     -> ej-artist-lookup-tick-stale (#2059)
    venue site check stopped       -> ej-venue-site-check-stale   (#3147)
    transit stop import stopped    -> ej-transit-stops-stale      (#4596)
    nightly passes stopped         -> ej-classification-stale, ej-instagram-stale (#3645)
    classification budget running out -> ej-classification-budget (#3645)
    sign-in mail failing or abused -> ej-signin-mail-failing, ej-signin-abuse (#4034)
    account cleanup failing or stopped -> ej-account-cleanup-failing, ej-account-cleanup-stale (#4034)
    watch conversion stopped       -> ej-watch-conversion-stale   (#5456)
    mail quota nearly used or unread -> ej-mail-quota-high, ej-mail-quota-stale (#4017)
    a node waiting for a reboot    -> ej-reboot-pending            (#419)
    a node not being patched       -> ej-patching-stalled          (#419)
    a node's patch state not read  -> ej-patch-state-missing       (#4141)
    many sources failing on DNS    -> ej-dns-fanout                 (#708)
    the rate limiter rejecting     -> ej-rate-limit-storm           (#1455)
    someone enumerating paths      -> ej-4xx-flood                  (#1455)

**The zero-events failure is two rules, not one, and they see different things.**
ADR-015's criterion 1 is per-source: a venue whose scraper still returns 200 while
writing nothing. `ej-source-emptied` is that rule, on the `importer_source_events_future`
gauge #700 added — a database-backed number, the way #618 did it for `has_succeeded`,
because the obvious signal (`importer_events_written_total`) is a Micrometer counter
that lives in the process, resets on every deploy and is absent until it first
increments, against a 24h interval. `ej-catalogue-emptying` stays as the aggregate:
it sees what no per-source rule can — the importer down, the scheduler stopped, a
database restored empty — because those empty every source at once rather than one.

**Zero is not the same as broken, which is the whole difficulty of the per-source
rule.** A venue with nothing on for three weeks — summer break, a refurbishment —
sits at zero legitimately, and its scraper is fine. So `ej-source-emptied` asks for
zero NOW against a non-zero recent history for the SAME series, not for a floor.
Both halves come from one metric, so the vector match is one-to-one on `source` and
a gap in some other metric cannot make it misfire — the failure `has_succeeded` was
created to avoid.

## Four traps, all established by running queries rather than reading docs

  1. `time()` is FROZEN at the query window's start (#610), so an age is
     `timestamp(x) - x`, never `time() - x`. Every staleness rule here depends on
     that, and the wrong form under-reports age by the whole window width.

  2. **A `<` or `<=` condition fires when it matches ZERO rows, and delivers
     nothing.** `handlers.rs:2019` says so in as many words — "payload is empty
     (`<`/`<=` matching zero rows)" — and the scheduler logs `Alert fired
     without notification (Deliver, payload empty: true)`. Measured here: three
     rules written as `value < threshold` fired within seconds of being created,
     while their thresholds were nowhere near crossed, sent nothing, and then
     silenced themselves for six to twenty-four hours. **That is the worst
     possible combination** — the UI shows a firing, no one is told, and the
     silence window blocks the real firing that follows.

     So every rule here is a `>` against an inner `< bool` comparison:
     `sum(x < bool 15) > 0` is 1 when a real series is below 15, 0 when it is
     not, and 0 — not empty — when the series is missing. Absence stops
     masquerading as a firing.

  3. **A filter on a label the stream does not have is SILENTLY IGNORED**, which
     widens a rule to everything rather than narrowing it to nothing. Measured:
     `count(up)` is 20, and so is `count(up{job="kube-state-metrics"})` and even
     `count(up{job="nonexistent-xyz"})` — `job` is not a stored label on `up`.
     A filter on a label that DOES exist behaves normally:
     `count(up{service="kube-state-metrics"})` returns no series at all. So the
     failure mode depends on whether you misspell the label or the value, and only
     one of them is loud. Every scoping label in this file has been checked by
     filtering it to a value that should match nothing and confirming an empty
     result.

  4. `count(expr == bool 0)` counts EVERY series, always — it is `sum` that
     counts the matching ones. Measured here: `count(up == bool 0)` returns 18
     (the number of scrape targets) while `sum(up == bool 0)` returns 0 (the
     number that are down). A site-down rule written with `count` fires forever
     and gets muted in week one.

## Where a firing goes

Every rule below is `enabled: true` and notifies both destinations in
`alert_objects.DESTINATIONS`: `record-only`, which POSTs the firing back into
OpenObserve as a row in `alert_history`, and `email`, which mails
`alerts@event-junkie.de` (#877). The row is the record; the mail is what reaches a
person.

**The self-reference is real and is not solved here:** an alert about OpenObserve
being down cannot be recorded by OpenObserve. That is what the external
dead-man's switch (#271 item 5, healthchecks.io) is for, and it is a different
layer on purpose.
"""

import json
import re
import sys
from pathlib import Path

from alert_objects import DESTINATIONS

ORG = "default"

# Seconds and minutes, named so the rule table reads as prose rather than arithmetic.
HOUR_S = 3600
DAY_S = 86400

_rules = []


_failure_only = []


def rule(
    name,
    description,
    promql,
    operator,
    threshold,
    *,
    stream_name,
    period_minutes,
    frequency_minutes,
    silence_minutes,
    failure_only=False,
):
    """One alert.

    `period` is the window the query runs over, in minutes; `frequency` is how
    often it is evaluated, **in minutes**; `silence` is how long a fired alert
    stays quiet before it can fire again, also in minutes.

    **The frequency unit is measured, not read.** `TriggerCondition.frequency`
    is documented as seconds — the OpenAPI schema says `(seconds)` and
    `config/src/meta/alerts/mod.rs` carries a TODO saying alerts are in seconds
    while derived streams are in minutes. On this deployment it is minutes: an
    alert created with `frequency: 1` evaluated at 11:32:00, 11:33:10, 11:34:20
    and 11:35:30 — a 70-second cadence, which is one minute plus the scheduler's
    poll slack. The first version of this file used seconds, so `ej-site-down`
    asked for 60 and got one evaluation an hour, and `ej-certificate-expiry`
    asked for 3600 and would next have run in 2.5 months. Nothing errored.

    `stream_name` is required by the API even for a PromQL alert, where the query
    names its own series. It is set to the metric the rule is mostly about, which
    is what the UI groups by.

    `failure_only` says the series the query reads is created by the first failure,
    so NO DATA is the healthy state. It never reaches OpenObserve: `--failure-only`
    prints these names for `check_alerts.py`, which then reports the rule as quiet
    when its `stream_name` exists, and as NO DATA only when that is missing too.
    The stream must exist before `apply.sh` runs: OpenObserve answers 404 to an
    alert on a missing stream. So register the failure counter at zero when the
    service starts, as `InstagramMetrics` does (#3370).
    """
    if failure_only:
        _failure_only.append(name)
    _rules.append(
        {
            "name": name,
            "org_id": ORG,
            "stream_type": "metrics",
            "stream_name": stream_name,
            "is_real_time": False,
            "enabled": True,
            "description": description,
            "query_condition": {
                "type": "promql",
                "promql": promql,
                "promql_condition": {"column": "value", "operator": operator, "value": threshold},
            },
            "trigger_condition": {
                "period": period_minutes,
                "frequency": frequency_minutes,
                "frequency_type": "minutes",
                # **`>= 1`, always, and NOT the rule's own operator.** This pair
                # gates on how many ROWS the rewritten expression returned, not on
                # the value inside them — the value comparison already happened,
                # baked into the query. "At least one series came back" is the only
                # sensible reading of it.
                #
                # Measured: with `operator` set to the rule's own `>` and
                # `threshold: 1`, `ej-importer-stale` needed MORE THAN ONE matching
                # series and never fired, though its query returned 71 hours against
                # a 36 hour threshold for eight minutes straight. Changing this one
                # field to `>=` produced `Alert conditions satisfied` -> `Alert
                # notification sent` -> `POST /api/default/alert_history/_json 200`
                # on the next evaluation.
                "operator": ">=",
                "threshold": 1,
                "silence": silence_minutes,
            },
            "destinations": list(DESTINATIONS),
        }
    )


# --- The site, from inside the cluster ---------------------------------------
#
# `up` is the Prometheus receiver's own per-target health, and it covers the BFF,
# the frontend, Traefik, the database exporter and OpenObserve in one series.
#
# **This is the in-cluster half of "site down" and it cannot be the whole thing** —
# an alerting path that runs on the node it monitors cannot report that node's
# death, which is #271's central caveat. The external probe (#584) is the other
# half and stays dormant until production has DNS.
#
# **This rule has now fired on every deploy twice, for two different reasons** —
# first with `up`, then with a bare instant availability read (#937). The importer
# is `Recreate` at one replica because two of it would double-write, so a deploy
# takes it to a real zero for about a minute. Both fixes are the same lesson: a
# deploy is indistinguishable from an outage at an instant, and separable over a
# window. Anything added here needs the same treatment, because a firing mails a
# person (#877).
rule(
    "ej-site-down",
    "One of the application's Deployments has had **zero available replicas for five solid "
    "minutes** — the BFF, the frontend or the importer. Availability rather than scrape health, "
    "because a rolling deploy is not an outage: `up` goes to 0 for the pod being replaced and "
    "stays there for about five minutes while the target ages out of service discovery. "
    "`max_over_time` rather than the instant value, because the importer is `Recreate` at one "
    "replica, so its availability does not merely look like zero during a deploy — it is zero.",
    "sum(max by (deployment) (max_over_time("
    'kube_deployment_status_replicas_available{deployment=~"event-junkie.*"}[5m]'
    ")) == bool 0)",
    ">",
    0,
    stream_name="kube_deployment_status_replicas_available",
    period_minutes=5,
    frequency_minutes=1,
    silence_minutes=30,
)


# The `sample_limit` of the gateway's `prometheus-autodiscovery` job, read from the
# post-renderer patch that sets it, so the 80% threshold below cannot drift from it.
_COLLECTOR = Path(__file__).resolve().parents[1] / "clusters" / "base" / "collector.yaml"
_LIMIT = re.search(r"scrape_configs/\d+/sample_limit\n\s+value: (\d+)", _COLLECTOR.read_text(encoding="utf-8"))
if not _LIMIT:
    sys.exit(f"gen_alerts: no sample_limit patch in {_COLLECTOR}")
SAMPLE_LIMIT = int(_LIMIT.group(1))

# **A target over `sample_limit` loses its whole scrape**, and `up` goes to 0 while
# the pod is healthy: the production importer went dark that way on 10-29 and 11-01,
# and nothing fired (#4326). A pod being replaced also reads 0 for about five
# minutes, as `ej-site-down` says. So a pod counts only when it was scraped for 20 of
# the last 30 minutes (40 samples at 30s) and never succeeded. Over seven days that
# matched both outages and none of the deploys on either cluster.
rule(
    "ej-scrape-target-down",
    "An annotated pod's scrape has failed for **20 of the last 30 minutes**, so none of its metrics "
    "reach OpenObserve and every alert on them is blind. The pod itself may be healthy: a "
    "scrape over `sample_limit` is dropped whole, and `scrape_samples_scraped` then shows "
    "how far over it is (`ej-scrape-near-limit`). Which pod: `scripts/o2-query.sh <env> promql "
    "'up{service_name=\"prometheus-autodiscovery\"} == 0'`.",
    "count((max by (k8s_pod_name) (max_over_time("
    'up{service_name="prometheus-autodiscovery"}[30m])) == 0) '
    "and (sum by (k8s_pod_name) (count_over_time("
    'up{service_name="prometheus-autodiscovery"}[30m])) > 40)) or vector(0)',
    ">",
    0,
    stream_name="up",
    period_minutes=30,
    frequency_minutes=5,
    silence_minutes=6 * 60,
)

# Weeks of warning rather than the day it happens: the importer grows by about 50
# samples a source, so 80% is a few dozen venues before the limit.
rule(
    "ej-scrape-near-limit",
    f"An annotated pod's scrape returned more than 80% of the `sample_limit` of {SAMPLE_LIMIT}. "
    "Above the limit the whole scrape is dropped and `ej-scrape-target-down` fires. Cut the "
    "pod's series, or raise the limit in `deploy/clusters/base/collector.yaml`. Which pod: "
    "`max by (k8s_pod_name)` of the same query.",
    'max(scrape_samples_scraped{service_name="prometheus-autodiscovery"})',
    ">",
    SAMPLE_LIMIT * 8 // 10,
    stream_name="scrape_samples_scraped",
    period_minutes=15,
    frequency_minutes=15,
    silence_minutes=24 * 60,
)

# --- The importer, which is what the project is for ---------------------------
#
# Not 24h, for the reason #617 gives about the dashboard panel: the interval IS
# 24h, so a 24h threshold flags the whole catalogue every day as a matter of
# routine, and an alert that fires every day is an alert that gets muted. Not
# 36h either: two failures put the second 6-hour retry at 24 + 6 + 6 = 36h, so a
# source that succeeded on it still mailed (#6049). 37h leaves that retry an hour.
rule(
    "ej-importer-stale",
    "The stalest source has not had a successful run in 37 hours, against a 24h import "
    "interval. One venue is a scraper to fix; all of them together is the importer or the "
    "database. `timestamp(x) - x` because OpenObserve freezes `time()` at the window start. "
    'Sources marked `known_blocked="true"` from `KnownBlockedSource.kt` are left to '
    "`ej-importer-stale-blocked`.",
    'max((timestamp(max by (source) (importer_source_last_success{known_blocked="false"})) '
    '- max by (source) (importer_source_last_success{known_blocked="false"})) / 3600)',
    ">",
    37,
    stream_name="importer_source_last_success",
    period_minutes=10,
    frequency_minutes=5,
    silence_minutes=12 * 60,
)

# A source whose site refuses the importer, and whose refusal we accepted rather than got around
# (#2201), fails most runs by design. Sisyphos succeeds only on weekends, through sisy.fan, so 36h
# named it every week. Muting it would hide the day sisy.fan breaks too. Eight days is one weekly
# cycle and a day: a marked source that misses a whole weekend still fires.
rule(
    "ej-importer-stale-blocked",
    "A source with an accepted block, marked in `KnownBlockedSource.kt`, has not had a successful "
    "run in 8 days. Its main page refuses us, so its other route has now failed for a whole cycle.",
    'max((timestamp(max by (source) (importer_source_last_success{known_blocked="true"})) '
    '- max by (source) (importer_source_last_success{known_blocked="true"})) / 3600)',
    ">",
    8 * 24,
    stream_name="importer_source_last_success",
    period_minutes=10,
    frequency_minutes=5,
    silence_minutes=12 * 60,
)

# The #618 gauge. A source that has never succeeded has no `last_success` series
# at all, so the rule above is structurally blind to it — which is the whole
# reason `has_succeeded` exists. The `offset 2h` half drops a source younger than
# two hours, which reads 0 until its first run (#2256).
rule(
    "ej-source-never-succeeded",
    "A source has been enabled for two hours and has never once completed a "
    "run. Different from stale and needing a different response: fix the scraper, do not "
    "wait for the retry. Blind spot closed by #618.",
    "sum((max by (source) (importer_source_has_succeeded) == bool 0)"
    " * (max by (source) (importer_source_has_succeeded offset 2h) == bool 0))",
    ">",
    0,
    stream_name="importer_source_has_succeeded",
    period_minutes=15,
    frequency_minutes=30,
    silence_minutes=24 * 60,
)

# The aggregate half of ADR-015 criterion 1. Not a stand-in any more (#700), but
# not redundant either — see the module docstring for what each of the two sees.
rule(
    "ej-catalogue-emptying",
    "Future events have fallen below 500, from a normal ~3,000. This is the failure no "
    "HTTP check sees: scrapers return 200, runs report success, and the listings empty out "
    "over a fortnight. The per-source version is `ej-source-emptied` (#700); this one stays "
    "for what that cannot see — the importer down, the scheduler stopped, a database restored "
    "empty — because those empty every source at once.",
    'sum(max(db_events{horizon="future"}) < bool 500)',
    ">",
    0,
    stream_name="db_events",
    period_minutes=30,
    frequency_minutes=10,
    silence_minutes=12 * 60,
)

# ADR-015's criterion 1, per source at last (#700). The aggregate rule above cannot
# see one venue of eighty-six go silent; this is the same failure with the source
# named, which is also the difference between "something is wrong" and a fix.
#
# `> bool 20` rather than `> bool 0` for the history side: a venue that has only
# ever listed one or two events is noise at this resolution, and the rule should
# name a source whose listing visibly collapsed. Twenty is roughly a month of
# programme for the smaller venues in the corpus.
#
# The 2d lookback FAILS CLOSED. An ingest gap shortens the history side, so the
# rule goes quiet rather than crying wolf — which is the right direction, and worth
# knowing given #625 dropped roughly half of all metric points for days.
#
# Two days, not seven (#5793): a source imports once a day, so the day before a
# collapse still holds its old count, and two days cover one missed import. Seven
# days read the whole stream, 3.4 GB on production, for 24 to 166 s per
# evaluation; two days answer in about a second.
#
# It also makes the rule blind for the first two days after the metric ships: a
# source already at zero has no `> 20` history to be contrasted against and will not
# be named, so only a collapse that happens AFTER the deploy fires this. Inherent —
# broken and legitimately empty differ only in their history — and a reason to read
# the per-source numbers by hand once rather than to widen the rule.
rule(
    "ej-source-emptied",
    "A source holds zero future events while it held more than twenty at some point in the "
    "last two days — its listing collapsed. This is ADR-015 criterion 1 per source: the scraper "
    "still returns 200 and the run still reports success, so nothing else says a word. Zero "
    "against its own history, not a floor, because a venue on summer break is legitimately "
    "empty and is not broken.",
    "sum((max by (source) (importer_source_events_future) == bool 0)"
    " * (max by (source) (max_over_time(importer_source_events_future[2d])) > bool 20))",
    ">",
    0,
    stream_name="importer_source_events_future",
    period_minutes=15,
    frequency_minutes=30,
    silence_minutes=24 * 60,
)

# What the rule above cannot see, by construction (#1498): a source that emptied
# before the 7d window, or that never held twenty, has no history to be contrasted
# against and is never named. Four sources sat at zero for a year that way. A
# duration needs no window — `importer_source_days_since_future_event` is today
# minus the source's newest event date, re-read from the database every tick —
# so this rule is a plain floor, and the summer-break objection #700 raised
# against a floor is answered by the `known_quiet` tag: `KnownQuietSource.kt`
# in the importer marks the venues checked by hand, with a date and a reason,
# and the rule selects the rest. A venue that starts publishing again drops to
# zero on its own.
#
# 30 days is longer than any venue's ordinary gap between two listings and
# shorter than a season; the three known ones were at 365 when this was written.
rule(
    "ej-source-quiet",
    "A source has held no future event for more than 30 days and nobody has said why. "
    "`ej-source-emptied` sees a collapse within a week of it; this sees the source that emptied "
    "earlier, or never held twenty, which that rule cannot name at all. The venues known to be "
    'quiet are marked `known_quiet="true"` from `KnownQuietSource.kt` and left out here — the '
    "answer to one of those is an entry with a date, not a scraper change.",
    'sum(max by (source) (importer_source_days_since_future_event{known_quiet="false"}) > bool 30)',
    ">",
    0,
    stream_name="importer_source_days_since_future_event",
    period_minutes=15,
    frequency_minutes=60,
    silence_minutes=24 * 60,
)

# The two rules above read the rows stored, and an empty scrape keeps those; this reads the
# scrape (#4540). Three days, because one empty night is normal on a daily interval. The
# `offset 3d` half needs that much history, so `--check` says NO DATA for three days after a deploy.
rule(
    "ej-source-scrapes-nothing",
    "A source has read no event for three days while it holds rows ahead, so its parser may have "
    "stopped matching. The run still reports SUCCESS and the rows stay, so no other rule sees it. "
    "A venue with nothing on stays with `ej-source-quiet`. Which source: "
    "`scripts/o2-query.sh <env> promql 'max by (source) (importer_source_last_event_count) == 0'`, "
    "against the same query on `importer_source_events_future`.",
    "sum((max by (source) (max_over_time(importer_source_last_event_count[3d])) == bool 0)"
    " * (max by (source) (importer_source_last_event_count offset 3d) == bool 0)"
    " * (max by (source) (importer_source_events_future) > bool 0))",
    ">",
    0,
    stream_name="importer_source_last_event_count",
    period_minutes=15,
    frequency_minutes=60,
    silence_minutes=24 * 60,
)

# A scrape whose stale cleanup would delete more than half of what the source holds skips the
# cleanup (#5934), so the rows stay and `ej-source-emptied` never sees zero. The importer keeps
# the run of collapses on `event_source.collapse_streak` and republishes it every tick, so "two
# runs in a row" is one gauge and survives a deploy, which the `importer_source_collapses_total`
# counter does not. Two, because one collapse can be a page served once in a bad state, and the
# third accepts the lower count and cleans. Two or more, not exactly two: two imports inside one
# evaluation interval move the streak past 2 unseen (#6166), and the silence keeps it to one mail.
rule(
    "ej-source-collapsed",
    "On two runs in a row, a source's stale cleanup would have deleted more than half of the 20 "
    "or more upcoming events it holds, so the cleanup waits for the third run. That run accepts "
    "the lower count and deletes the rest, and a re-listed event then returns under a new id "
    "without its RSVPs. A manual or forced import counts as a run, so the third can follow within "
    "minutes, and this mail can then arrive after the delete. Look at the venue's page before "
    "the next run: a listing that lost a month, a body that parsed as nothing or teasers read as "
    "events is a parser fix. An empty source keeps a rising streak and deletes nothing; "
    "ej-source-scrapes-nothing names it too. Which source: "
    "`scripts/o2-query.sh <env> promql 'max by (source) (importer_source_collapse_streak) >= 2'`, "
    "and its WARN `Skipped the stale cleanup` names both counts.",
    "sum(max by (source) (importer_source_collapse_streak) >= bool 2)",
    ">",
    0,
    stream_name="importer_source_collapse_streak",
    period_minutes=15,
    frequency_minutes=30,
    silence_minutes=24 * 60,
)

# The engine fails open (#1301): a failed call is logged and the event keeps its
# German text, so the English page shows German. An exhausted credit balance
# looks exactly like a healthy quiet night.
#
# **Only `failed` counts.** `rejected` is the engine's own plausibility guard and
# runs at a steady fifth of requests, so a rule over it measures the guard, not
# the engine (#1822).
#
# **A share, not a count.** A forced re-import of the catalogue produces a burst
# of failures that is no fault, and an engine failing every request at the
# nightly ~50 never reaches a count threshold. Both sides are unlabelled sums, so
# no series matching is involved: when everything fails the denominator is the
# `failed` series itself and the share is 1. **NO DATA is the healthy state**:
# `failed` is absent from the exposition until the first failure, and the
# `>= 5` filter leaves a thin day with no result rather than a noisy ratio.
rule(
    "ej-translations-failing",
    "More than half of the translation attempts in 24 hours failed, over at least five "
    "attempts. The engine fails open, so the page shows German to an English reader and "
    "nothing else says a word. An exhausted credit balance, a rejected key and a model "
    "outage all land here. A translation the engine's own checks refused is not a failure.",
    'sum(increase(importer_translations_total{outcome="failed"}[24h])) '
    "/ (sum(increase(importer_translations_total[24h])) >= 5)",
    ">",
    0.5,
    stream_name="importer_translations_total",
    period_minutes=15,
    frequency_minutes=30,
    silence_minutes=12 * 60,
    failure_only=True,
)

# The Instagram pass stops at the first refused access, because a missing
# permission or an expired token fails every venue alike (ADR-048). Nothing else
# shows it: the drafts simply stop arriving. One refusal is enough, so a count.
# NO DATA is the healthy state, as for the translation rule: the series is absent
# until the first refusal, and absent on a cluster where the drafts are off.
rule(
    "ej-instagram-access-refused",
    "The Instagram pass was refused access in the last 24 hours: an expired or revoked "
    "token (Graph error 190), or a permission the Meta app lost (10, 200). No venue's "
    "posts are read until a person fixes the token or the app. The importer log names "
    "the error.",
    'sum(increase(instagram_graph_errors_total{kind="refused"}[24h]))',
    ">",
    0,
    stream_name="instagram_graph_errors_total",
    period_minutes=15,
    frequency_minutes=60,
    silence_minutes=24 * 60,
    failure_only=True,
)

# MusicBrainz and Wikimedia fail quietly too: a lookup that errors leaves the row
# unchecked, and the artist page simply goes without its links, picture and lead
# (#1900). Two shapes. A share of errors, like the translation rule: MusicBrainz
# answers 503 in bursts and times out in slow spells, and the client retries a 503,
# a timeout and a reset connection three times each (#5798), so a counted error is
# one that outlasted them. The week before these rules held at most 3 % errors on
# either cluster, with 100 to 150 lookups a day. And a backlog that never reaches
# zero: both gauges read 0 between imports once the backfill drained, so a minimum
# above zero over two days is a sweep that stopped, not a busy one.
# The share also needs ten errors. A pod start restarts the counter, so after a
# reboot the 24-hour window holds about an hour, and the first pass alone passes
# the lookup floor: 6 errors in 23 lookups fired on staging at a real 10 % (#5765).
rule(
    "ej-musicbrainz-failing",
    "More than a quarter of the MusicBrainz lookups in 24 hours failed, with at least ten "
    "errors over at least twenty lookups. A 503, a timeout and a reset connection are each "
    "retried three times over about a minute, so this is an outage, a block or a long slow "
    "spell, not a burst. Any other error status fails at once. The rows stay unchecked and "
    "their artist pages lose links, pictures and Wikipedia leads. Read the importer log for "
    "`MusicBrainz`.",
    '(sum(increase(importer_musicbrainz_lookups_total{state="error"}[24h])) >= 10) '
    "/ (sum(increase(importer_musicbrainz_lookups_total[24h])) >= 20)",
    ">",
    0.25,
    stream_name="importer_musicbrainz_lookups_total",
    period_minutes=15,
    frequency_minutes=30,
    silence_minutes=12 * 60,
    failure_only=True,
)

rule(
    "ej-musicbrainz-backlog-stuck",
    "Artist rows have waited for their MusicBrainz lookup (`importer_musicbrainz_unchecked`) "
    "or their entity read (`importer_musicbrainz_unenriched`) for two whole days. Both drain "
    "on the artist lookup tick and read 0 in between, so a floor above zero is a tick that stopped. "
    "Read the importer log for `MusicBrainz` and `Entity read`.",
    "sum(min(min_over_time(importer_musicbrainz_unchecked[48h])) > bool 0) "
    "+ sum(min(min_over_time(importer_musicbrainz_unenriched[48h])) > bool 0)",
    ">",
    0,
    stream_name="importer_musicbrainz_unchecked",
    period_minutes=60,
    frequency_minutes=60,
    silence_minutes=24 * 60,
)

# Discogs, the second index for the rows MusicBrainz marks NONE (ADR-035), fails the
# same quiet way: an errored row stays unchecked and its page goes without a link. The
# same two shapes, the same thresholds. A counted 429, timeout or reset connection has
# outlasted three retries 20 s apart, so it is a block or an outage (#5798). The backlog drains 100 per tick, about
# every seven minutes, so 2,000 rows take about two and a half hours, well inside two days.
# The share needs ten errors for the MusicBrainz rule's reason: a pod start restarts the
# counter, so after a reboot the window holds about an hour (#5765).
# Each rule attaches to the stream it reads. OpenObserve refuses a rule on a stream with
# no rows, and a cluster with the lookup off never writes the counter: there
# `apply-alerts` skips `ej-discogs-failing` and says so. The lookup is on in both clusters.
rule(
    "ej-discogs-failing",
    "More than a quarter of the Discogs lookups in 24 hours failed, with at least ten "
    "errors over at least twenty lookups. A 429, a timeout and a reset connection are each "
    "retried three times, 20 s apart. Any other error status, such as the 401 of a revoked "
    "consumer key, fails at once. So this is a revoked key, a block or an outage. The rows stay "
    "unchecked and their artist pages go without a Discogs link. Read the importer log "
    "for `Discogs`.",
    '(sum(increase(importer_discogs_lookups_total{state="error"}[24h])) >= 10) '
    "/ (sum(increase(importer_discogs_lookups_total[24h])) >= 20)",
    ">",
    0.25,
    stream_name="importer_discogs_lookups_total",
    period_minutes=15,
    frequency_minutes=30,
    silence_minutes=12 * 60,
    failure_only=True,
)

rule(
    "ej-discogs-backlog-stuck",
    "Artist rows MusicBrainz does not know have waited for their Discogs lookup "
    "(`importer_discogs_unchecked`) for two whole days. The backlog drains 100 per tick "
    "and reads 0 in between, so a floor above zero is a tick that stopped. Read the "
    "importer log for `Discogs`.",
    "sum(min(min_over_time(importer_discogs_unchecked[48h])) > bool 0)",
    ">",
    0,
    stream_name="importer_discogs_unchecked",
    period_minutes=60,
    frequency_minutes=60,
    silence_minutes=24 * 60,
)

# The lookups run on one scheduled tick (#2051), which writes the gauge when it
# finishes. The backlog rules above only see a stopped tick while a backlog exists, so
# a tick that died with nothing owed would stay silent until new artists arrived. An
# hour is about four missed ticks. Each of the four passes stops at a 12-minute budget
# (#2896), so even a tick in a brownout ends inside the hour.
# The gauge reads 0 until the first tick finishes and stays 0 while the tick is off, so
# the age is multiplied by `> bool 0`. Not `and (… > 0)`: OpenObserve's `and` did not
# drop the steps where the right side was false, and the rule fired on a pod's first
# two minutes with the whole epoch as the age.
rule(
    "ej-artist-lookup-tick-stale",
    "The artist lookup tick (MusicBrainz, its enrichment, Discogs, the occupations, the genres) has "
    "not finished in an hour, against a five-minute interval. New artists get no verdict "
    "and no links. First search the importer log for `MusicBrainz unavailable`: many lines "
    "mean a MusicBrainz brownout. A pass it holds ends with `stopped at its time budget`, "
    "then the tick writes `Artist lookup tick`. A stopped tick writes nothing after its last "
    "`Artist lookup tick` line. `timestamp(x) - x` because OpenObserve freezes `time()` at "
    "the window start.",
    "((timestamp(max(importer_artists_lookup_tick_last_success)) "
    "- max(importer_artists_lookup_tick_last_success)) / 60) "
    "* (max(importer_artists_lookup_tick_last_success) > bool 0)",
    ">",
    60,
    stream_name="importer_artists_lookup_tick_last_success",
    period_minutes=10,
    frequency_minutes=5,
    silence_minutes=12 * 60,
)

# The venue site check runs once a month, at 05:15 UTC on the 1st, and a failed pass
# leaves only an ERROR line. The gauge stamps a pass that finished, and the importer
# seeds it at start from the newest stored check, so a rollout does not reset the age.
# 33 days covers a 31-day month and the pass itself, so a pass that failed on the 1st
# fires before the next one is due. `> bool 0` as in `ej-artist-lookup-tick-stale`.
rule(
    "ej-venue-site-check-stale",
    "The monthly venue site check has not finished a pass in 33 days. It runs at 05:15 UTC "
    "on the 1st, so that pass failed or did not start. Venues without an importer go unchecked "
    "and none reaches the review list. Read the importer log for `Venue site check`; "
    "`POST /api/admin/venues/site-check` runs a pass now.",
    "((timestamp(max(importer_venues_site_check_last_success)) "
    "- max(importer_venues_site_check_last_success)) / 3600) "
    "* (max(importer_venues_site_check_last_success) > bool 0)",
    ">",
    33 * 24,
    stream_name="importer_venues_site_check_last_success",
    period_minutes=60,
    frequency_minutes=60,
    silence_minutes=24 * 60,
)

# The station import runs once a quarter, at 04:45 UTC on the 2nd of January, April, July
# and October, and a failed one keeps the stored rows and leaves only an ERROR line. The
# gauge stamps an import that replaced the rows, and the importer seeds it at start from
# the newest stored row. 95 days is the longest quarter (92) plus the import and slack.
# `> bool 0` as in `ej-artist-lookup-tick-stale`, so an import that never ran stays quiet.
rule(
    "ej-transit-stops-stale",
    "The quarterly VBB stop import has not replaced the stations in 95 days. It runs at 04:45 "
    "UTC on the 2nd of January, April, July and October, so that import failed or did not "
    "start. The venue pages keep the old stations. Read the importer log for `Transit stop "
    "import`; `POST /api/admin/transit-stops/import` runs an import now.",
    "((timestamp(max(importer_transit_stops_import_last_success)) "
    "- max(importer_transit_stops_import_last_success)) / 3600) "
    "* (max(importer_transit_stops_import_last_success) > bool 0)",
    ">",
    95 * 24,
    stream_name="importer_transit_stops_import_last_success",
    period_minutes=60,
    frequency_minutes=60,
    silence_minutes=24 * 60,
)

# The two daily passes that call a model: classification at 04:00 UTC, the Instagram
# drafts at 04:30 (#3645). A failed pass leaves only an ERROR line. Each gauge stamps a
# pass that ended, and the runner seeds it with its start time, so a release that
# breaks the pass ages from the deploy instead of hiding at 0. 28 hours covers a day,
# the pass itself and a start just after one. The gauge is 0 where the pass is off
# (classification on staging), and `> bool 0` keeps that quiet, as in
# `ej-artist-lookup-tick-stale`. A refused Instagram access is not stamped, so a token
# left unfixed for a day fires this too, after `ej-instagram-access-refused`.
rule(
    "ej-classification-stale",
    "The nightly event classification has not ended a pass in 28 hours. It runs at 04:00 "
    "UTC, so that pass failed or did not start. Unsure events get no suggestion. Read the "
    "importer log for `Nightly event classification`.",
    "((timestamp(max(importer_classification_last_success)) "
    "- max(importer_classification_last_success)) / 3600) "
    "* (max(importer_classification_last_success) > bool 0)",
    ">",
    28,
    stream_name="importer_classification_last_success",
    period_minutes=60,
    frequency_minutes=60,
    silence_minutes=24 * 60,
)

rule(
    "ej-instagram-stale",
    "The Instagram pass has not ended in 28 hours. It runs at 04:30 UTC, so that pass "
    "failed, did not start, or was refused access. No venue's posts become drafts. Read "
    "the importer log for `The Instagram pass`.",
    "((timestamp(max(instagram_pass_last_success)) "
    "- max(instagram_pass_last_success)) / 3600) "
    "* (max(instagram_pass_last_success) > bool 0)",
    ">",
    28,
    stream_name="instagram_pass_last_success",
    period_minutes=60,
    frequency_minutes=60,
    silence_minutes=24 * 60,
)

# Classification stops before its next call once the month's tokens reach
# `monthly-token-budget`, and then no pass runs until the 1st. 80 % warns first. In
# October 2026 production spent about 72,000 tokens a night, 74 % of the 3 M budget
# over a month, so the rule fires only when spending rises. The budget is a gauge
# because the chart sets it per cluster. Staging has no tokens series (the check is
# off there), so the query is empty, which `failure_only` reports as quiet.
rule(
    "ej-classification-budget",
    "Event classification has used 80 % of this month's token budget. At 100 % every run "
    "stops until the 1st. Raise `importer.eventClassification.monthlyTokenBudget` or "
    "lower `maxPerRun`, or let it stop.",
    "max(importer_data_quality_classification_tokens) / max(importer_classification_token_budget)",
    ">",
    0.8,
    stream_name="importer_classification_token_budget",
    period_minutes=60,
    frequency_minutes=60,
    silence_minutes=24 * 60,
    failure_only=True,
)

# --- Data quality, against its own week (#2604) --------------------------------
#
# Pillar 2 of `docs/DATA_QUALITY_STRATEGY.md`. The importer's 03:00 snapshot compares
# each source's `QualityIssue` shares with their median over the seven days before, in
# `data_quality_snapshot`, and sets `data_quality_regression{source,metric}` to 1 for a
# share more than ten points worse on a source with at least ten events, when the
# share also counts at least three more events than the median implies (#4794)
# (`DataQualityRegressionCheck`). `missingPrice` is judged over the events of the next
# 30 days only, and its ten-event minimum counts those (#4420). The comparison happens in the importer because the
# baseline is the table; PromQL would need a week of gauge history, which a restart
# empties until the next 03:00.
#
# The gauge holds its value until the next snapshot, so a regression fires once and
# the 24h silence covers the rest of the day. The period is 5 minutes, as for
# `ej-site-down`, because a 60-minute one keeps a terminated pod's last 1 in the
# window, and `max` lets it outvote the new pod's republished 0 (#3385). The `bool`
# keeps an all-zero day a 0 rather than an empty result (trap 2). At start the
# importer republishes the gauge from today's stored rows (#3223). A restart before
# the day's 03:00 snapshot leaves no series until 03:00, and `--check` reports NO
# DATA in that window.
rule(
    "ej-data-quality-regression",
    "A source's data quality got worse overnight: one of its `QualityIssue` shares is more than "
    "ten points above its own 7-day median, and at least three events more than that median "
    "implies, on a source with at least ten events. A scraper "
    "that lost a field or a normalizer change is the usual cause. `flaggedAtImport` counts "
    "only the flags that kept a value out of an event (SLUGLESS_ARTIST, NON_ARTIST_NAME, "
    "HELD_BACK_PROMOTER_NAME, GENRE_EQUALS_TITLE, NON_GENRE_TOKEN), not the review flag "
    "UNCERTAIN_PARTY_FEATURE (#3148). A metric whose field the source declares as an accepted "
    "limitation (`VenueLimitations`) is not judged (#3195), nor are the review queues "
    "titleDerivedSingletons and titleDerivedUnmatched (#3314). missingPrice counts only the events "
    "that start in the next 30 days, because a far-ahead night rarely has a presale yet (#4420). "
    "The importer's WARN line "
    "`Data quality regressed` names the source, the metric and both numbers; "
    "`GET /api/admin/data-quality/worklist?issue=<metric>&source=<slug>` lists the events.",
    "sum(max by (source, metric) (data_quality_regression) > bool 0)",
    ">",
    0,
    stream_name="data_quality_regression",
    period_minutes=5,
    frequency_minutes=60,
    silence_minutes=24 * 60,
)

# --- The platform underneath --------------------------------------------------
#
# The node's filesystem rather than `pg_database_size_bytes`: the database is
# 18 MB and the disk is 75 GB, so what actually fills this node is Parquet, WAL
# and container logs. A ratio rather than bytes, so it survives a resize.
# Each side is reduced per node before the division: the two series carry their
# own `start_time` label, so a one-to-one division can match nothing (#5784).
rule(
    "ej-node-disk-filling",
    "Less than 15% of the node's filesystem is free. The database is a rounding error here "
    "— what fills this disk is OpenObserve's WAL, container logs and images. A ratio, not "
    "a byte count, so a node resize does not silently invalidate the threshold.",
    "sum(min(min by (k8s_node_name) (k8s_node_filesystem_available)"
    " / max by (k8s_node_name) (k8s_node_filesystem_capacity)) * 100 < bool 15)",
    ">",
    0,
    stream_name="k8s_node_filesystem_available",
    period_minutes=15,
    frequency_minutes=5,
    silence_minutes=6 * 60,
)

# 14 days is two full renewal attempts' worth of warning: cert-manager renews at
# 30 days remaining, so anything still inside 14 has already failed twice.
# `min` comes before the subtraction: OpenObserve 1.1 rejects arithmetic on the raw series in a
# range query with "vector cannot contain metrics with the same labelset", so the rule never fired.
rule(
    "ej-certificate-expiry",
    "The soonest-expiring certificate is inside 14 days. cert-manager renews at 30 days "
    "remaining, so reaching 14 means renewal has already failed — silently, because nothing "
    "crashes when a certificate ages.",
    "sum((min(certmanager_certificate_expiration_timestamp_seconds) "
    "- timestamp(min(certmanager_certificate_expiration_timestamp_seconds))) / 86400 < bool 14)",
    ">",
    0,
    stream_name="certmanager_certificate_expiration_timestamp_seconds",
    period_minutes=60,
    frequency_minutes=60,
    silence_minutes=24 * 60,
)

# --- Whether any of the above can be believed ---------------------------------
#
# #625: for days, roughly half of all metric points were dropped before storage,
# and every rule above would have gone quiet without anything looking wrong. An
# alert set that cannot tell "quiet" from "blind" is worse than none.
#
# **These are two rules because the obvious one-rule version cannot fire.** The
# first draft was
#
#     sum(rate(send_failed[5m])) + sum(rate(enqueue_failed[5m]))
#
# and `--check` returned NO DATA for it while both halves were healthy. The reason
# is worth keeping: a collector only exports `enqueue_failed` once something has
# actually failed to enqueue, so after the gateway restarts the series does not
# exist — and a binary operation with an empty side yields an empty result, not
# the other side's value. **The composite rule is therefore un-fireable during
# exactly the normal operation it is supposed to watch**, and would have looked
# fine in the UI. Measured: the sum returned 0 series over the rule's own 15
# minute window; `send_failed` alone returned 16 points over the same window.
#
# So: one rule per signal, never a sum across an absent side. **The loss shows in
# `send_failed`, and only there.** A staging drill (the collector cut off
# from OpenObserve for 10 minutes) dropped 9973 points through `send_failed` after
# five minutes of retries, while the queue reached 10% and `receiver_refused`
# stayed 0 (#1964). Collector 0.158 creates that counter on the first failure and
# names it without `_total`, so NO DATA is this rule's healthy state, the same as
# `ej-translations-failing`. `stream_name` is the queue gauge, which always exists,
# because OpenObserve refuses a rule on a stream with no rows. The dropped points
# arrive late, when the queue drains, stamped inside the rule's 15-minute window.
rule(
    "ej-ingest-shedding",
    "The collector is dropping metric points it could not deliver to OpenObserve. That means "
    "the other rules are evaluating a sample rather than the data — a gap that looks exactly "
    "like a healthy quiet period. #625 ran at ~51% loss for days before anybody noticed, and "
    "none of these rules would have said so.",
    "sum(rate(otelcol_exporter_send_failed_metric_points[5m]))",
    ">",
    0,
    stream_name="otelcol_exporter_queue_size",
    period_minutes=15,
    frequency_minutes=5,
    silence_minutes=2 * 60,
    failure_only=True,
)

rule(
    "ej-ingest-queue-saturated",
    "The collector's export queue is over 80% full — backpressure, and the step before it "
    "starts dropping points it can never retry. Both series here exist at all times, which "
    "is why this watches queue depth rather than the enqueue-failure counter that only "
    "appears after the damage.",
    "max(otelcol_exporter_queue_size) / max(otelcol_exporter_queue_capacity) * 100",
    ">",
    80,
    stream_name="otelcol_exporter_queue_size",
    period_minutes=15,
    frequency_minutes=5,
    silence_minutes=2 * 60,
)

# #3198: after an API-server restart, production's `k8sobjects` watches got
# `forbidden`, closed, and never retried. `k8s_events` was empty for 20.5 hours.
# Only the `events` receiver: pods, nodes and deployments can be quiet for an
# hour on a healthy cluster. Staging's quietest hour held 58 records.
# `< bool 1` inside `> 0`, per trap 2. The counter keeps its series while the
# watch is dead, so a stall reads 0, not empty.
rule(
    "ej-k8s-events-stalled",
    "The collector accepted no Kubernetes event in an hour, so `k8s_events` is empty and the "
    "events dashboard shows nothing. A healthy cluster never has a quiet hour: CoreDNS alone "
    "warns every few minutes. The usual cause is a `k8sobjects` watch that died at an "
    "API-server restart and did not retry (#3198). Delete the gateway collector pod; the "
    "StatefulSet recreates it. The events of the gap are lost.",
    'sum(increase(otelcol_receiver_accepted_log_records{receiver="k8sobjects/events"}[1h])) < bool 1',
    ">",
    0,
    stream_name="otelcol_receiver_accepted_log_records",
    period_minutes=60,
    frequency_minutes=15,
    silence_minutes=6 * 60,
)


# --- The image cache, which shipped with no instrumentation at all ------------
#
# ADR-019 and ADR-020 built the whole subsystem and #880 added its meters. Two of
# them are alertable and the rest are deliberately not; the split is worth stating
# because the absence looks like an oversight otherwise.
#
# **The backfill gauges get no rule.** `images_urls{state="pending"}` and
# `images_derivatives_backlog` are large and falling for days after a rollout, by
# design — that IS the backfill — so any threshold either pages through normal
# operation or is set so high it means nothing. #880's ask was that "is the
# backfill done" become a query rather than a log grep, and a query is what those
# two are. The dashboard is where they belong.
#
# **Both rules below survive trap 2 only because their counters are registered at
# zero.** A Micrometer counter is absent from the exposition until it first
# increments, and `missing` on a healthy origin never increments at all — so
# without `ImageServingMetrics` creating all four outcomes up front, `rate()` over
# an absent series is empty, the comparison yields nothing, and the rule is
# un-fireable in exactly the state it exists to watch. That is `ej-ingest-shedding`'s
# lesson applied before it could cost anything.

rule(
    "ej-image-objects-missing",
    "A variant row named an object the bucket does not have. **This is the shape of a sweep "
    "that deleted something it should have kept** — the visitor gets a 404 where a card should "
    "be, and until now the only trace was a warning in a log nobody reads.",
    'sum(rate(bff_images_served_total{outcome="missing"}[15m]))',
    ">",
    0,
    stream_name="bff_images_served_total",
    period_minutes=15,
    frequency_minutes=5,
    silence_minutes=6 * 60,
)

# Separate from the rule above rather than one rule over both outcomes, because the
# two need different responses: that one is our data being wrong, this one is the
# bucket being unreachable while the data is fine. Conflating them is the mistake
# #618 records for `last_success` and `has_succeeded`.
#
# **Two failed reads in 15 minutes, not one.** A lone 503 after four SDK attempts
# fired it with nothing wrong (#6090). One failure reads 0.0011, two read 0.0022.
# The smallest real outage had 4 in 18 minutes (OPENOBSERVE.md).
rule(
    "ej-image-store-unreachable",
    "The BFF cannot read Object Storage, so every image that is not already in memory is a "
    "503. Serving degrades quietly: cards already cached keep working, which is what makes "
    "this hard to notice from the outside.",
    'sum(rate(bff_images_served_total{outcome="unavailable"}[15m]))',
    ">",
    0.0015,
    stream_name="bff_images_served_total",
    period_minutes=15,
    frequency_minutes=5,
    silence_minutes=2 * 60,
)


# #796. A venue editing its robots.txt and a venue redesigning its markup both
# surface as "this source is failing", and they need opposite responses: a URL
# change or dropping the source, versus a scraper repair. Merging them throws that
# away at the last step, which is why the tag is its own constant
# (ScrapeFailureReasons.kt). It is also the one importer failure that arrives
# without anything of ours changing.
#
# **`> 0` rather than a rate, and a whole day of silence.** One occurrence means a
# venue's rules now forbid a path we read, and it stays true until somebody acts.
# Every later run re-trips it, so a short silence re-fires all day on one decision.
#
# **`--check` reports NO DATA here, and that is the healthy state.** The README
# reads NO DATA as "can never fire", which is right for a gauge and wrong for a
# counter: one that never incremented is absent from the exposition (#880). No
# venue forbids us, so there is no series. The inverse of the `has_succeeded` case.
#
# **No `by (source)`.** The notification template substitutes `{alert_name}`,
# `{stream_name}`, `{org_name}` and `{value}` — never a label — so grouping would
# only change what `{value}` means. The description carries the query instead.
#
# **`robots_unreadable` gets no rule, and the omission is the decision.** A source
# stuck there stops advancing `importer_source_last_success` and lands in
# `ej-importer-stale`; a second rule would fire beside it and be the one that gets
# muted. There is no retry-budget series to write one against anyway. PLATFORM_SETUP.md §7.
rule(
    "ej-robots-disallowed",
    "A venue's robots.txt now forbids a path we scrape, so the importer is correctly refusing "
    "to fetch it. **This is a decision, not a repair**: the answer is a different URL, or "
    "removing the source, and no scraper change fixes it. Which venue: "
    "`SELECT name, robots_txt_url, last_error FROM event_source WHERE robots_allowed = false`.",
    'sum(increase(importer_scrape_failures_total{reason="robots_disallowed"}[1h]))',
    ">",
    0,
    stream_name="importer_scrape_failures_total",
    period_minutes=60,
    frequency_minutes=15,
    silence_minutes=24 * 60,
    failure_only=True,
)

# --- Accounts: the sign-in mail and the deletion route (#4034) -------------------
#
# Sign-in is the only way into an account, and a relay outage answers every visitor
# with a 503 and tells nobody. `InactiveAccountCleanup` is the deletion route the
# privacy notice promises (LEGAL.md §7.1), and it counts a failed step and goes on.
# `AccountMetrics` registers every outcome at zero, so the counter streams exist on
# both clusters before the first failure and no rule here needs `failure_only`.
#
# The mail rules read `bff_auth_link_total`. `mail_unavailable` is a cluster with no
# mail sender (ADR-054), which both clusters have, so it is a broken Secret, not a
# choice. `ip_throttled` is one client over 20 links an hour per pod; 50 in an hour is
# several clients, or one client spread over both pods for more than an hour.
rule(
    "ej-signin-mail-failing",
    "A sign-in link did not go out in the last 15 minutes: the relay refused or did not answer "
    "(`mail_failed`), or the BFF has no mail sender (`mail_unavailable`). The visitor got a 503 "
    "and cannot sign in. The BFF log has `Could not send sign-in mail` with the relay's "
    "exception; check Scaleway TEM's status and quota (ADR-054). For `mail_unavailable`, check "
    "the `event-junkie-mail` Secret and `mail.existingSecret`.",
    'sum(increase(bff_auth_link_total{outcome=~"mail_failed|mail_unavailable"}[15m]))',
    ">",
    0,
    stream_name="bff_auth_link_total",
    period_minutes=15,
    frequency_minutes=5,
    silence_minutes=2 * 60,
)

rule(
    "ej-signin-abuse",
    "More than 50 requests for a sign-in link were refused with a 429 in an hour, because their "
    "client asked for more than 20 links an hour. Something is requesting links for many "
    "addresses. No mail went out for them. The BFF log has a `Sign-in link request: "
    "ip_throttled` line for each, and logs no client address. Read the volume and the hours "
    "before you change `LINKS_PER_CLIENT_PER_HOUR` in `SignInLinks.kt`.",
    'sum(increase(bff_auth_link_total{outcome="ip_throttled"}[1h]))',
    ">",
    50,
    stream_name="bff_auth_link_total",
    period_minutes=60,
    frequency_minutes=15,
    silence_minutes=6 * 60,
)

# `failed` counts a cleanup step that threw, `warn_failed` a deletion warning the relay
# refused. Either one in a day is worth a person: the step's rows wait for the next
# pass, and an unsent warning blocks that account's deletion.
rule(
    "ej-account-cleanup-failing",
    "The daily account cleanup had a failed step or a refused deletion warning in the last 24 "
    "hours. Expired data stays until a pass holds, and an account that was not warned is not "
    "deleted. Read the BFF log for `Account cleanup`: each failed step is a WARN with its "
    "exception.",
    'sum(increase(bff_accounts_cleanup_total{outcome=~"failed|warn_failed"}[24h]))',
    ">",
    0,
    stream_name="bff_accounts_cleanup_total",
    period_minutes=15,
    frequency_minutes=60,
    silence_minutes=24 * 60,
)

# The counters above move only when a pass deletes rows, so a quiet day and a dead job
# read the same on them. The gauge stamps a pass with no failed step, and the job seeds
# it with its start time, so a release that breaks the job ages from the deploy. The
# job runs at 04:30 Europe/Berlin on every replica. 26 hours is a day, the 25-hour day
# of the autumn clock change and the pass itself. `> bool 0` as in
# `ej-artist-lookup-tick-stale`.
rule(
    "ej-account-cleanup-stale",
    "The daily account cleanup has not ended a pass without a failed step in 26 hours. It runs "
    "at 04:30 Europe/Berlin, so that pass failed or did not start. Inactive accounts, expired "
    "links and sessions stay, against what the privacy notice promises. Read the BFF log for "
    "`Account cleanup`. `timestamp(x) - x` because OpenObserve freezes `time()` at the window start.",
    "((timestamp(max(bff_accounts_cleanup_last_success)) "
    "- max(bff_accounts_cleanup_last_success)) / 3600) "
    "* (max(bff_accounts_cleanup_last_success) > bool 0)",
    ">",
    26,
    stream_name="bff_accounts_cleanup_last_success",
    period_minutes=60,
    frequency_minutes=60,
    silence_minutes=24 * 60,
)

# A watch becomes a follow, and its bell rings, only when this pass runs (#5214).
# `bff_account_watch_total{action="converted"}` reads 0 on an idle run and on a failing
# one alike, so the gauge stamps a run that held, and the job seeds it with its start
# time, as in `ej-account-cleanup-stale`. The job runs every five minutes on every
# replica, so an hour is about eleven missed runs, as in `ej-artist-lookup-tick-stale`.
rule(
    "ej-watch-conversion-stale",
    "The watch conversion has not held a run in an hour, against a five-minute interval. "
    "No watch becomes a follow, and no account gets the bell for a new Berlin date of an act "
    "it watches. Read the BFF log for `Watch conversion failed`: each failed run is a WARN with "
    "its exception. A healthy run writes `Watch conversion:` even when it converts nothing. "
    "`timestamp(x) - x` because OpenObserve freezes `time()` at the window start.",
    "((timestamp(max(bff_account_watch_conversion_last_success)) "
    "- max(bff_account_watch_conversion_last_success)) / 60) "
    "* (max(bff_account_watch_conversion_last_success) > bool 0)",
    ">",
    60,
    stream_name="bff_account_watch_conversion_last_success",
    period_minutes=10,
    frequency_minutes=5,
    silence_minutes=12 * 60,
)

# --- The Scaleway mail quota (#4017) ---------------------------------------------
#
# The quota stops all mail when it is used up, sign-in links included. The BFF reads
# the project's count hourly on production only, because both clusters send from one
# project. `MailQuotaMetrics` registers the gauges on every cluster, so both rules have
# a stream on staging too and read 0 there. The limit is a setting, because Scaleway's
# API does not return it. The 300 mails the plan includes are free, and past them
# each mail is billed and still sent, so they are not a rule.
rule(
    "ej-mail-quota-high",
    "The Scaleway project has sent 80 % of this month's mail quota (ADR-054). At 100 % "
    "Scaleway stops every mail, sign-in links included, until the 1st. Ask Scaleway to raise "
    "the quota, then raise `mailQuota.limit`. If the mail is not from real visitors, pause "
    "sign-up (docs/ops/EMAIL.md, Pausing sign-up). `scripts/tem-quota.sh` shows the count.",
    "max(bff_mail_quota_sent) / max(bff_mail_quota_limit)",
    ">=",
    0.8,
    stream_name="bff_mail_quota_limit",
    period_minutes=60,
    frequency_minutes=60,
    silence_minutes=24 * 60,
)

# Hourly reads, so a day without one is a broken key, a refused egress or a dead
# job, and the rule above reads an old count. Staging never reads, and `> bool 0`
# keeps its zero gauge quiet, as in `ej-account-cleanup-stale`.
rule(
    "ej-mail-quota-stale",
    "The BFF has not read the Scaleway mail count in 26 hours, so `ej-mail-quota-high` "
    "watches an old number. Read the BFF log for `Mail quota`: a failed read is a WARN with "
    "its exception. A 403 is the read-only key (docs/CREDENTIALS.md #29a), a timeout the "
    "`-allow-scaleway-api` network policy.",
    "((timestamp(max(bff_mail_quota_last_success)) "
    "- max(bff_mail_quota_last_success)) / 3600) "
    "* (max(bff_mail_quota_last_success) > bool 0)",
    ">",
    26,
    stream_name="bff_mail_quota_last_success",
    period_minutes=60,
    frequency_minutes=60,
    silence_minutes=24 * 60,
)

# --- The edge, as Traefik counts it --------------------------------------------
#
# The per-source rate limit is generous for carrier-NAT visitors, and nothing said
# when that assumption broke (#1455). The entrypoint counter sits outside every
# middleware, so it carries the limiter's 429s. The gateway overwrites `service`
# with `traefik`, so `code` is the label to scope by; `code="999"` returns nothing.
#
# Traefik exports the 429 series at its first rejection, so `increase` misses the
# first scrape: a staging drill put all 949 rejections in one sample and read 0. A
# second drill read 2445. `offset … or vector(0)` would count the first sample, but
# OpenObserve returns nothing for `or vector(0)`.
#
# A probe scanner the limit stops is one burst of 250-300 rejections inside one
# 30-second scrape, sometimes two a few minutes apart. A total over 15 minutes mailed
# for six of them in seven days (#6252). So the rule asks for more than 20 in EVERY
# 5-minute window across 15 minutes. Over eight days of production its maximum was 0.
# A 10-minute range would have fired once, on two bursts 5 minutes apart, so 15 is
# the shortest safe range. The period is 20: the 15-minute range plus the 5-minute
# window of its first step.
rule(
    "ej-rate-limit-storm",
    "Traefik's rate limits rejected more than 20 requests in every 5-minute window for 15 "
    "minutes: 50/s per source, or 100 in flight per host, which answer the same bare 429. "
    "This is a storm that lasts, not a scanner's burst: the limit stops a probe scanner "
    "in seconds, and one burst does not fire this rule. Production rejected none in the "
    "week before this rule, and one first visit spends about 30 of a 250-request burst. "
    "Either a client keeps coming back to the limit, or a shared carrier-NAT address is "
    "over it and visitors get half-loaded pages. No log holds the address. Read the user "
    "agents of the frontend's access lines in the 20 minutes before it fired. One "
    "scanner's name over many 403s and 404s is the limit working. Browser agents across "
    "ordinary pages suggest a shared address, and only then is `ingress.rateLimit` worth "
    "weighing.",
    'min_over_time(sum(increase(traefik_entrypoint_requests_total{code="429"}[5m]))[15m:1m])',
    ">",
    20,
    stream_name="traefik_entrypoint_requests_total",
    period_minutes=20,
    frequency_minutes=5,
    silence_minutes=6 * 60,
    failure_only=True,
)

# A week of production as a 30-minute rate: 99th percentile 2.0/s, maximum 2.6/s. Scanners
# bursting at 11.7/s for five minutes come several times a day, and the 30-minute window
# averages them out. 5/s is twice the worst half hour. Our own weekly Nuclei pass is
# throttled in dast.yml to stay under it. Two passes at once exceed it, so scheduled
# jobs run only in this repository (#3090). Traefik creates a `code` series at the first
# request with that code, so a cluster that has answered no 4xx yet reads empty (#5426).
rule(
    "ej-4xx-flood",
    "More than 5 client errors a second for 30 minutes, against a week's worst of 2.6/s "
    "(the weekly DAST scan). Mostly 404: something is enumerating paths for longer than the "
    "background scanners do. 429 and 499 are left out. Nothing is broken by this alone: "
    "find the source and the paths, and check whether any probe got a 200.",
    'sum(rate(traefik_entrypoint_requests_total{code=~"4..",code!~"429|499"}[30m]))',
    ">",
    5,
    stream_name="traefik_entrypoint_requests_total",
    period_minutes=30,
    frequency_minutes=10,
    silence_minutes=6 * 60,
    failure_only=True,
)

# --- Whose DNS broke, ours or the venue's ----------------------------------------
#
# #708: `loge` failed to resolve its host one morning, the logs of that morning
# were lost to #625, and the one question left — did the others fail the same way
# in the same minute — had no answer. `importer_scrape_failures_total{reason="dns"}`
# is per source and per process, so it can say a failure happened and not how many
# sources are in it. `importer_sources_failed{reason}` is the count of sources
# currently FAILED on each reason, read from `event_source.last_failure_reason`
# every tick, so it survives a deploy and reads the fleet at once.
#
# **The fleet-wide reading is the one this rule claims.** One venue whose domain
# lapsed is that venue's outage, the retry cadence handles it, and a rule on it would
# fire weekly and be muted by the time the cluster's resolver fails. Three at once
# is the cluster: the scheduled imports are staggered over about four hours, so a
# resolver outage of ten minutes catches a handful, and the retry cadence keeps
# them FAILED until their next attempt, so the count holds for hours rather than
# for one scrape interval.
#
# `max`, not `sum`: there is one series per reason, and a restart briefly exposes
# two instances of it.
rule(
    "ej-dns-fanout",
    "Three or more sources are FAILED on a name lookup at the same time. One venue failing to "
    "resolve is that venue's DNS and needs nobody; several at once is the cluster's resolver, "
    "and every import is failing the same way. Which ones: `SELECT slug, last_import_at, "
    "last_error FROM event_source WHERE status = 'FAILED' AND last_failure_reason = 'dns'`.",
    'max(importer_sources_failed{reason="dns"})',
    ">",
    2,
    stream_name="importer_sources_failed",
    period_minutes=15,
    frequency_minutes=15,
    silence_minutes=6 * 60,
)

# --- The patching a person has to finish -----------------------------------------
#
# #419: `unattended-upgrades` installs kernel updates and never reboots, on purpose
# (harden.sh), so a patched kernel sits on disk while the vulnerable one keeps running,
# and every tool reports the node as patched. `/var/run/reboot-required` is the only
# sign, and it is shown at login on nodes nobody logs into. `ej-patch-state.timer` on
# each node writes its age as `node_reboot_required_age_seconds` — 0 when the flag is
# absent — and the gateway scrapes it from node_exporter on the private address.
#
# **Three days of grace, not zero.** The flag appears after most kernel updates, so an
# immediate rule fires roughly weekly and gets muted in a month, which is the failure
# the issue names as worse than no rule. Three days is enough for a reboot to be
# scheduled and short enough that a CVE with a public exploit is not waiting on a
# calendar. `max by (node)` so two nodes stay two series and the `sum` counts the ones
# over the line, per trap 4; the `bool` comparison makes an absent series a 0 rather
# than an empty result, per trap 2. `node`, not `instance`: the gateway strips
# `service.instance.id` from every metric, so `instance` is gone by the time the row
# is stored, and a scrape relabel writes the target address into `node` instead.
#
# **A 15-minute window under an hourly evaluation**, because a window holds every
# sample in it and fires on any one (#3588). With 60 minutes, the evaluation after a
# reboot still read the pre-reboot samples and fired on a node that was already fixed.
# The timer writes every 10 minutes and the gateway scrapes every minute, so 15 minutes
# always holds a current sample and holds a stale one for 15 minutes at most.
rule(
    "ej-reboot-pending",
    "A node has had `/var/run/reboot-required` set for more than three days. Its kernel or "
    "k3s update is installed but not running, and `apt` reports it as patched. Reboot it: "
    "`docs/ops/CLUSTER_BOOTSTRAP.md` § Rebooting a node says how and what to check first. "
    "Which node: the "
    "`node` label is its private address and node_exporter port.",
    "sum(max by (node) (node_reboot_required_age_seconds) > bool 3 * 86400)",
    ">",
    0,
    stream_name="node_reboot_required_age_seconds",
    period_minutes=15,
    frequency_minutes=60,
    silence_minutes=24 * 60,
)

# needrestart restarts a service onto an updated library, except the ones `harden.sh`
# excludes because a restart cuts every connection on the node: k3s, systemd-networkd and
# PostgreSQL (#2318). Those keep the old library until a reboot, and the timer writes
# how long one has been waiting as `node_service_restart_pending_age_seconds`. Same
# three days and the same 15-minute window as the reboot rule, for the same reasons.
rule(
    "ej-service-restart-pending",
    "A node has had a service waiting more than three days for a restart onto an updated "
    "library. needrestart does not restart k3s, systemd-networkd or PostgreSQL, so the old "
    "library stays loaded until a reboot. `sudo needrestart -b -r l` on that node lists them; "
    "reboot it as `docs/ops/CLUSTER_BOOTSTRAP.md` § Rebooting a node says. Which node: the "
    "`node` label.",
    "sum(max by (node) (node_service_restart_pending_age_seconds) > bool 3 * 86400)",
    ">",
    0,
    stream_name="node_service_restart_pending_age_seconds",
    period_minutes=15,
    frequency_minutes=60,
    silence_minutes=24 * 60,
)

# The updater's own silence looks exactly like a fully patched node, which is the
# fourth line of #419. `apt.systemd.daily` touches the stamp after every run, so an age
# past two days is a timer that stopped or a run that has failed daily since. The age
# counts from the later of the stamp and the node's first `ej-patch-state` run, because
# the image ships the stamp weeks old (#4181). A fresh node whose `unattended-upgrades`
# never started still fires two days after that first run.
rule(
    "ej-patching-stalled",
    "A node's `unattended-upgrades` has not completed a run in two days; it runs daily. Read "
    "`/var/log/unattended-upgrades/unattended-upgrades.log` on that node and "
    "`systemctl status apt-daily-upgrade.timer`. Which node: the `node` label.",
    "sum(max by (node) (node_unattended_upgrades_last_run_age_seconds) > bool 2 * 86400)",
    ">",
    0,
    stream_name="node_unattended_upgrades_last_run_age_seconds",
    period_minutes=60,
    frequency_minutes=60,
    silence_minutes=24 * 60,
)

# The three rules above read a series that only exists while node_exporter answers. A node
# whose `harden.sh` stopped before the install has no series, and `bool` turns that into a
# quiet 0 (#4141). `up` is written by the gateway for every listed target, reachable or not,
# so a target that stays at 0 is a node nobody is watching. `node` is a stored label on `up`:
# a filter to a value that matches nothing returns no series, per trap 3. A whole window at 0,
# so a reboot does not fire it.
rule(
    "ej-patch-state-missing",
    "The gateway has not reached a node's node_exporter on 9100 for 30 minutes, so the three "
    "patch rules cannot see that node. Usually `harden.sh` did not finish: look for "
    "`harden: done` in `/var/log/event-junkie/harden.log` on that node, and run "
    "`systemctl is-active prometheus-node-exporter`. Which node: the `node` label.",
    'sum(max by (node) (max_over_time(up{node=~".+:9100"}[30m])) == bool 0)',
    ">",
    0,
    stream_name="up",
    period_minutes=30,
    frequency_minutes=10,
    silence_minutes=24 * 60,
)


if "--failure-only" in sys.argv[1:]:
    print("\n".join(_failure_only))
else:
    print(json.dumps(_rules, indent=2))
