# Parallel work with Git worktrees

A [git worktree](https://git-scm.com/docs/git-worktree) is a second working directory on its own branch, sharing the repository's `.git` directory and remote.
Two worktrees means two checkouts whose files cannot collide. That is what makes it practical to run two coding
sessions, or two AI agents, on two importers at the same time.

Background: [Claude Code: run parallel sessions with worktrees](https://code.claude.com/docs/en/worktrees) ·
[Git worktrees for parallel AI coding](https://www.mindstudio.ai/blog/git-worktrees-parallel-ai-coding-agents).

## The short version

```bash
git fetch origin && git worktree add ../event-junkie-<slug> -b <type>/<slug> origin/main
export COMPOSE_PROJECT_NAME=event-junkie     # before any bootRun or dev-env.sh up in the worktree
```

- An agent changes files only in a worktree of its own. The main checkout belongs to the operator.
- Files, the branch and `build/` are isolated. Postgres, the ports and the `ej.sh` forwards are shared.
- Run the shared stack in one worktree at a time. An importer with [a stack of its own](#a-second-importer-on-a-stack-of-its-own) runs beside it.

## What is and isn't isolated

**Isolated:** source files, the branch, Gradle `build/` output.

**Not isolated:** the local runtime. Postgres (host port `56298`), the importer (`8081`), the BFF (`8080`) and the frontend (`5173`) are fixed, shared,
single-tenant resources.

**Shared:** the port-forwards of `scripts/ej.sh`. It records them under `ej/` in the shared `.git` directory. `up` in a worktree uses the forwards that
another checkout started. `down` in any checkout stops them.

**Shared:** `FETCH_HEAD`. It is in the shared `.git` directory, so the `git fetch` of another session can replace it between two of your commands. Fetch
the branch, then use `origin/<branch>` in each command after it. Do not use `FETCH_HEAD`.

So the rule is: **edit in parallel, run the stack one worktree at a time.**

**An agent always works in a worktree of its own.** The main checkout belongs to the operator. An agent reads there and runs gates there. It does not
switch the branch there and does not commit there. Another session that switches the main checkout's branch takes every uncommitted file with it.
AGENTS.md § Agent Instructions has the rule.

## 1. Create a worktree

Claude Code can create and enter one for you. This puts a fresh checkout in `.claude/worktrees/tresor` on a new branch `worktree-tresor`, branched from
`origin/main`, and starts the session there:

```bash
claude --worktree tresor
```

Run it again with another name in a second terminal for a second isolated session. (You can also just ask Claude to
"work in a worktree" mid-session.)

**For work that ends in a pull request, plain git is usually nicer**, because you pick the branch name that
`/open-pr` will push. It reuses the branch it finds rather than cutting a new one, so a `--worktree` session would open
its PR from `worktree-tresor`:

```bash
git worktree add ../event-junkie-tresor -b feat/tresor origin/main
cd ../event-junkie-tresor
claude
```

`.claude/worktrees/` is gitignored, so Claude-created worktrees never show up as untracked files in the main checkout.

IntelliJ can do the same from the UI ([JetBrains docs](https://www.jetbrains.com/help/idea/use-git-worktrees.html)):

- **Create** — Git tool window (<kbd>⌘9</kbd>) → **Worktrees** → **New Worktree**, or **Git | New Worktree**. Pick the source branch (`origin/main`), a project
  name and a location _outside_ this repository, e.g.
  `../event-junkie-tresor`. The worktree opens as its own project window. The same branch cannot be checked out in two worktrees, so give each one a new
  branch.
- **Switch** — double-click a worktree in the **Worktrees** tab, or right-click a branch in **Log** →
  **Open Worktree**.
- **Remove** — select it in **Worktrees** and click **Delete** (not possible for the main or currently open worktree, and commit first). A directory deleted by
  hand shows as _Prunable_ — **Prune** clears them.

The usual caveat about `.idea/workspace.xml` making IntelliJ treat every worktree as one project does not apply here: all of `.idea` is gitignored. Each
worktree window therefore needs its own SDK and run configurations — see the next two steps.

## 2. Set the worktree up

A worktree checks out tracked files only, so each one needs its own environment:

```bash
sdk env                                  # .sdkmanrc is tracked — this just works; an agent uses eval "$(scripts/jdk-env.sh)"
cd events-frontend && npm ci             # for the frontend only; scripts/format-markdown.sh can use the main checkout's oxfmt
scripts/map-assets.sh dev                # for the maps only: tiles, fonts and icons into events-frontend/public/map/ (needs Docker)
```

- `events-frontend/public/map/` is gitignored, so a new worktree has no map assets. Without them, the dev server shows the pins on an empty map.

- `scripts/format-markdown.sh` and the Markdown commit hook use the main checkout's oxfmt when the worktree has no `node_modules`. They do this only when
  that oxfmt has the version that the worktree's `package-lock.json` pins. If the versions differ, the script stops and names `npm ci` in the worktree's
  `events-frontend/`. Do not run it in the main checkout: other sessions use that install.

- Gradle's `build/` directories are per worktree, so the first build there compiles from scratch.
- The gitleaks pre-commit hook lives in the shared `.git` directory and is therefore **already active** in every worktree — no second `pre-commit install`.
- [`.worktreeinclude`](../.worktreeinclude) lists the gitignored files a worktree needs: the root `.envrc` and `http/http-client.private.env.json`.
  Claude Code copies them into each worktree it creates: `claude --worktree`, `EnterWorktree` and an agent with `isolation: worktree`.
  `git worktree add` does not read the file. After it, copy the same files from the main checkout:

    ```bash
    git -C ../event-junkie ls-files -o -i --exclude-from=.worktreeinclude | while IFS= read -r f; do cp "../event-junkie/$f" "$f"; done
    ```

- direnv does not load a copied `.envrc` until you run `direnv allow` in the new worktree.
- `infra/.envrc` is not copied. It holds the Hetzner, S3 and Scaleway credentials, and only `tofu` under `infra/` needs them. A worktree without
  them cannot plan or apply by accident.

## 3. Point the worktree at the existing database

**This is the one step that bites.**

Docker Compose derives its project name from the directory holding `compose.yaml`, and both `bootRun` and
`scripts/dev-env.sh` pass the _worktree's_ copy. So a worktree at `.claude/worktrees/tresor` comes up as compose
project `tresor`. That is a second Postgres container on a brand-new empty `tresor_postgres-data` volume, clashing
with the main checkout on host port `56298`. An empty database also makes `diff-snapshot` report every existing source
as `GONE`.

Export the main checkout's project name in every worktree shell, and compose reuses the running container, its volume and its seeded data instead:

```bash
export COMPOSE_PROJECT_NAME=event-junkie

# with it     →  Container event-junkie-postgres-1  Running        (reused, data intact)
# without it  →  Volume tresor_postgres-data  Creating              (empty DB, and port 56298 is already allocated)
```

Put it in the worktree's shell profile, a direnv `.envrc`, or the IntelliJ run configuration. Anywhere it is
guaranteed to be set before the first `bootRun`.

## 4. Take turns on the stack

Everything that only touches files runs in parallel across as many worktrees as you like: writing scrapers, fixtures and unit tests, `ktlintFormat`, `detekt`,
`:events-importer:test`. Everything with a port or a row in the database is serialised:

- **Take the lock before you use the stack.** The lock is the directory `build/dev-env-smoke.lock` in the main checkout, with an `owner` file that
  names the session and the source. Create it with `mkdir` before `dev-env.sh up`, an import or a Gradle task that writes classes. Run the `mkdir`
  as a step of its own that stops on failure, never chained with `;`. If the `mkdir` fails, another session holds the stack, so wait. A peer can run
  without the lock, so also check `lsof -nP -iTCP:8081 -sTCP:LISTEN`. After `dev-env.sh down`, remove the directory and tell the next session.
- **Only one worktree may hold the shared stack.** `scripts/dev-env.sh down` in the first, then `up` in the second.
- **`bootRun` does not hot-reload**: whichever worktree started the JVM is the code being smoke-tested. Restart after switching.
- **A migration one worktree applies stops every older checkout.** The importer and the BFF refuse to start on a schema newer than their own
  migrations (#5996). Rebase the older checkout onto a `main` that holds the migration, or start it against its own database. Until the migration
  merges, the importer of another branch starts only with `SPRING_FLYWAY_IGNOREMIGRATIONPATTERNS='*:missing,*:future'`. Tell the other sessions this, and
  say it in the PR. A data-only migration (an `UPDATE`) needs no file in the dev database. Start the importer before the file exists, and run the same
  `UPDATE` through `scripts/dev-env.sh psql`. Then run `dev-env.sh down` before the next Gradle run. Otherwise devtools restarts the importer, and Flyway
  applies the file.
- **Never let two worktrees import at once.** `snapshot` / `diff-snapshot` count events per source across the whole database, so the other session's import
  lands in your regression diff as an unexplained delta.
- Two concurrent Gradle builds mean two daemons at `-Xmx2g` each — two or three active worktrees is a sane ceiling on a laptop.

### A second importer on a stack of its own

An importer can run beside the shared one when it shares nothing with it. It needs its own Compose project, host ports and database. Use this to
import one venue while another session holds the shared stack. Set every variable in the same call as each `dev-env.sh` command:

```bash
export COMPOSE_PROJECT_NAME=event-junkie-<slug>      # its own containers and volumes
export POSTGRES_HOST_PORT=56398 MINIO_HOST_PORT=9100 MINIO_CONSOLE_PORT=9190 MAILPIT_SMTP_PORT=1125 MAILPIT_UI_PORT=8125
export SERVER_PORT=8091                              # the port the importer binds
export IMPORTER_HOST=http://localhost:8091           # the address dev-env.sh calls
scripts/dev-env.sh up
scripts/dev-env.sh seed-one <venue.json> <source.json> && scripts/dev-env.sh import <slug>
scripts/dev-env.sh down && docker compose -p event-junkie-<slug> down -v
```

- **Set `SERVER_PORT` and `IMPORTER_HOST` together.** `IMPORTER_HOST` alone changes only the address that `dev-env.sh` calls. The importer then
  still binds `8081`.
- **The database starts empty.** There is no earlier state to compare with, so a regression check with `diff-snapshot` still needs the shared stack.
- **`scripts/force-import.py local` always calls `8081`.** On a second stack it reaches the importer of the other session.
- **`down -v` deletes the volumes of the project it names.** Name your own project, never `event-junkie`.

## 5. Expect conflicts in the shared files

One worktree = one venue = one PR (that is exactly the `/next-importer` contract). Every importer PR touches the same handful of shared files, so resolve these
**deliberately** rather than accepting either side:

| File                                         | What conflicts                                                                                           |
| -------------------------------------------- | -------------------------------------------------------------------------------------------------------- |
| `docs/EVENT_DATA_SOURCES.md`                 | the status **count** table plus the moved row — recount after rebasing; both sides bump the same numbers |
| `http/importer/dev-seed.http`                | generated: take either side, then run `scripts/dev-seed-parity.sh`; never resolve it by hand             |
| `events-importer/.../scraper/EventSource.kt` | one new enum entry each                                                                                  |
| _(none — file an issue)_                     | a smoke-test finding goes to the tracker, not to a file                                                  |

**Rebase a feature branch onto `main`. Do not merge `main` into it** — PRs here are merged with "Rebase and merge",
which a merge commit blocks.

A venue is one file under `http/importer/seed/venues/` (#2824). Only the generated `dev-seed.http` can conflict, when two new venues sort next to
each other. Regenerate it. **A branch from before #2824 edits `dev-seed.http` by hand**, so its rebase stops there. Convert its blocks into venue files:

```bash
git rebase origin/main                                         # stops on http/importer/dev-seed.http
git show REBASE_HEAD:http/importer/dev-seed.http > temp/old-seed.http   # the branch's hand-written version
python3 scripts/seed_venues.py split temp/old-seed.http        # writes a file for each venue that has none
python3 scripts/seed_venues.py split temp/old-seed.http --venue "<Name>"  # and overwrites one the branch changed
scripts/dev-seed-parity.sh                                     # regenerates dev-seed.http from the files
git add http/importer/seed/venues http/importer/dev-seed.http && git rebase --continue
```

`split` changes an existing file only when `--venue` names it. The old file holds every other venue as it was when the branch started.

## 6. Clean up

```bash
git worktree list
git worktree remove ../event-junkie-tresor   # add --force if it still holds uncommitted work
git worktree prune                            # drop metadata for directories deleted by hand
```

Remove a worktree and its branch when its pull request is merged. Check the state first: `gh pr view <n> --json state` must show `MERGED`.
A rebase merge leaves the branch unmerged to git, so delete it with `git branch -D <branch>`. That flag also deletes unpushed work, so use it only on
`MERGED`.

[`/git-cleanup`](../.agents/skills/git-cleanup/SKILL.md) finds every finished worktree and branch and removes the ones you confirm.

`git worktree remove` deletes the directory but keeps the branch. Claude's own exit prompt for a `--worktree`
session offers to remove the branch too, so **decline it unless the work is pushed or merged**. Sessions started with `-p` are never cleaned up automatically.
