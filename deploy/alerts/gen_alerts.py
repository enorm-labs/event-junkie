#!/usr/bin/env python3
"""Generate the alert rules #271 asks for, as OpenObserve v2 alert objects.

Written as a generator for the same reason `../dashboards/gen_dashboard.py` is:
the JSON repeats forty lines of scaffolding per rule, and a typo in one copy of
it produces an alert that never fires rather than an error.

README.md beside this file lists the rules, the traps they are written
around ("trap N" below) and where a firing goes. OpenObserve cannot
report its own absence. `ej-container-restarted` reports a restart once it is
back, and `ej-heartbeat` lets healthchecks.io notice that it stays down.
"""

import json
import re
import sys
from pathlib import Path

from alert_objects import DESTINATIONS, HEARTBEAT_NAME

ORG = "default"

# Seconds and minutes, named so the rule table reads as prose rather than arithmetic.
HOUR_S = 3600
DAY_S = 86400

_rules = []

# `--env staging` swaps in a rule's `staging_threshold` and `staging_promql`; without it the rules are
# production's, which is what the committed `alerts.json` holds.
_args = sys.argv[1:]
ENV = (_args[_args.index("--env") + 1 :] or [""])[0] if "--env" in _args else "production"
if ENV not in ("staging", "production"):
    sys.exit(f"gen_alerts: --env takes staging or production, got {ENV!r}")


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
    staging_threshold=None,
    staging_promql=None,
    destinations=DESTINATIONS,
):
    """One alert.

    `period` is the window the query runs over, `frequency` how often it is
    evaluated, and `silence` how long a fired alert stays quiet. All three are
    in minutes, whatever the API documents for `frequency` (trap 3). The period adds to a window
    inside the query, so keep it at the `frequency` when that window is long (trap 9).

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

    `staging_threshold` replaces `threshold` when the rules are generated with
    `--env staging`, for a rule whose normal value differs between the clusters.
    `staging_promql` replaces `promql` the same way, for a rule that reads staging
    over a longer window.
    """
    if failure_only:
        _failure_only.append(name)
    if ENV == "staging" and staging_threshold is not None:
        threshold = staging_threshold
    if ENV == "staging" and staging_promql is not None:
        promql = staging_promql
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
                # `>= 1` rows, never the rule's own operator: the value test is already in the query (trap 6).
                "operator": ">=",
                "threshold": 1,
                "silence": silence_minutes,
            },
            "destinations": list(destinations),
        }
    )


# The site, from inside the cluster
#
# The in-cluster half of "site down": a path that runs on the node it watches cannot
# report that node's death (#271), and the external probe (#584) is the other half.
# A deploy looks like an outage at an instant and not over a window (#937), so any rule
# added here reads a window too, because a firing mails a person (#877).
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

# Six BFF restarts in two days mailed nobody (#6980): the other replica kept the Deployment
# available, so `ej-site-down` saw nothing. kube-state-metrics exports a new pod's counter at 0,
# so a rollout adds nothing and `increase` sees the first restart (not trap 8). No rule on memory
# against the limit: a pod can stay at 99% for hours, and that mail would ask for nothing.
# kube-state-metrics holds the counter, so OpenObserve's own restart is seen once it is back (#7924).
rule(
    "ej-container-restarted",
    "A container of the application, OpenObserve or a collector restarted in the last hour. A rollout "
    "makes new pods, so it does not fire this; **a node reboot restarts every pod, so check the node's "
    "uptime first**. Which container: `scripts/o2-query.sh <env> promql 'max by (namespace, pod, container) "
    '(kube_pod_container_status_restarts_total{namespace=~"event-junkie|observability|observability-agent"}) > 0'
    "'`. Why: `kubectl -n <namespace> describe pod <pod>` shows `Last State`. `OOMKilled` means the "
    "memory limit is too small for what the process holds. A restart of OpenObserve leaves a gap in "
    "the metrics, the logs and the alert history.",
    "sum(max by (namespace, pod, container) (increase("
    'kube_pod_container_status_restarts_total{namespace=~"event-junkie|observability|observability-agent"}[1h]'
    ")) > bool 0)",
    ">",
    0,
    stream_name="kube_pod_container_status_restarts_total",
    period_minutes=15,
    frequency_minutes=15,
    silence_minutes=6 * 60,
)


# The `sample_limit` of the gateway's `prometheus-autodiscovery` job, read from the
# post-renderer patch that sets it, so the 80% threshold below cannot drift from it.
_COLLECTOR = Path(__file__).resolve().parents[1] / "clusters" / "base" / "collector.yaml"
_LIMIT = re.search(r"scrape_configs/\d+/sample_limit\n\s+value: (\d+)", _COLLECTOR.read_text(encoding="utf-8"))
if not _LIMIT:
    sys.exit(f"gen_alerts: no sample_limit patch in {_COLLECTOR}")
SAMPLE_LIMIT = int(_LIMIT.group(1))

# A target over `sample_limit` loses its whole scrape, so `up` reads 0 for a healthy pod
# (#4326), and a pod being replaced reads 0 for about five minutes. So a pod counts only
# when it was scraped for 20 of the last 30 minutes (40 samples at 30 s) and never succeeded.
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
    period_minutes=5,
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

# The importer, which is what the project is for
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

# ADR-015's criterion 1 per source (#700), with the source named.
#
# `> bool 20` on the history side, because a venue that only ever listed one or two events
# is noise here. The lookback fails closed: an ingest gap shortens the history, so the rule
# goes quiet rather than false (#625). Two days, not seven: a daily import keeps the old
# count for a day, and seven days cost 24 to 166 s an evaluation (#5793). A source already
# at zero has no history to contrast, so it is never named here; `ej-source-quiet` names it.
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

# What `ej-source-emptied` cannot see (#1498): a source that emptied before its window, or
# never held twenty. Four sources sat at zero for a year that way. A duration needs no
# window, so this is a plain floor, and `KnownQuietSource.kt` marks the venues checked as
# quiet by hand. 30 days is longer than any venue's ordinary gap and shorter than a season.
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

# A page that loads and no longer holds the markup its parser reads makes a run that succeeds
# (#7418): a markup rewrite at sisy.fan dropped every Sisyphos line-up for two days, and no
# rule saw it, because the calendar kept the event count up. The importer counts such runs in a
# row on `event_source.unparsed_page_streak` and republishes it every tick, so it survives a
# deploy. Three, so a maintenance page served once or twice does not mail: Sisyphos reads sisy.fan
# every two hours of its weekend window, so three is about six hours.
rule(
    "ej-source-page-unparsed",
    "On three runs in a row, a source read a page that loaded but held nothing its parser reads, "
    "so the run succeeded without that page's data. For Sisyphos it is sisy.fan: the weekend "
    "nights import without their line-up and set times, and today's nights are left out so a "
    "stored line-up stays. It usually means the site changed its markup, and the fix is the "
    "parser. Save the page as a fixture and fix the scraper; the WARN `Failed to parse` names "
    "the page. Which source: "
    "`scripts/o2-query.sh <env> promql 'max by (source) (importer_source_unparsed_page_streak) >= 3'`.",
    "sum(max by (source) (importer_source_unparsed_page_streak) >= bool 3)",
    ">",
    0,
    stream_name="importer_source_unparsed_page_streak",
    period_minutes=15,
    frequency_minutes=30,
    silence_minutes=24 * 60,
)

# The engine fails open (#1301): a failed call keeps the German text, and an exhausted
# credit balance looks like a quiet night. Only `failed` counts: `rejected` is the engine's
# own guard, at a steady fifth of requests (#1822). A share, not a count, because a forced
# re-import fails in a burst and a dead engine at ~50 a night never reaches a count.
# Every outcome starts at zero, so a pod's first burst is counted (#7455).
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
)

# The Instagram pass stops at the first refused access, because a missing
# permission or an expired token fails every venue alike (ADR-048). Nothing else
# shows it: the drafts simply stop arriving. One refusal is enough, so a count.
# NO DATA is the healthy state: the series is absent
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
# either cluster, with 100 to 150 lookups a day. And a backlog that does not move: a
# minimum above zero over two days in which no lookup finished. The minimum alone is not
# enough, because MusicBrainz's global 503s keep a working sweep above zero (#7895).
# The entity read has no counter of finished reads, so its half reads the minimum alone.
# The share also needs ten errors. A pod start restarts the counter, so after a
# reboot the 24-hour window holds about an hour, and the first pass alone passes
# the lookup floor: 6 errors in 23 lookups fired on staging at a real 10 % (#5765).
# 0.6, because MusicBrainz's global limit fails 25 to 50 % of the lookups on a normal
# day, whatever our volume, and the lookups still finish (#7910). A real brownout read
# 0.63 (#5224). Staging fires above 0.65: it starts
# about eight times as often, each start drains the backlog in one burst, and its
# normal share reads 0.43 to 0.56 (#6951). A backed-off retry counts as `retry`,
# outside the share: on a quiet day 8 artists failing through one 503 hour counted
# 19 errors in 34 lookups and fired (#7327). Staging reads 48 hours: one 503 night
# on a day of 38 starts read 0.65 over 24 hours and 0.48 over 48, while production
# read 0.40. A start forgets the backoff, but that was 7 of the 50 errors (#7434).


def musicbrainz_error_share(window):
    """The share of artists whose MusicBrainz lookup failed over `window`, retries left out (#7327)."""
    return (
        f'(sum(increase(importer_musicbrainz_lookups_total{{state="error"}}[{window}])) >= 10) '
        f'/ (sum(increase(importer_musicbrainz_lookups_total{{state!="retry"}}[{window}])) >= 20)'
    )


rule(
    "ej-musicbrainz-failing",
    "More than 60 % of the artists MusicBrainz was asked about in 24 hours failed, with at least ten "
    "errors over at least twenty lookups. An artist counts once until it is answered: its backed-off "
    "retries count as `retry`, which the share leaves out. A 503, a timeout and a reset connection are each "
    "retried three times over about a minute, so this is an outage, a block or a long slow "
    "spell, not a burst. Any other error status fails at once. A share of 25 to 50 % is "
    "MusicBrainz's global limit on a normal day and does not fire. Staging reads 48 hours and fires above 65 %. "
    "It starts many times a day, each start drains the backlog in one burst, and a start forgets the "
    "backoff, so an artist that waited counts as `error` again. The rows stay unchecked until a "
    "later tick, and their artist pages go without links, pictures and Wikipedia leads "
    "meanwhile. Read the importer log for `MusicBrainz`.",
    musicbrainz_error_share("24h"),
    ">",
    0.6,
    stream_name="importer_musicbrainz_lookups_total",
    period_minutes=15,
    frequency_minutes=30,
    silence_minutes=12 * 60,
    failure_only=True,
    staging_threshold=0.65,
    staging_promql=musicbrainz_error_share("48h"),
)

rule(
    "ej-musicbrainz-backlog-stuck",
    "For two whole days artist rows have waited for their MusicBrainz lookup "
    "(`importer_musicbrainz_unchecked`) and no lookup finished, or rows have waited for their entity "
    "read (`importer_musicbrainz_unenriched`). A lookup finishes with `exact`, `ambiguous` or `none`, "
    "not with `error` or `retry`, so a sweep that MusicBrainz's 503s only slow down does not fire this. "
    "Read the importer log for `MusicBrainz lookup` and `MusicBrainz enrichment`.",
    "sum(min(min_over_time(importer_musicbrainz_unchecked[48h])) > bool 0) "
    '* (sum(increase(importer_musicbrainz_lookups_total{state!~"error|retry"}[48h])) == bool 0) '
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
# October 2026 production spent about 72,000 tokens a night on Haiku 4.5. Haiku 5.5 at
# effort `medium` uses about 1.6 times as many (#7166): about 72 % of the 5 M budget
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

# Data quality, against its own week (#2604)
#
# Pillar 2 of `docs/DATA_QUALITY_STRATEGY.md`; the description states the rule.
# `DataQualityRegressionCheck` compares in the importer, because the baseline is the
# `data_quality_snapshot` table and PromQL would need a week of history a restart empties.
#
# The gauge holds until the next 03:00 snapshot, so it fires once a day. The period is 5
# minutes: a 60-minute one keeps a terminated pod's last 1, and `max` outvotes the new pod's
# 0 (#3385). A restart before 03:00 leaves no series, and `--check` says NO DATA (#3223).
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
    "titleDerivedSingletons and titleDerivedUnmatched (#3314), nor is imageRefused (#7294). "
    "missingPrice counts only the events "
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

# The platform underneath
#
# The node's filesystem rather than `pg_database_size_bytes`: the database is
# 18 MB and the disk is 75 GB, so what actually fills this node is Parquet, WAL
# and container logs. A ratio rather than bytes, so it survives a resize.
# Each side is reduced per node before the division: the two series carry their
# own `start_time` label, so a one-to-one division can match nothing (#5784).
rule(
    "ej-node-disk-filling",
    "Less than 15% of the node's filesystem is free. The kubelet deletes unused images from "
    "70% use, so look first at what it cannot delete: OpenObserve's volume, container logs "
    "and the journal. The database is a rounding error here. A ratio, not a byte count, so a "
    "node resize does not silently invalidate the threshold.",
    "sum(min(min by (k8s_node_name) (k8s_node_filesystem_available)"
    " / max by (k8s_node_name) (k8s_node_filesystem_capacity)) * 100 < bool 15)",
    ">",
    0,
    stream_name="k8s_node_filesystem_available",
    period_minutes=15,
    frequency_minutes=5,
    silence_minutes=6 * 60,
)

# A filesystem can run out of inodes with free space left, and the rule above reads bytes (#7128).
# `type="ext4"` leaves out the vfat boot partition, which reports 0 of 0.
rule(
    "ej-node-inodes-filling",
    "Less than 15% of a node filesystem's inodes are free. At zero nothing can create a file, "
    "even with free space left. Many small files or empty directories are the cause: look first "
    "at OpenObserve's cache directories and the last `openobserve-cache-cleanup` job in "
    "`observability`. `df -i` on the node shows the filesystem.",
    "sum(min by (k8s_node_name, mountpoint) (max by (k8s_node_name, mountpoint) "
    '(system_filesystem_inodes_usage{state="free",type="ext4"})'
    " / sum by (k8s_node_name, mountpoint) (max by (k8s_node_name, mountpoint, state) "
    '(system_filesystem_inodes_usage{type="ext4"}))) * 100 < bool 15)',
    ">",
    0,
    stream_name="system_filesystem_inodes_usage",
    period_minutes=15,
    frequency_minutes=5,
    silence_minutes=6 * 60,
)

# The age of the newest scheduled Job's `completionTime`, which a Job sets only on success. Not
# `kube_cronjob_status_last_successful_time`: the chart's scrape keep-list drops it (#7156). Not
# `kube_job_status_failed`: the CronJob keeps its last failed Job after later runs pass (#7128).
# `[0-9]+` is the scheduled runs' suffix, so a hand run such as `…-manual-7111` does not count.
CACHE_CLEANUP_DONE = 'kube_job_status_completion_time{job_name=~"openobserve-cache-cleanup-[0-9]+"}'
rule(
    "ej-cache-cleanup-stale",
    "The nightly `openobserve-cache-cleanup` job has not succeeded in 28 hours. It runs at 03:35 "
    "UTC, so that run failed or did not start, and OpenObserve's empty cache directories "
    "grow again. The job fails on purpose when the cache layout is not the one it knows. Read "
    "the job's log in `observability`.",
    f"((timestamp(max({CACHE_CLEANUP_DONE})) - max({CACHE_CLEANUP_DONE})) / 3600) "
    f"* (max({CACHE_CLEANUP_DONE}) > bool 0)",
    ">",
    28,
    stream_name="kube_job_status_completion_time",
    period_minutes=60,
    frequency_minutes=60,
    silence_minutes=24 * 60,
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

# Whether any of the above can be believed
#
# #625 dropped about half of all metric points for days, and every rule above went quiet.
# One rule per signal, never a sum: `enqueue_failed` is absent until a failure, and a
# binary operation with an absent side is empty, so the sum could never fire. The loss
# shows in `send_failed` only: a drill that cut the collector off for 10 minutes dropped
# 9973 points there while `receiver_refused` stayed 0 (#1964). That counter appears on the
# first failure, so NO DATA is healthy, and `stream_name` is the queue gauge, because
# OpenObserve refuses a rule on a stream with no rows. Dropped points arrive when the
# queue drains, inside the 15-minute window.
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
# `< bool 1` inside `> 0`, per trap 4. The counter keeps its series while the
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
    period_minutes=15,
    frequency_minutes=15,
    silence_minutes=6 * 60,
)


# The image cache (ADR-019, ADR-020, #880)
#
# The backfill gauges get no rule: they are large and falling for days after a rollout by
# design, so any threshold pages on normal operation. They belong on the dashboard.
# Both rules below can fire only because `ImageServingMetrics` registers every outcome at
# zero: `missing` never increments on a healthy origin, and `rate()` of an absent series is empty.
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


# #796: a robots.txt change and a markup redesign both read as "failing" and need opposite
# answers, a URL change against a scraper repair, so the reason is its own tag.
# `> 0` and a day of silence: a source stays FAILED on the reason until somebody acts. The
# gauge, not `importer_scrape_failures_total`: a source's first refusal in a pod's life was
# that counter's first sample, which `increase()` drops, and staging restarts more often than
# a source imports (#7455).
# No `by (source)`: the notification substitutes no label, so the description carries the query.
# `robots_unreadable` gets no rule: such a source stops advancing `last_success`, and
# `ej-importer-stale` names it (PLATFORM_SETUP.md §7).
rule(
    "ej-robots-disallowed",
    "A venue's robots.txt now forbids a path we scrape, so the importer is correctly refusing "
    "to fetch it. **This is a decision, not a repair**: the answer is a different URL, or "
    "removing the source, and no scraper change fixes it. Which venue: "
    "`SELECT slug, robots_txt_url, last_error FROM event_source WHERE status = 'FAILED' "
    "AND last_failure_reason = 'robots_disallowed'`.",
    'max(importer_sources_failed{reason="robots_disallowed"})',
    ">",
    0,
    stream_name="importer_sources_failed",
    period_minutes=15,
    frequency_minutes=15,
    silence_minutes=24 * 60,
)

# Accounts: the sign-in mail and the deletion route (#4034)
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
    period_minutes=15,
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

# The Scaleway mail quota (#4017)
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

# The edge, as Traefik counts it (#1455)
#
# The entrypoint counter sits outside every middleware, so it carries the limiter's 429s.
# The gateway overwrites `service`, so `code` scopes the query (`code="999"` returns nothing).
# `increase` misses the first sample of the 429 series, and `or vector(0)` cannot fill it
# (trap 8). A probe scanner is one burst of 250-300 rejections in one scrape, and a 15-minute
# total mailed six of them in a week (#6252). So the rule asks for more than 20 in every
# 5-minute window across 15 minutes; 10 minutes would have fired once. The period is 20:
# the 15-minute range plus the first step's 5-minute window.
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
    "background scanners do. 421 (a host that is not ours), 429 and 499 are left out. Nothing "
    "is broken by this alone: find the source and the paths, and check whether any probe got "
    "a 200. Traefik logs each 4xx with its host, path and agent; deploy/alerts/README.md has "
    "the query.",
    'sum(rate(traefik_entrypoint_requests_total{code=~"4..",code!~"421|429|499"}[30m]))',
    ">",
    5,
    stream_name="traefik_entrypoint_requests_total",
    period_minutes=10,
    frequency_minutes=10,
    silence_minutes=6 * 60,
    failure_only=True,
)

# Whose DNS broke, ours or the venue's (#708)
#
# `importer_sources_failed{reason}` counts the sources FAILED on each reason, read from
# `event_source.last_failure_reason` every tick, so it survives a deploy. One venue whose
# domain lapsed is its own outage, and the retries handle it. Three at once is the cluster's
# resolver: imports are staggered over four hours, and the retry cadence keeps the count up
# for hours. `max`, not `sum`, because a restart briefly shows two instances of the series.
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

# The patching a person has to finish (#419)
#
# `unattended-upgrades` never reboots (harden.sh), so a patched kernel waits on disk and every
# tool reports the node patched; `/var/run/reboot-required` is the only sign.
# `ej-patch-state.timer` writes its age as `node_reboot_required_age_seconds`, 0 when absent.
# Three days of grace: the flag follows most kernel updates, and a rule that fires weekly gets
# muted. `max by (node)` under `sum`, per trap 2, and `bool`, per trap 4. `node`, not `instance`:
# the gateway strips `service.instance.id`, and a relabel writes the target address into `node`.
# A 15-minute window under an hourly evaluation, because a 60-minute one still held the
# pre-reboot samples and fired on a fixed node (#3588).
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
# a filter to a value that matches nothing returns no series, per trap 5. A whole window at 0,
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
    period_minutes=10,
    frequency_minutes=10,
    silence_minutes=24 * 60,
)

# The one rule that is meant to fire, on every run (#7929). Each firing pings healthchecks.io, which
# mails when the pings stop. With a silence window it would skip pings, and on another destination
# it would mail every five minutes.
rule(
    "ej-heartbeat",
    "**Firing is the healthy state.** Each firing pings the healthchecks.io check `o2-<environment>`, "
    "and that check mails when the pings stop: OpenObserve is down, no metrics arrive, or the "
    "scheduler evaluates nothing. docs/ops/HEALTHCHECKS.md says what to do then.",
    "count(up)",
    ">",
    0,
    stream_name="up",
    period_minutes=5,
    frequency_minutes=5,
    silence_minutes=0,
    destinations=[HEARTBEAT_NAME],
)


if "--failure-only" in sys.argv[1:]:
    print("\n".join(_failure_only))
else:
    print(json.dumps(_rules, indent=2))
