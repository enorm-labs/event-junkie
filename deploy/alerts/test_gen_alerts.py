#!/usr/bin/env python3
"""`gen_alerts.py --env` changes only the rules that set a `staging_threshold` or `staging_promql` (#6951, #7434).

Production is the default, so the committed `alerts.json` must equal a run without
`--env`. Staging differs from production only in those thresholds and queries.

    python3 deploy/alerts/test_gen_alerts.py        # exits non-zero on failure

`validate-python.yml` runs this beside `test_apply_alerts.py`.
"""

import json
import pathlib
import re
import subprocess
import sys

HERE = pathlib.Path(__file__).resolve().parent
failures = []


def check(label, ok):
    print("%s  %s" % ("ok  " if ok else "FAIL", label))
    if not ok:
        failures.append(label)


def generate(*args):
    run = subprocess.run([sys.executable, "gen_alerts.py", *args], cwd=HERE, capture_output=True, text=True)
    return run.returncode, run.stdout, run.stderr


def threshold(rules, name):
    return next(r for r in rules if r["name"] == name)["query_condition"]["promql_condition"]["value"]


_, default_out, _ = generate()
_, production_out, _ = generate("--env", "production")
_, staging_out, _ = generate("--env", "staging")
default, production, staging = (json.loads(o) for o in (default_out, production_out, staging_out))

check("the default is production", default == production)
check("the committed alerts.json is production's", json.loads((HERE / "alerts.json").read_text()) == production)
check("production's ej-musicbrainz-failing fires above 0.6", threshold(production, "ej-musicbrainz-failing") == 0.6)
check("staging's ej-musicbrainz-failing fires above 0.65", threshold(staging, "ej-musicbrainz-failing") == 0.65)
mb_query = next(r for r in production if r["name"] == "ej-musicbrainz-failing")["query_condition"]["promql"]
mb_staging = next(r for r in staging if r["name"] == "ej-musicbrainz-failing")["query_condition"]["promql"]
check("ej-musicbrainz-failing leaves the retries out of the share (#7327)", '{state!="retry"}' in mb_query)
check("production's ej-musicbrainz-failing reads 24 hours", "[24h]" in mb_query and "[48h]" not in mb_query)
check("staging's ej-musicbrainz-failing reads 48 hours (#7434)", mb_staging == mb_query.replace("[24h]", "[48h]"))
rules = {r["name"]: r for r in production}
backlog_query = rules["ej-musicbrainz-backlog-stuck"]["query_condition"]["promql"]
check(
    "ej-musicbrainz-backlog-stuck needs 48 hours without a finished lookup (#7895)",
    '* (sum(increase(importer_musicbrainz_lookups_total{state!~"error|retry"}[48h])) == bool 0) ' in backlog_query,
)
check("ej-musicbrainz-backlog-stuck guards by arithmetic, not by `and` (trap 7)", " and " not in backlog_query)
check(
    "ej-container-restarted reads the observability stack too (#7924)",
    '{namespace=~"event-junkie|observability|observability-agent"}'
    in rules["ej-container-restarted"]["query_condition"]["promql"],
)
heartbeat = rules["ej-heartbeat"]
check("ej-heartbeat pings healthchecks.io and never mails (#7929)", heartbeat["destinations"] == ["heartbeat"])
check("ej-heartbeat has no silence window, which would skip pings", heartbeat["trigger_condition"]["silence"] == 0)
check(
    "every other rule mails and is recorded",
    all(r["destinations"] == ["record-only", "email"] for n, r in rules.items() if n != "ej-heartbeat"),
)
MINUTES = {"m": 1, "h": 60, "d": 24 * 60}


def reaches_back_twice(rule):
    """Whether the rule's own window is 30 minutes or more and its period is longer than its frequency (trap 9)."""
    windows = re.findall(r"\[(\d+)([mhd])\]", rule["query_condition"]["promql"])
    trigger = rule["trigger_condition"]
    longest = max((int(n) * MINUTES[unit] for n, unit in windows), default=0)
    return longest >= 30 and trigger["period"] > trigger["frequency"]


twice = sorted({r["name"] for r in production + staging if reaches_back_twice(r)})
check("no rule mails about a problem long over (#7941)%s" % "".join(" <-- " + name for name in twice), not twice)
robots_query = rules["ej-robots-disallowed"]["query_condition"]["promql"]
check(
    "ej-robots-disallowed reads the FAILED-sources gauge, not the counter (#7455)",
    robots_query == 'max(importer_sources_failed{reason="robots_disallowed"})',
)
check(
    "no rule reads importer_scrape_failures_total (#7455)",
    not any("importer_scrape_failures_total" in r["query_condition"]["promql"] for r in production),
)
check("both environments hold the same rules", [r["name"] for r in staging] == [r["name"] for r in production])
others = [n for n in (r["name"] for r in production) if n != "ej-musicbrainz-failing"]
check(
    "every other rule is identical in both",
    all(next(r for r in staging if r["name"] == n) == next(r for r in production if r["name"] == n) for n in others),
)

code, _, err = generate("--env", "prod")
check("an unknown --env is refused", code != 0 and "--env takes staging or production" in err)
code, _, err = generate("--env")
check("--env without a value is refused", code != 0 and "--env takes staging or production" in err)

if failures:
    sys.exit("\n%d check(s) failed" % len(failures))
