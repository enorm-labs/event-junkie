---
name: open-pr
description: "Branch, commit (Conventional Commits), push and open a pull request for the current work in one pass, with the PR body this repository expects. Use only when the user types /open-pr; it is their permission to commit and push."
disable-model-invocation: true
---

# Open PR

Take the current work from a clean working tree to an open pull request in one go: branch, commit with a Conventional Commits message, push, and open the PR.
This is the standard "ship it" flow — the manual equivalent of
"create a branch, commit with `/commit-message`, and open a PR".

## Important

- Always run git commands with the pager disabled (`git --no-pager …` or `GIT_PAGER=cat`) to avoid hanging on interactive output — see AGENTS.md.
- This skill **is** the explicit user permission to commit and push (AGENTS.md otherwise forbids unsolicited commits/pushes). Don't invoke it on your own
  initiative.
- Never commit directly to `main`. An agent's own work starts in a worktree from `origin/main`; a change on `main` in the main checkout gets a branch
  only as step 3 says.
- The `gh` CLI is installed and authenticated — use it to open the PR.

## Steps

1. **Inspect the state.** Run `git status` and `git --no-pager diff` (plus `git --no-pager diff --staged` if anything is already staged) to see what changed. If
   the tree is clean with nothing to commit, stop and say so. Use the conversation history for the _why_ behind the change — it usually carries motivation the
   diff alone doesn't.

2. **Sanity-check the changes.** Skim the diff for anything that shouldn't ship: stray debug output, secrets, commented-out code, unrelated edits, leftover
   scratch files. If something looks out of place, flag it to the user before committing rather than sweeping it in.

3. **Create the branch.** Derive a short, descriptive branch name from the change using the Conventional Commits type and scope, e.g.
   `feat/events-venue-filter`, `fix/importer-null-price`, `docs/agents-pr-flow`.
    - If currently on `main` in the main checkout, which [AGENTS.md](../../../AGENTS.md) § Agent Instructions keeps for the operator: cut the branch there
      only when the operator made the change there or asks for it, `git checkout -b <type>/<slug>`.
    - If already on a non-`main` feature branch: assume it's the intended branch and reuse it (mention this). Only ask if the branch name clearly doesn't match
      the current change.
    - **If the change is a _new_ one and you are still on the last one's branch, start a new worktree from `origin/main`.** `git checkout -b` from a feature branch stacks the
      new branch on the old one, so the PR carries the parent's commits too and its diff is wider than the change — a reviewer approves files you never meant
      to put in front of them. It is easy to miss precisely because the PR still says "into main" and merges cleanly. Recovery once the parent has merged is
      `git rebase --onto origin/main <parent-head>`, then force-push.
    - **A stack on purpose** — follow-ups the operator wants as separate PRs on an unmerged one — cuts each child from its parent's branch and opens it
      with `--base <parent-branch>`. Then `gh stack link <parent> <child> …` joins the PRs, bottom first, into one stack on GitHub. Merge it with
      `gh stack merge <stack> --rebase --yes`: `main` takes only rebase merges, and the stack lands all or nothing. A PR merged on its own leaves its
      child retargeted to `main` but still carrying the parent's old commits; rebase the child with `git rebase --onto origin/main <old-parent-head>`
      before anyone arms its merge. `scripts/setup-mac.sh contributor` installs the pinned `gh stack` extension.

4. **Stage the changes.** Stage the files that belong in this PR (`git add …`; `git add -A` is fine when the whole tree is the change). Leave out anything you
   flagged in step 2 unless the user wants it in.

5. **Write the commit message.** Follow the [commit message prompt](../commit-message/SKILL.md): Conventional Commits 1.0.0, an imperative subject under the
   type/scope, and a body explaining the _what_ and _why_ (body lines are not capped at 72 chars in this repo). Commit via `git commit -F -` with a heredoc so
   the multi-line message and trailers stay intact. A message that names a guarded command (`tofu apply`, `helm upgrade`, an operator script) goes
   into a file instead, by the Write tool, then `git commit -F <file>`: `scripts/guard-bash.sh` does not set a heredoc body aside. Include any commit trailers your harness requires (e.g. a `Co-Authored-By:` line).

6. **Push.** `git push -u origin <branch>` to set upstream on first push.

7. **Open the PR.** Use `gh pr create` targeting `main`. Title = the commit subject. **The body is
   [`.github/pull_request_template.md`](../../../.github/pull_request_template.md), filled in**: `--body` replaces the template, so read it and keep its headings in its
   order. Pass the body via `--body "$(cat <<'EOF' … EOF)"` to preserve formatting, and append any PR footer your harness requires.

    - `## What and why`: what changed and why; for a larger change, a short list.
    - `## Checks`: the `/verify` result block, or what ran instead, or "not tested" with the reason. Never claim a check that did not run.
    - **Delete every section that does not apply**, as the template's comments say. An empty `## After deploy` fails `label-pr.yml`.
    - `## Privacy & legal`: tick the box, or name the AGENTS.md § Privacy category the change is in and what this PR updates for it.
    - `## Test suites`: tick the box, or name the AGENTS.md § Deployed-system suites row the change is in and what this PR updates for it. When the
      update is a follow-up, file it with [`/new-issue`](../new-issue/SKILL.md) first and link it here.
    - `## Contributor Licence Agreement`: delete it. The section is for a contributor from a fork; the maintainer's own PRs, and an agent's working for
      the maintainer, do not carry it.
    - `## Accessibility`: for a change under `events-frontend/`, tick the box when it holds, or say what does not and why. Delete it otherwise.
    - **If the change closes an issue, put `Closes #<n>` in the PR body** — on its own line, near the top of `## What and why`. This repo allows only
      **Rebase and merge** (squash and merge commits are both disabled), so a closing keyword in a commit message would work too — but the PR body is one line
      to fix when the number changes, whereas a commit means rewriting history, and it survives the amending a branch goes through during review. Use `Closes`
      rather than `Fixes`/`Resolves`, one line per issue.
    - **Set the milestone to the issue's own** (`gh pr edit <pr> --milestone '…'`). An issue without one is unscheduled,
      so its PR gets none. A PR that closes no issue gets none either.
    - **If a visitor can see the change, attach before and after screenshots.** Take them with `scripts/pr-screenshots.sh <path>...`: before is the base
      (`--base`, default `origin/main`), after is the branch. It builds both, serves each on a free port with production's API, and prints a before and
      after table. It starts no dev server, so it runs in any worktree. Put the table under the template's `## Screenshots` and pass each referenced
      `./build/pr-screenshots/<file>.png` with `--attach`, from the repository root; `gh` uploads the file and rewrites the link. A later
      `gh pr edit --body-file` passes the same `--attach` files again, or the local paths come back and the images break (#6937). `--click` opens a menu,
      `--scroll` brings a list end into view, and `--label` keeps a second run from overwriting the first. A map panel opens only on a pin click, never from
      a query: `--click '.venue-map [aria-label^="<Name>"]' --scroll '.venue-map'` on `/en/map` or `/en/venues?view=map&q=<slug>`. The filter sheet below 768 px opens with `--click 'main button[aria-haspopup="dialog"]'`: without `main` the header's search button matches first. `--click` repeats, in order, so a second one opens a menu inside the sheet (#7932). Open one shot before you
      trust an identical pair, because a page that never loaded compares identical too. **A field the branch adds to an API response** is
      absent from production until the deploy: `--stub '<slug>.<field>=<value>'` sets it on both sides (#5141), and the PR says the field is stubbed. **A query key the branch adds** is refused by production's API, so the list shows its load error: open the new control from a key production knows, such as `?venueType=club`. A design rule change needs the picture
      ([design.instructions.md](../../../.github/instructions/design.instructions.md) § How a rule leaves this list). Mechanics: the [`gh` skill](../gh/SKILL.md).
      **A state that depends on the clock or on data production lacks** — a set playing now, a night on now, a cancelled event — is out of the script's
      reach. Write a short Playwright script instead: build both sides with `vite build --outDir`, serve each with `vite preview`, answer the event's
      `/api/**` with `page.route` and a stubbed body with invented names, and fix the time with `page.clock.setFixedTime`. Run it from `events-frontend/` as
      `node --input-type=module - < script.mjs`, or `@playwright/test` does not resolve. Say in the PR that the shots show a stub (#4369).
      A change to `events-admin/` gets them too, from `scripts/admin-screenshots.sh <path>...`: the same two builds, its API answered from the fixtures in
      `events-admin/screenshot-fixtures/`, and `--click`, `--fill`, `--select` and `--wait` steps for a state such as an open panel or an error. Say in the PR
      that the shots show fixture data.
    - **Say what has to happen after it deploys**, if anything: a forced import so a parser fix reaches stored rows, a check that a migration ran, a
      script to run, an alert rule to apply (`both: apply-alerts <rule>`, never `run deploy/alerts/apply.sh`), a dashboard to apply
      (`both: apply-dashboards <file>`), one bodiless admin write (`production: admin PUT /api/admin/…`). `label-pr.yml` fails a change to an alert
      rule or a dashboard without its step. An admin write that needs a body stays an operator step: a body can carry personal data, and the PR is public.
      Write it under `## After deploy` in the format [`/post-release`](../post-release/SKILL.md) reads, one `- [ ]` line per step.
      A step that needs a window or a quiet day says when it is due: "over 3 days" becomes `production (3 days after deploy):`, and a re-key
      that collides with today's rows becomes `both (dark day <slug>):`. Without that, every `/post-release` run before the date reports it again.
      `label-pr.yml` sets the `after-deploy` label from an unticked step, and fails a section with no step. The queue then lives on the pull request, so no
      session has to stay open waiting for the release.
    - **Move the issue on the board**: `scripts/issue-board.sh status <n> 'In review'`. Merging the PR closes the issue, and the project's
      `Item closed` workflow (Project → ⋯ → Workflows) sets `Status: Done` — a **project setting, not a property of GitHub**. **If a card does not move
      after a merge, check that workflow before assuming anything about the issue.**

8. **Watch the checks in the background.** Start the watcher right after `gh pr create`, as a background task (in Claude Code, `run_in_background`), and
   carry on. The watcher exits on the **first failed check**, so the notification brings you back as soon as a build breaks, not when the last check ends.
   Otherwise it exits when every required context of the ruleset has passed. Do not call the PR green, and do not hand it over as done, before a `done`
   notification arrives.

    ```sh
    scripts/watch-pr-checks.sh <n>     # run_in_background; prints `watcher: fail`, `done`, `stalled` or `stuck`
    ```

    - **`watcher: done (hold)`** is green apart from the Merge gate, which the `hold` label fails on purpose. Never remove `hold` to turn it green: that is
      the operator's call.
    - **`watcher: done (approval)`** is green apart from the Merge gate of a bot's PR, which waits for a person's approval of the head. Tell the
      operator; the approval is theirs, never yours.
    - **`watcher: stalled`** means the head has no `pull_request` run ten minutes on. First run `gh pr view <n> --json mergeable`: `CONFLICTING`
      means GitHub cannot build the merge commit and starts no `pull_request` workflow, so rebase onto `origin/main`. Otherwise GitHub lost the
      `opened` event: run the `gh pr close` and `gh pr reopen` it prints, then start the watcher again.

    - **One watcher per PR.** A session that opened several PRs starts one background watcher for each, each with its own PR number.
    - **`fail` does not mean the other checks finished.** They keep running. Read the remaining results with `gh pr checks <n>` before you push the
      fix, so one push fixes every failure.
    - **`watcher: stuck`** means every check still pending belongs to a job that already finished: GitHub left the row behind. The output names each
      conclusion. Run the `gh run rerun` it prints, then start the watcher again. A conclusion other than `success` is red: read its log first.
    - **On red**, read the failing job's log (`gh run view <run-id> --log-failed`), say which check failed and why, and fix it on the branch — amend and
      `--force-with-lease`, then start the watcher again.
    - **The watcher only observes.** No checkout, commit or push inside the background task; those stay in the foreground.
    - `Backend build` is the long pole, at about eight minutes. Everything else reports inside a minute.

9. **Report.** Print the branch name, commit subject, the PR URL that `gh` returns, and the check result — or that the watcher is still running.

## Notes

- **Verify before shipping.** For a change that touches code, run [`/verify`](../verify/SKILL.md) before step 5 and record the outcome in the PR's
  `## Checks` section. If the user asked to skip it, say the PR is unverified.
- **Multiple logical changes.** If the diff spans clearly unrelated concerns, say so and offer to split them across commits (or PRs) rather than bundling
  everything into one.
- **Re-running on an existing PR branch.** If the branch already has an open PR, don't open a duplicate — **amend the existing commit**, push it with
  `git push --force-with-lease`, bring the PR title and body back in step with the diff, and start the step 8 watcher again. A branch normally lands as one commit here, because `main` allows
  only **Rebase and merge** and replays every commit as written. See AGENTS.md § Agent Instructions.
- **Draft PRs.** Add `--draft` when the user wants early feedback or CI signal before the work is final.
