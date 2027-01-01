#!/usr/bin/env python3
"""Push the alert recipient, templates, destinations and rules into OpenObserve.

Run by apply.sh, through the `ej.sh` forward. Idempotent: every object is matched by name, and
an existing one is updated in place rather than duplicated — the same property
`../dashboards/import_dashboard.py` has, and for the same reason. Re-running this
after editing `gen_alerts.py` is the normal workflow.

    python3 apply_alerts.py "$AUTH" http://127.0.0.1:5080 default alerts.json staging

## What it creates, in dependency order

    1. a service account `alerts@event-junkie.de` — the only recipient OpenObserve accepts
    2. two templates `event-junkie`, `event-junkie-email` — the body of a notification
    3. two destinations `record-only`, `email` — where a firing goes
    4. the rules themselves, each notifying both destinations
    5. the template and destination `heartbeat`, which only `ej-heartbeat` notifies

**`record-only` posts back into OpenObserve**, as JSON into an `alert_history`
stream, so every firing is a queryable row. **`email` is the one that reaches a
person** (#877). It needs `ZO_SMTP_*` in the HelmRelease and the `openobserve-smtp`
Secret; without them OpenObserve refuses the destination with `SMTPUnavailable`
and this script stops there, before any rule is touched.

**A rule that already matches `alerts.json` is not sent** (#3445). OpenObserve treats a
PUT as a new rule state and restarts its silence window, so a PUT of an unchanged rule
can mail a firing again inside the silence it was in. The comparison is the one
`diff_alerts.py` makes for `--diff`, imported rather than copied.

**A rule whose stream does not exist yet is skipped, not fatal.** OpenObserve refuses
it with a 404 until the stream's first point arrives, which on a fresh cluster is
after the first import cycle for a counter like `importer_translations_total`. The
rest of the rules are still applied, the skipped ones are listed, and the run exits 3,
so a mistyped stream stays visible and `rebuild-node.sh` can tell this from a failure.
Any other refusal stops the run at once, with exit 1.

**Without the Secret `openobserve-heartbeat`, the heartbeat is left out and named** (#7929).
Every other rule is applied. The ping URL is a credential, so a refusal of that destination
prints no server answer.

**The recipient has to be a member of the org**, or the destination is refused with
`UserNotPermitted`. It is created once as a service account, which has no password.
The API token OpenObserve returns is never printed or stored. An existing member is
left as it is.
"""

import json
import subprocess
import sys

from alert_objects import (
    ALERT_RECIPIENT,
    DESTINATION_NAME,
    EMAIL_DESTINATION_NAME,
    EMAIL_TEMPLATE_NAME,
    HEARTBEAT_NAME,
    HEARTBEAT_URL,
    TEMPLATE_NAME,
    destination_payload,
    email_destination_payload,
    email_template_payload,
    heartbeat_destination_payload,
    heartbeat_template_payload,
    recipient_payload,
    template_payload,
)
from diff_alerts import differences

# Tolerant of being imported with no arguments, like `diff_alerts.py`, so
# `test_apply_alerts.py` can stub `call()` and run the rule loop without a cluster.
auth, server, org, path = (sys.argv + ["", "", "", ""])[1:5]
# The cluster this is being applied to, for the template's `environment` field (#928).
# `apply.sh` passes its `--env`; the default keeps a hand-run against staging working.
environment = sys.argv[5] if len(sys.argv) > 5 else "staging"
base = "%s/api/%s" % (server, org)


def call(method, url, payload=None):
    cmd = ["curl", "-sS", "-m", "60", "-X", method, "-H", "Authorization: " + auth]
    if payload is not None:
        # Through stdin: an argument shows in `ps`, and a destination carries a credential.
        cmd += ["-H", "Content-Type: application/json", "-d", "@-"]
    cmd += ["-w", "\n%{http_code}", url]
    body = json.dumps(payload) if payload is not None else ""
    out = subprocess.run(cmd, input=body, capture_output=True, text=True).stdout
    body, _, code = out.rpartition("\n")
    return int(code or 0), body


def ensure(kind, name, payload, secret=False):
    """Create one template or destination by name, or update it in place. Stops on a refusal.

    `secret` withholds the server's answer, which can repeat the URL it refused.
    """
    code, body = call("POST", "%s/alerts/%s" % (base, kind), payload)
    verb = "created"
    if code in (409, 400):  # already exists — update it, so an edit here lands
        code, body = call("PUT", "%s/alerts/%s/%s" % (base, kind, name), payload)
        verb = "updated"
    ok = 200 <= code < 300
    answer = "refused; the answer is withheld because it can hold the ping URL" if secret else body[:200]
    print("%s %s %s (%s)%s" % (kind[:-1], name, verb, code, "" if ok else "  <-- " + answer))
    if not ok:
        sys.exit(1)


def ensure_recipient():
    # The listing carries every account's API token: parse it, compare emails, print nothing from it.
    code, body = call("GET", base + "/service_accounts")
    try:
        rows = json.loads(body).get("data", []) if code == 200 else []
    except ValueError:
        rows = []
    if any(isinstance(row, dict) and row.get("email") == ALERT_RECIPIENT for row in rows):
        print("service account %s exists" % ALERT_RECIPIENT)
        return
    # The response carries the account's API token, so the body is printed only on a refusal.
    code, body = call("POST", base + "/service_accounts", recipient_payload())
    if not 200 <= code < 300:
        print("service account %s refused (%s)  <-- %s" % (ALERT_RECIPIENT, code, body[:200]))
        sys.exit(1)
    print("service account %s created (%s)" % (ALERT_RECIPIENT, code))


def existing_alerts():
    code, body = call("GET", "%s/api/v2/%s/alerts" % (server, org))
    if code != 200:
        return {}
    try:
        listing = json.loads(body)
    except ValueError:
        return {}
    rows = listing.get("list", listing) if isinstance(listing, dict) else listing
    return {
        row["name"]: row.get("alert_id") or row.get("id") for row in rows if isinstance(row, dict) and "name" in row
    }


def stored_alert(alert_id):
    """An existing alert as the server holds it, or None if it cannot be read."""
    code, body = call("GET", "%s/api/v2/%s/alerts/%s" % (server, org, alert_id))
    if code != 200:
        return None
    try:
        stored = json.loads(body)
    except ValueError:
        return None
    return stored if isinstance(stored, dict) else None


def missing_stream(code, body):
    return code == 404 and "Stream" in body and "not found" in body


def apply_rules(alerts):
    """Create, update or recreate each rule. Returns the names skipped for a missing stream."""
    known = existing_alerts()
    skipped = []
    for alert in alerts:
        name = alert["name"]
        if name in known and known[name]:
            stored = stored_alert(known[name])
            # **A PUT cannot move an alert to a different stream, and says 200 anyway.**
            # Measured with `ej-site-down` (#702): rewriting its query from `up` to
            # `kube_deployment_status_replicas_available` reported success, the query
            # changed and `stream_name` did not. Nothing errored, and the only
            # visible symptom was `alert_history` rows labelled with the old stream —
            # which is worse than an error, because a diagnostic that reads that label
            # then dates a firing to a rule that is no longer installed.
            #
            # So a stream change is a delete and a recreate. The cost is real and is
            # accepted here: the alert loses its `last_triggered_at` and its silence
            # window, so a condition that is true right now can fire again immediately.
            # The alternative is a rule whose published identity disagrees with its
            # query, permanently, with no way to correct it short of the UI.
            if stored is not None and (stored.get("stream_type"), stored.get("stream_name")) != (
                alert.get("stream_type"),
                alert.get("stream_name"),
            ):
                call("DELETE", "%s/api/v2/%s/alerts/%s" % (server, org, known[name]))
                code, body = call("POST", "%s/api/v2/%s/alerts" % (server, org), alert)
                verb = "recreated"
            elif stored is not None and not differences(alert, stored):
                print("%-30s unchanged" % name)
                continue
            else:
                code, body = call("PUT", "%s/api/v2/%s/alerts/%s" % (server, org, known[name]), alert)
                verb = "updated"
        else:
            code, body = call("POST", "%s/api/v2/%s/alerts" % (server, org), alert)
            verb = "created"
        ok = 200 <= code < 300
        if missing_stream(code, body):
            print("%-30s skipped  %s  <-- stream %s does not exist yet" % (name, code, alert.get("stream_name")))
            skipped.append(name)
            continue
        print("%-30s %-8s %s%s" % (name, verb, code, "" if ok else "  <-- " + body[:160]))
        if not ok:
            sys.exit(1)
    return skipped


def main():
    ensure_recipient()
    ensure("templates", TEMPLATE_NAME, template_payload(environment))
    ensure("templates", EMAIL_TEMPLATE_NAME, email_template_payload(environment))
    ensure("destinations", DESTINATION_NAME, destination_payload(org, auth))
    ensure("destinations", EMAIL_DESTINATION_NAME, email_destination_payload())

    with open(path) as f:
        rules = json.load(f)
    if HEARTBEAT_URL:
        ensure("templates", HEARTBEAT_NAME, heartbeat_template_payload())
        ensure("destinations", HEARTBEAT_NAME, heartbeat_destination_payload(HEARTBEAT_URL), secret=True)
    else:
        rules = [rule for rule in rules if HEARTBEAT_NAME not in rule["destinations"]]

    skipped = apply_rules(rules)
    if not HEARTBEAT_URL:
        print("\nNO HEARTBEAT: %s has no Secret observability/openobserve-heartbeat, so nobody is" % environment)
        print("told when OpenObserve stays down. docs/ops/SECRETS.md says how to create it.")
    if skipped:
        print("\n%d rule(s) skipped, their stream does not exist yet: %s" % (len(skipped), ", ".join(skipped)))
        print("Run apply.sh again after the first import cycle. A stream that never appears is a wrong name.")
        sys.exit(3)


if __name__ == "__main__":
    main()
