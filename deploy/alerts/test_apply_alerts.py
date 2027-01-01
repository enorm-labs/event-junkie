#!/usr/bin/env python3
"""An apply sends a rule only when the cluster's copy differs from `alerts.json` (#3445).

OpenObserve restarts a rule's silence window on every PUT, so a PUT of an unchanged
rule can mail a firing again inside its silence. `call()` is stubbed with a fake
cluster, so this needs no network. The last checks run `apply.sh` itself against a
fake `curl`, `kubectl` and `ssh`: which forward each `--env` reaches, and that a set
`EJ_NODE` is refused (#6265).

    python3 deploy/alerts/test_apply_alerts.py        # exits non-zero on failure

`validate-python.yml` runs this beside `test_diff_alerts.py`.
"""

import contextlib
import copy
import io
import json
import pathlib
import sys
import tempfile

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent.parent))

import apply_alerts  # noqa: E402  (path set above; this file is run, not imported)
import apply_fakes  # noqa: E402

RULES = [
    {
        "name": "ej-one",
        "stream_type": "metrics",
        "stream_name": "up",
        "query_condition": {"promql": "up > 0"},
        "destinations": ["record-only", "email"],
    },
    {
        "name": "ej-two",
        "stream_type": "metrics",
        "stream_name": "kube_pod_info",
        "query_condition": {"promql": "count(kube_pod_info) > 0"},
        "destinations": ["record-only", "email"],
    },
]

failures = []
checks = 0


def check(description, condition):
    global checks
    checks += 1
    print("  %-58s %s" % (description, "ok" if condition else "FAILED"))
    if not condition:
        failures.append(description)


def run(stored_rules, absent_streams=()):
    """Apply `RULES` against a cluster that holds `stored_rules`. Returns (calls, output, skipped)."""
    ids = {rule["name"]: "id-" + rule["name"] for rule in stored_rules}
    by_id = {ids[rule["name"]]: rule for rule in stored_rules}
    calls = []

    def fake_call(method, url, payload=None):
        calls.append((method, url))
        if method == "GET" and url.endswith("/alerts"):
            return 200, json.dumps({"list": [{"name": n, "alert_id": i} for n, i in ids.items()]})
        if method == "GET":
            stored = dict(by_id[url.rsplit("/", 1)[1]])
            # What the server adds on top of what was sent, which the comparison ignores.
            stored.update({"id": url.rsplit("/", 1)[1], "owner": "root@example.org", "last_triggered_at": 1})
            return 200, json.dumps(stored)
        if method == "POST" and payload and payload.get("stream_name") in absent_streams:
            return 404, json.dumps({"code": 404, "message": "Stream %s not found" % payload["stream_name"]})
        return 200, "{}"

    apply_alerts.call = fake_call
    out = io.StringIO()
    with contextlib.redirect_stdout(out):
        skipped = apply_alerts.apply_rules(copy.deepcopy(RULES))
    return calls, out.getvalue(), skipped


def writes(calls):
    return [call for call in calls if call[0] != "GET"]


# 1. Every rule matches: no write at all, and each says `unchanged`.
calls, out, _ = run(copy.deepcopy(RULES))
check("matching rules send no PUT, POST or DELETE", writes(calls) == [])
check("each matching rule prints 'unchanged'", all("%-30s unchanged" % r["name"] in out for r in RULES))

# 2. One field differs in one rule: that rule alone is PUT.
drifted = copy.deepcopy(RULES)
drifted[1]["query_condition"]["promql"] = "count(kube_pod_info) > 1"
calls, out, _ = run(drifted)
put = writes(calls)
check(
    "a rule that differs in one field is PUT", len(put) == 1 and put[0][0] == "PUT" and put[0][1].endswith("/id-ej-two")
)
check("the other rule is still left alone", "%-30s unchanged" % "ej-one" in out)

# 3. A changed stream is still a delete and a recreate.
moved = copy.deepcopy(RULES)
moved[0]["stream_name"] = "kube_deployment_status_replicas_available"
calls, out, _ = run(moved)
check("a changed stream is deleted and recreated", [c[0] for c in writes(calls)] == ["DELETE", "POST"])

# 4. A rule absent from the cluster is created.
calls, out, _ = run(RULES[:1])
check("a missing rule is created", [c[0] for c in writes(calls)] == ["POST"] and "ej-two" in out)

# 5. A fresh cluster lacks the first rule's stream: it is skipped and the next rule is still created.
calls, out, skipped = run([], absent_streams=("up",))
check("a rule with a missing stream is skipped", skipped == ["ej-one"] and "skipped" in out)
check("the rule after it is still created", "%-30s created" % "ej-two" in out)

# 6. The heartbeat (#7929): left out and named without its Secret, applied with it, and a refusal
#    never prints the ping URL.
PING = "https://hc-ping.example/11111111-2222-3333-4444-555555555555"
HEARTBEAT_RULES = [RULES[0], {**RULES[1], "name": "ej-heartbeat", "destinations": ["heartbeat"]}]


def run_main(url, refuse_heartbeat=False):
    """Run `main()` on an empty cluster. Returns (names sent, output, exit code)."""
    sent = []

    def fake_call(method, target, payload=None):
        if method == "GET":
            return 200, json.dumps({"list": [], "data": []})
        sent.append(payload.get("name"))
        if refuse_heartbeat and payload.get("url") == PING:
            return 400, "blocked: " + PING
        return 200, "{}"

    apply_alerts.call, apply_alerts.HEARTBEAT_URL = fake_call, url
    out = io.StringIO()
    with tempfile.NamedTemporaryFile("w", suffix=".json") as rules, contextlib.redirect_stdout(out):
        rules.write(json.dumps(HEARTBEAT_RULES))
        rules.flush()
        apply_alerts.path = rules.name
        try:
            apply_alerts.main()
            code = 0
        except SystemExit as exit_:
            code = exit_.code
    return sent, out.getvalue(), code


sent, out, code = run_main("")
check("without the Secret the other rules are applied", "ej-one" in sent and code == 0)
check("without the Secret nothing of the heartbeat is sent", not {"heartbeat", "ej-heartbeat"} & set(sent))
check("without the Secret the run says so", "NO HEARTBEAT" in out)
sent, out, code = run_main(PING)
check("with the Secret the heartbeat is applied", {"heartbeat", "ej-heartbeat"} <= set(sent) and code == 0)
check("the destination is sent before the rule", sent.index("heartbeat") < sent.index("ej-heartbeat"))
check("an applied heartbeat prints no ping URL", "hc-ping" not in out)
sent, out, code = run_main(PING, refuse_heartbeat=True)
check("a refused heartbeat stops the run and prints no ping URL", code == 1 and "hc-ping" not in out)

# 7. A run that only skipped rules exits 3, which `rebuild-node.sh` tells from a failure's 1.
apply_alerts.ensure_recipient = lambda: None
apply_alerts.HEARTBEAT_URL = ""
apply_alerts.ensure = lambda *_: None
apply_alerts.apply_rules = lambda _: ["ej-one"]
with tempfile.NamedTemporaryFile("w", suffix=".json") as rules:
    rules.write("[]")
    rules.flush()
    apply_alerts.path = rules.name
    try:
        with contextlib.redirect_stdout(io.StringIO()):
            apply_alerts.main()
        code = 0
    except SystemExit as exit_:
        code = exit_.code
check("a run that only skipped rules exits 3", code == 3)

# 8. `apply.sh` reaches the forward of the `--env` it is given, and refuses a set `EJ_NODE` (#6265).
#    The fake forward answers and the fake `kubectl` gives no credential, so each run stops before
#    a helper starts.
APPLY = pathlib.Path(__file__).resolve().parent / "apply.sh"

apply_fakes.check_env_contract(check, APPLY, "--diff")

print("\n%d checks, %d failed" % (checks, len(failures)))
sys.exit(1 if failures else 0)
