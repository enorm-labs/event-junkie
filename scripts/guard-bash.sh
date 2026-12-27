#!/usr/bin/env bash
#
# guard-bash.sh — a Claude Code PreToolUse hook on Bash: refuses or asks before the commands the instruction files forbid
# an agent to run on its own (#5140, #6600).
#
# Refuses `gradlew --stop`, which kills every session's Gradle daemon. Asks first for the commands an agent may run only
# on an explicit instruction: `tofu` apply, plan, destroy and import, `infra/apply.sh`, `helm` install, upgrade,
# uninstall, rollback and test, and the six operator scripts that change a real cluster. A permission rule in
# .claude/settings.json cannot do this: a prefix rule misses `tofu -chdir=… apply` and a `helm upgrade` (measured,
# #6600). Quoted text is set aside first, so a commit message or a grep that names a command passes. A heredoc body is
# not quoted text: one that names a guarded command at a line start is refused or asked about. Write such text to a file
# with the Write tool, and pass the file (`git commit -F`, `--body-file`).
#
# Usage: scripts/guard-bash.sh < hook.json — reads the hook's JSON on stdin. Exit 2 refuses; exit 0 with a JSON
#        permissionDecision "ask" asks; exit 0 without output allows. .claude/settings.json runs it before every Bash call.

set -euo pipefail

case "${1:-}" in
    -h | --help)
        awk '/^# Usage:/ { p = 1 } p && !/^#./ { exit } p { sub(/^# ?/, ""); print }' "$0"
        exit 0
        ;;
esac

python3 -I -c '
import json, re, sys

try:
    command = json.load(sys.stdin).get("tool_input", {}).get("command", "")
except ValueError:
    sys.exit(0)
unquoted = re.sub(r"\x27[^\x27]*\x27|\"(?:[^\"\\\\]|\\\\.)*\"", " ", command)
# The start of a command: the line start, or after ; & | ( and any spaces, then any wrapper word. Another hook can
# rewrite a command before this one sees it: rtk prefixes rtk (found while testing #6600).
START = r"(?:^|[;&|(\n])\s*(?:(?:rtk|time|nice|env(?:\s+\w+=\S*)*)\s+)*"
END = r"(?=\s|$|[;&|)])"
# A tool, then any global options, each with at most one value word, as in helm --kube-context k3d-x install.
OPTIONS_BEFORE = lambda tool: tool + r"(?:\s+-\S+(?:\s+[^-\s;&|]\S*)?)*\s+"
OPERATOR_SCRIPTS = "cluster-secrets|cutover|node-reboot|rebuild-node|rotate-o2-root|o2-ingestion-token"

REFUSE = [
    (
        r"(?:^|[\s;&|(])(?:\S*/)?gradlew?(?:\s+[^;&|]*?)?\s--stop" + END,
        "gradlew --stop stops every Gradle daemon on this machine, including the builds of other sessions (#5140). "
        "Run ./gradlew --no-daemon <tasks> for a fresh JVM instead.",
    ),
]
ASK = [
    (
        START + OPTIONS_BEFORE("tofu") + r"apply" + END,
        "a bare tofu apply plans again and drops every flag the checked plan had (#4125). "
        "Only on an explicit instruction, and infra/apply.sh <stack> <flags> is the path (infra/AGENTS.md).",
    ),
    (
        START + OPTIONS_BEFORE("tofu") + r"(?:plan|destroy|import)" + END,
        "tofu reaches real infrastructure: only on an explicit, specific instruction (infra/AGENTS.md).",
    ),
    (
        START + r"(?:(?:ba)?sh\s+)?(?:\S*/)?(?:infra/|\./)apply\.sh" + END,
        "infra/apply.sh changes real infrastructure: only on an explicit, specific instruction (infra/AGENTS.md).",
    ),
    (
        START + OPTIONS_BEFORE("helm") + r"(?:install|upgrade|uninstall|rollback|test)" + END,
        "helm reaches the current kubeconfig context: only on an explicit instruction, and only against k3d (deploy/AGENTS.md).",
    ),
    (
        START + r"(?:(?:ba)?sh\s+)?(?:\S*/)?(?:" + OPERATOR_SCRIPTS + r")\.sh" + END,
        "this operator script changes a real cluster: an agent runs it only when the operator says so (AGENTS.md).",
    ),
]

for pattern, reason in REFUSE:
    if re.search(pattern, unquoted):
        print("Refused: " + reason, file=sys.stderr)
        sys.exit(2)
for pattern, reason in ASK:
    if re.search(pattern, unquoted):
        print(json.dumps({"hookSpecificOutput": {
            "hookEventName": "PreToolUse",
            "permissionDecision": "ask",
            "permissionDecisionReason": reason,
        }}))
        sys.exit(0)
'
