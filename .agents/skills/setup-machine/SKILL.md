---
name: setup-machine
description: "A new Mac to a working checkout: `scripts/setup-mac.sh` and the `Brewfile`, contributor or operator tier; hands over every step that installs, prompts or needs `sudo`"
---

# Setup Machine

A new Mac to a working Event Junkie checkout. `scripts/setup-mac.sh` does the mechanical part and reports what is missing. This command reads that report,
hands the operator each step only a person can do, and checks again until nothing is missing.

## Important

- **The operator runs every command that installs, prompts or uses `sudo`.** `brew bundle` asks for the password on a cask, `setup-mac.sh operator` reads
  secrets with `security -w`, and `wg-quick` needs root. Give the exact command, one block at a time, without a `!` prefix. You run only
  `scripts/setup-mac.sh check` and the read-only checks in Step 5.
- **A secret never passes through this conversation.** Do not ask for a value, and do not print one. Keychain items and key files come from KeePass;
  [docs/CREDENTIALS.md](../../../docs/CREDENTIALS.md) numbers each one, and the report names the number.
- **Ask one question first: contributor or operator.** A contributor builds, tests and runs the local stack. An operator also reaches the clusters.

## Step 0 — Before this command can run

The operator does this by hand. Skip what already works.

```sh
/bin/bash -c "$(curl -fsSL https://raw.githubusercontent.com/Homebrew/install/HEAD/install.sh)"
brew install gh && gh auth login -s project
gh repo clone enorm-labs/event-junkie ~/repos/event-junkie
brew install --cask claude-code && cd ~/repos/event-junkie && claude
```

## Step 1 — Read the state

Run `scripts/setup-mac.sh check`, or `scripts/setup-mac.sh check operator`. Group the `--` lines by the step below that fixes them. A `!!` line is a
warning and is not counted: give its fix, but it does not block Step 5. When nothing is missing, go to Step 5.

## Step 2 — The contributor tier

1. Ask once whether the operator wants Docker Desktop or Colima ([DEVELOPMENT.md § Colima](../../../docs/DEVELOPMENT.md#colima)). The operator runs
   `scripts/setup-mac.sh contributor`, prefixed with `EJ_COLIMA=1` for Colima. It installs the `Brewfile`, the JDK from `.sdkmanrc`, Node from
   `events-frontend/.nvmrc`, both apps' `node_modules` and the commit hooks.
2. The operator starts Docker Desktop once and accepts its terms, or runs `colima start --cpu 4 --memory 8`. `bootRun` and the Testcontainers tests fail
   until the daemon runs.
   While it is stopped, `check` prints `!!  docker daemon not running`. On Colima, the operator then runs `scripts/setup-mac.sh contributor` again and
   `colima restart`: the first `colima start` writes the `colima.yaml` that the port range provision goes into (#6504).
3. For each `add to ~/.zshrc` line in the report, give the line. The operator adds it and opens a new terminal.
4. The operator restarts `claude` in the repository and accepts the `fluxcd` marketplace and the four plugins when Claude Code asks. `.claude/settings.json`
   declares them ([DEVELOPMENT.md § Prerequisites](../../../docs/DEVELOPMENT.md#prerequisites)).
5. `http/http-client.private.env.json` is a copy of the template. The Google Maps key in it is needed only for `scripts/geocode-venues.py` and `/add-venue`.

## Step 3 — The operator tier

1. The operator saves each missing key file from its KeePass attachment to the path the report names: the age key (#16), the SSH key (#17), the WireGuard
   configs (#18, #18a). The WireGuard configs come from this Mac's own entry. A Mac without one gets a new peer instead, by
   [CLUSTER_BOOTSTRAP.md § Adding a Mac to the tunnel](../../../docs/ops/CLUSTER_BOOTSTRAP.md#adding-a-mac-to-the-tunnel).
2. The operator runs `scripts/setup-mac.sh operator`. It asks for each missing Keychain item, writes the node block into `~/.ssh/config` and creates both
   `.envrc` files from their templates.
3. The `/etc/hosts` line, if the report lists it, as the report prints it.
4. For each environment: `sudo wg-quick up ~/.wireguard/staging.conf`, then `scripts/setup-mac.sh kubeconfig staging`. The second command fetches the
   kubeconfig over SSH and merges it into `~/.kube/config`.
5. For `/seo-check`: the operator signs `gcloud` in to the Google account that owns Search Console (#8e in
   [CREDENTIALS.md](../../../docs/CREDENTIALS.md)), with the command in the header of `scripts/search-console.py`. It opens a browser.

**Never copy another Mac's WireGuard config.** The node accepts the most recent address of a key, so two tunnels with the same key take the connection from
each other. The tunnel interface stays up and the node stops answering. `scripts/ej.sh status` then reports `interface up, 10.10.1.1 does not answer`.

**Never print a WireGuard config or key file.** To check a key, compare public halves: `wg pubkey < file`, or the `PrivateKey` value piped into `wg pubkey`.

## Step 4 — What the script does not carry

Tell the operator about each of these that applies:

- **Files that are not in git or KeePass.** Copy them from the old machine if they exist: a filled `http/http-client.private.env.json`, an `.envrc` with
  local additions, and `events-frontend/public/map/` (or run `scripts/map-assets.sh dev` again).
- **The local MusicBrainz mirror is per machine.** Copy `~/.cache/event-junkie/musicbrainz.sqlite` from the old Mac, or run
  `python3 scripts/musicbrainz-mirror.py load` once. Without the file, the first `/daily-check` starts the load, and it takes about 80 minutes. The
  review scripts use the API until the mirror is there ([DEVELOPMENT.md § The local MusicBrainz mirror](../../../docs/DEVELOPMENT.md#the-local-musicbrainz-mirror)).
- **Claude Code state is per machine.** Personal plugins, `~/.claude/settings.json` and the auto-memory under `~/.claude/projects/` stay on the old Mac
  until the operator copies them.
- **A worktree commit needs `node_modules` in the main checkout, at the pinned oxfmt version.** A worktree without its own `node_modules` borrows the main
  checkout's oxfmt for the Markdown hook. After an oxfmt bump, run `npm ci` in the main checkout's `events-frontend/` again.

## Step 5 — Prove it

Run the checks for the tier. Report each result.

- Contributor: `scripts/setup-mac.sh check` reports nothing missing. Then `scripts/dev-env.sh up all`, `scripts/dev-env.sh seed-fixture`, and
  `curl -s localhost:8080/api/events | head -c 200`. Finish with `scripts/dev-env.sh down all`.
- Operator, in addition: `scripts/setup-mac.sh check operator`, then `scripts/ej.sh up staging` and `scripts/ej.sh status`. Finish with
  `scripts/ej.sh down staging`.

End with what works now and the lines that are still missing, each with its fix.
