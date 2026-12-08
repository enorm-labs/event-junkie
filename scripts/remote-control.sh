#!/usr/bin/env bash
#
# remote-control.sh — Claude Code Remote Control for this machine, in a tmux session that outlives the terminal.
#
# Usage:
#   scripts/remote-control.sh start [--no-tunnels] [--continue] [--mode <permission-mode>] [--no-attach]
#                                   # tunnels up, then `claude remote-control` in tmux session `rc`, then attach
#   scripts/remote-control.sh stop [--tunnels]     # end Remote Control and the session; --tunnels also runs `ej.sh down`
#   scripts/remote-control.sh status               # is the session there, and is Remote Control running in it
#   scripts/remote-control.sh attach               # show the session; detach again with Ctrl-b d
#
# Requires: tmux, claude signed in with a claude.ai subscription (not an API key), caffeinate (macOS).
# `start` also runs `scripts/ej.sh up` for both environments, which asks for the sudo password.
#
# The operator drives this machine's sessions from another computer at claude.ai/code
# (docs/ops/REMOTE_CONTROL.md). Everything runs in the main checkout, and every session the
# browser starts gets a worktree of its own (`--spawn worktree`), because AGENTS.md keeps agents out
# of the main checkout. `--mode` defaults to `auto`, so an unattended session does not stop at the
# first permission prompt. The commands are typed into the pane rather than given to tmux as the
# pane's command, so the shell stays when Remote Control exits: its last output stays readable, and
# the restart is the previous command with `--continue`. `ej.sh up` runs inside the pane too, so
# its forwards live as long as the session, not as long as the terminal that ran `start`.
# `EJ_RC_NAME` names the machine in claude.ai/code; unset, Claude Code uses the hostname.

set -euo pipefail

case "${1:-}" in
    -h | --help)
        awk '/^# Usage:/ { p = 1 } p && !/^#./ { exit } p { sub(/^# ?/, ""); print }' "$0"
        exit 0
        ;;
esac

SESSION=rc

die() {
    echo "remote-control.sh: $1" >&2
    exit 1
}

command -v tmux >/dev/null || die "tmux is not installed: brew install tmux"

# The main checkout, also when this runs from a worktree: the sessions start from there.
REPO_ROOT="$(git -C "$(dirname "${BASH_SOURCE[0]}")" worktree list --porcelain | awk 'NR == 1 { sub(/^worktree /, ""); print }')"

has_session() { tmux has-session -t "=$SESSION" 2>/dev/null; }

rc_running() { pgrep -f 'claude remote-control' >/dev/null; }

start() {
    local tunnels=1 cont="" mode=auto attach=1
    while [ $# -gt 0 ]; do
        case "$1" in
            --no-tunnels) tunnels=0 ;;
            --continue) cont=" --continue" ;;
            --mode)
                [ $# -ge 2 ] || die "--mode needs a value"
                mode="$2"
                shift
                ;;
            --no-attach) attach=0 ;;
            *) die "unknown option: $1 (see --help)" ;;
        esac
        shift
    done
    command -v claude >/dev/null || die "claude is not on PATH"
    if has_session; then
        if rc_running; then
            echo "Remote Control already runs in tmux session '$SESSION'."
        else
            echo "tmux session '$SESSION' exists but Remote Control is not running in it. Attach and restart it, or stop first."
        fi
        exit 0
    fi

    local name="" cmd=""
    [ -n "${EJ_RC_NAME:-}" ] && name=" --name $(printf '%q' "$EJ_RC_NAME")"
    [ "$tunnels" = 1 ] && cmd="scripts/ej.sh up staging && scripts/ej.sh up production && "
    cmd+="caffeinate -i claude remote-control$cont$name --spawn worktree --permission-mode $mode"

    tmux new-session -d -s "$SESSION" -c "$REPO_ROOT"
    tmux send-keys -t "=$SESSION:" "$cmd" Enter
    echo "Started tmux session '$SESSION' in $REPO_ROOT:"
    echo "  $cmd"
    if [ "$attach" = 1 ] && [ -t 1 ] && [ -z "${TMUX:-}" ]; then
        echo "Attaching: answer the sudo and first-run prompts, then detach with Ctrl-b d."
        exec tmux attach -t "=$SESSION"
    fi
    echo "Attach with: scripts/remote-control.sh attach"
}

stop() {
    local tunnels=0
    case "${1:-}" in
        --tunnels) tunnels=1 ;;
        "") ;;
        *) die "unknown option: $1 (see --help)" ;;
    esac
    if has_session; then
        tmux send-keys -t "=$SESSION:" C-c
        for _ in 1 2 3 4 5 6 7 8 9 10; do
            rc_running || break
            sleep 1
        done
        tmux kill-session -t "=$SESSION"
        echo "Stopped Remote Control and tmux session '$SESSION'."
    else
        echo "No tmux session '$SESSION'."
    fi
    if [ "$tunnels" = 1 ]; then
        "$REPO_ROOT/scripts/ej.sh" down
    else
        echo "The ej.sh tunnels and forwards still run. 'scripts/ej.sh down' stops them."
    fi
}

status() {
    if has_session; then
        echo "tmux session '$SESSION': up"
    else
        echo "tmux session '$SESSION': down"
    fi
    if rc_running; then
        echo "Remote Control: running"
    else
        echo "Remote Control: not running"
    fi
}

case "${1:-}" in
    start)
        shift
        start "$@"
        ;;
    stop)
        shift
        stop "$@"
        ;;
    status) status ;;
    attach)
        has_session || die "no tmux session '$SESSION'. Run: scripts/remote-control.sh start"
        exec tmux attach -t "=$SESSION"
        ;;
    *) die "usage: scripts/remote-control.sh start|stop|status|attach (see --help)" ;;
esac
