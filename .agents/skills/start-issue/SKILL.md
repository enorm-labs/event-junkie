---
name: start-issue
description: "Claim an issue, move the board, cut the branch, read its dependencies, plan"
argument-hint: "<n>"
---

# Start Issue

Pick up an issue: claim it, move it on the board, cut the branch, read everything it depends on, and produce a plan — **before** writing code.

Usage: `/start-issue 313`

## Important

- **Plan, don't implement.** This skill ends with a plan the user approves. It is the deliberate pause between "which issue" and "here is a diff".
- **Never start from another feature branch, and never in the main checkout.** A branch cut from a feature branch stacks on it, so the PR carries the
  parent's commits and its diff is wider than the change. It merges cleanly and still says "into main", which is exactly why it gets missed. So branch from
  `origin/main`, in a worktree of the session's own ([AGENTS.md](../../../AGENTS.md) § Agent Instructions).
- Claiming an issue and moving it to _In progress_ is visible on a public board. That's fine and expected — but don't do it for an issue the user is only asking
  about.

## Steps

1. **Read the issue properly.**

    ```sh
    scripts/issue-board.sh show <n>     # type, labels, milestone, assignee, Status, Priority
    gh issue view <n>                   # the full body, including its Links footer
    ```

2. **Check it is actually startable.** Stop and say so if:
    - it's `blocked` and the blocker is still open — offer the blocker instead
    - it's `needs-decision` and the decision is unmade — the decision is the work; offer to do that
    - it's `needs-deployment` — it is not blocked on effort and cannot be finished locally
    - it's `size:XL` — that label is a _defect flag_, not an estimate. Split it into sub-issues first.
    - it's already assigned to someone else
    - another session holds it. Every session runs as the user, so the assignee cannot show this. Any one of these signals is a claim: Status is
      _In progress_ or _In review_, a remote branch exists (`git ls-remote --heads origin '*/<n>-*'`), or an open PR will close it
      (`gh issue view <n> --json closedByPullRequestsReferences`). Continue only when the user says the claim is stale.

3. **Read what it depends on.** This is the step that earns the skill its place, and the one most worth not rushing:
    - every issue named in its **Links** footer — `Blocked by`, `Related`, `Parent`
    - every file, function and document the body names. The bodies cite real paths (`EventUpsertService.dropPastEvents`, `ArtistNameMapping.kt`) precisely so
      this is a read rather than a hunt
    - any **ADR** it references — several issues exist only because an ADR decided something, and the ADR carries constraints the issue summarises
    - for an importer defect: **the scraper's KDoc**, which is the home for that source's accepted limitations. Something the KDoc records as deliberate is not
      a bug to fix.

4. **Claim it.**

    ```sh
    gh issue edit <n> --add-assignee @me
    scripts/issue-board.sh status <n> 'In progress'
    ```

5. **Cut the branch from `origin/main`, in a new worktree.**

    ```sh
    git fetch origin
    git worktree add ../event-junkie-<n> -b <type>/<n>-<slug> origin/main     # fix/313-heimathafen-genre-taxonomy
    ```

    Then work in `../event-junkie-<n>`. `EnterWorktree` does the same, and names the branch `worktree-<name>`: rename it with `git branch -m`.

    The type comes from the issue's own type and area: `feat/`, `fix/`, `docs/`, `chore/`, `refactor/`. Including the issue number makes the branch
    self-documenting in `git branch` and in the PR list.

6. **Write the plan to `temp/<n>-<slug>.md`**, which `.gitignore` covers. [AGENTS.md](../../../AGENTS.md) § Agent Instructions carries the rule and the two
   reasons it exists. Name the file for the issue, so the next session finds the plan for #313 without reading all of `temp/`. Cover:
    - **What changes** — the files, and what happens in each
    - **How it will be verified** — which tests, and whether [`/verify`](../verify/SKILL.md) is needed in full or in part
    - **Whether it needs a `--full` re-seed and a diff.** Any change to shared normalization does. The issue's own form asks this; confirm the answer still
      holds rather than trusting it. It's usually the difference between a one-hour change and a one-day one.
    - **What could go wrong** — especially anything cross-cutting. A parser change that looks local to one venue often is not.
    - **What is explicitly out of scope**, so the PR stays reviewable

7. **Present the plan and stop.** Get agreement before writing code.

## After the plan is approved

- **Attach the agreed plan to the issue as an artifact**, so it outlives the worktree and the session. Format it first, then:

    ```sh
    gh issue artifact create <n> 'temp/<n>-<slug>.md#Plan' --type plan          # prints the artifact number
    gh issue artifact edit <n> <artifact-number> --body-file temp/<n>-<slug>.md  # after the plan changes; keeps the edit history
    ```

    **The repository is public, and so is every artifact.** The rule in [AGENTS.md](../../../AGENTS.md) § Privacy & GDPR applies: name an event by its id and
    mask a contact (`w***@…`, digits as `#`). `scripts/mask-fixture-contacts.py` reads fixtures only, so check the plan by eye. The
    [`gh` skill](../gh/references/issue-artifacts.md) has the other subcommands.

- Implement, then [`/verify`](../verify/SKILL.md) — or the relevant subset.
- For an importer change, [`/importer-smoke`](../importer-smoke/SKILL.md) is the runtime check: seed, import, inspect the rows, diff against a snapshot.
- Ship with [`/open-pr`](../open-pr/SKILL.md), which puts **`Closes #<n>`** in the PR body.
- **Delete `temp/<n>-<slug>.md` once the PR merges.** The artifact on the closed issue is the record. Update the artifact before you delete the file if the
  plan changed during the work.
- Move the board on as you go: `scripts/issue-board.sh status <n> 'In review'` once the PR is open. Merging the PR closes the issue and the board follows,
  via the project's `Item closed` workflow — see [`/open-pr`](../open-pr/SKILL.md) for why that is worth remembering rather than trusting.
- **Setting a card to `Done` now closes its issue**, because `Auto-close issue` is enabled too. The two workflows are inverses and agree, so either end works
  — but `scripts/issue-board.sh status <n> Done` is no longer a board-only edit, and should not be used to tidy a card whose issue is meant to stay open.

## Notes

- **Findings that aren't this issue → a new issue.** Work like this reliably turns up two or three neighbouring problems. File them with `/new-issue` rather
  than widening this branch; scope creep in a parser PR is how a one-file change becomes unreviewable.
- **If the issue turns out to be wrong** — already fixed, no longer true, resting on a false premise — say so and propose closing it with an explanation. Some
  of these were extracted from a backlog that had been accumulating for months, and one KDoc reference was already stale when it was migrated.
- **An accepted limitation is not a bug.** If the scraper's KDoc says the venue never publishes the field, the issue is the thing that's wrong.
