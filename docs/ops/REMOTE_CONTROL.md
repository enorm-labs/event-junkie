# Remote Control: drive this machine's sessions from another computer

Claude Code [Remote Control](https://code.claude.com/docs/en/remote-control) runs the sessions on the operator's machine. You type and read them in a
browser at claude.ai/code, or in the Claude mobile app. Use it when the other computer cannot reach the clusters, for example from a network that blocks
WireGuard. The tunnel, the files and the builds stay on the operator's machine. The other computer needs only outbound HTTPS to Anthropic.

## The short version

```bash
brew install tmux                       # once
scripts/remote-control.sh start         # tunnels up, Remote Control in tmux session `rc`; detach with Ctrl-b d
scripts/remote-control.sh status
scripts/remote-control.sh stop --tunnels
```

- Every session that the browser starts gets its own worktree. The main checkout stays the operator's.
- The machine must stay awake and online. Closing the lid stops it.
- Sessions start in `auto` permission mode, so an unattended session does not wait at a prompt.

## Before the first start

1. Sign in to Claude Code with a claude.ai subscription. Remote Control does not work with an API key. `claude auth status` shows `"authMethod": "claude.ai"`.
2. Use the same claude.ai account on the other computer.
3. On a Team or Enterprise plan, an Owner must enable Remote Control first.

## Start

```bash
scripts/remote-control.sh start
```

The script does these steps:

1. It opens the tmux session `rc` in the main checkout.
2. It runs `scripts/ej.sh up staging` and `scripts/ej.sh up production` in the session.
3. It runs `caffeinate -i claude remote-control --spawn worktree --permission-mode auto` in the session.
4. It attaches the session to your terminal.

Type the `sudo` password for the tunnels. On the first start, answer `y` to the Remote Control prompt. Then detach with `Ctrl-b` `d`. The session
continues to run after the terminal closes.

| Option          | Effect                                                                                                |
| --------------- | ----------------------------------------------------------------------------------------------------- |
| `--no-tunnels`  | Do not run `ej.sh up`. Use it when the tunnels are already up.                                        |
| `--continue`    | Reconnect to the Remote Control session that ran last in this checkout, within approximately 4 hours. |
| `--mode <mode>` | Use a different permission mode, for example `default` to approve each action.                        |
| `--no-attach`   | Do not attach after the start.                                                                        |

`EJ_RC_NAME` sets the name that claude.ai/code shows for the machine. If it is not set, Claude Code uses the hostname.

## Use it from the other computer

1. Open claude.ai/code.
2. Start a new session and select this machine as the environment.
3. To make sure that it works, send `run git status and scripts/ej.sh status`.

You can run more than one session at the same time. Each one has its own worktree and branch. The sessions share the local runtime: Postgres, the ports
`8080`, `8081` and `5173`, and the `ej.sh` forwards. Thus, run the local stack and imports in one session at a time.
[WORKTREES.md](../WORKTREES.md) has the rules. Remove old worktrees with `/git-cleanup`.

## Stop

```bash
scripts/remote-control.sh stop            # Remote Control and the tmux session; the tunnels continue
scripts/remote-control.sh stop --tunnels  # also scripts/ej.sh down
```

The sessions in claude.ai/code lose the connection to the machine.

## When it stops working

| Symptom                                                      | Cause and fix                                                                                                                                            |
| ------------------------------------------------------------ | -------------------------------------------------------------------------------------------------------------------------------------------------------- |
| The machine is not in the list                               | Remote Control stopped. After approximately 10 minutes offline, it exits. Run `scripts/remote-control.sh attach`, then start it again with `--continue`. |
| `status` shows the session up but Remote Control not running | The process exited. Attach, read its last output, and run the previous command with `--continue`.                                                        |
| A `403` or frequent disconnects in the browser               | A corporate proxy can interrupt the connection. Try the same page through a different network.                                                           |
| A session waits and does nothing                             | It waits for a permission prompt. Answer it in the browser.                                                                                              |

## Data and policy

The transcripts go through Anthropic while a session is connected. Anthropic is already a processor ([LEGAL.md](../LEGAL.md) §7.3a). The code and the
database stay on the operator's machine. Project data shows in the browser of the other computer. Before you use a work computer, make sure that its
policy permits this.
