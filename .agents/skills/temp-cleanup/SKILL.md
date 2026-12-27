---
name: temp-cleanup
description: "The main checkout's `temp/` sorted into safe, ask first and keep by kind, age and the state of its issue or PR; deletes only what the operator confirms"
disable-model-invocation: true
---

# Temp Cleanup

Removes the files in `temp/` that nothing needs any more. Plans, handovers and the dated reports of `/daily-check`, `/worklist`, `/admin-review`,
`/musicbrainz-review` and the other skills land there, and `temp/` is gitignored, so nothing else removes them. This command sorts every entry into **safe
to remove**, **ask first** and **keep**, and deletes only what the operator confirms.

Argument: `--days N`, the age in days after which a dated report is old. The default is 14.

## Important

- **Read-only until the operator answers.** Steps 1 to 3 change nothing. Step 4 deletes only the items the operator confirmed.
- **Other sessions write to `temp/` at the same time.** A file changed in the last 24 hours, or one a process holds open, is **keep**, whatever its name says.
- **The newest file of each kind is input to the next run.** `/musicbrainz-review`, `/artist-cleanup` and `/genre-cleanup` reuse the verdicts of the newest
  earlier TSV, and `/afk merge` reads the newest handover. Never offer the newest file of a kind and environment, however old it is.
- **An undo file is the only record of a hand write.** `*-applied.md`, `*-undo/` and `*-before.*` hold the values before an admin write. So does a
  snapshot of one entity, `event-<id>…` or `artist-<id>…`, with or without a date in its name: it is the GET taken before a PUT. They are **ask first** at
  most, never **safe**.
- **Never touch `temp/review-verdicts/`.** `scripts/review-verdicts.sh` owns it.
- **`temp/` is per checkout.** This command cleans the main checkout's `temp/`. A worktree's `temp/` goes with the worktree, and `/git-cleanup` reports it.
- Delete with `trash` where it exists (macOS 15 and later), so a mistake can be undone from the Trash. Otherwise `rm`, never `rm -rf` on `temp/` itself.

## Step 1 — List

```sh
main=$(git worktree list --porcelain | sed -n '1s/^worktree //p')
cd "$main/temp"
du -sh .
find . -mindepth 1 -maxdepth 1 ! -name review-verdicts -exec stat -f '%Sm|%z|%N' -t '%Y-%m-%d' {} + | sort
lsof +D . 2>/dev/null | awk 'NR>1 && $(4) != "cwd" {print $(1), $(2), $NF}' | sort -u     # files held open
```

For a directory, take the newest file inside it as its date: `find <dir> -type f -exec stat -f '%Sm' -t '%Y-%m-%d' {} + | sort | tail -1`.

## Step 2 — Group by kind

The kind is the name without its date, its environment and its extension: `daily-check-2026-12-03.md` and `daily-check-2026-12-03-applied.md` are the
kinds `daily-check` and `daily-check-applied`. The environment (`production`, `staging`) is part of the kind, so the newest of each is kept. An entity
snapshot has no kind: `event-15679-2026-11-29.json` is one event's record, not a report, so the "newer one of its kind" rule never applies to it.

For a plan named `<n>-<slug>.md`, `<n>` is an issue or a PR number. Read its state:

```sh
gh issue view <n> --json state,closedAt --jq '"\(.state) \(.closedAt)"'
gh pr list --state all --search "<n> in:body" --json number,state --limit 5    # the PR that closes it
```

Pace the `gh` calls (`sleep 0.45`) when there are many plans.

## Step 3 — Classify

Check the rows in order. The first row that matches decides.

| Evidence                                                                                                 | Class         |
| -------------------------------------------------------------------------------------------------------- | ------------- |
| Changed in the last 24 hours, or held open by a process                                                  | **keep**      |
| The newest of its kind and environment                                                                   | **keep**      |
| Plan whose issue is open, or whose PR is open                                                            | **keep**      |
| Undo file (`*-applied.md`, `*-undo/`, `*-before.*`, `event-<id>…`, `artist-<id>…`) younger than `--days` | **keep**      |
| Undo file older than `--days`                                                                            | **ask first** |
| Empty file (`*.err` and the like)                                                                        | **safe**      |
| Dated report older than `--days`, a newer one of its kind exists                                         | **safe**      |
| Plan whose issue is closed and whose PR merged                                                           | **safe**      |
| Plan whose issue was closed without a merged PR                                                          | **ask first** |
| No date and no issue number (a screenshot, `accounts-production.json`, a scratch dir)                    | **ask first** |
| Dated report younger than `--days`                                                                       | **keep**      |

For an **ask first** item, show what it is: the first heading or line of a Markdown file, the file count of a directory, the size of a large one.

## Step 4 — Report, then delete

Lead with the verdict and the size that would go, then the three lists. Group the safe reports by kind rather than listing every file. Every line carries its
evidence.

```text
Temp cleanup: 412 safe (180 MB), 23 ask first, 108 keep — temp/ is 226 MB

SAFE — nothing is lost
  1. daily-check-*.md          64 files, 2026-10-02 … 2026-12-05   newest kept: daily-check-2026-12-20.md
  2. worklist-production-*     41 files, 2026-10-14 … 2026-12-05   newest kept: worklist-production-2026-12-19.md
  3. ac.err, acc-err.txt, accounts.err                              empty
  4. 398-accounts-plan.md                                           #398 CLOSED, PR #412 MERGED

ASK FIRST
  5. undo-2026-12-05/           3 files, admin writes of 2026-12-05
  6. Screenshot 2026-11-09 at 22.26.58.png   689 KB, no issue
  7. 6515-status-before.tsv     544 KB, #6515 CLOSED

KEEP
  musicbrainz-review-production-2026-12-19.tsv   newest of its kind
  5722-reading-shouted-head.md                   #5722 OPEN
  admin-review-2026-12-20.md                     changed today
```

Then stop and wait. The operator answers with numbers, `safe`, or `all`. Write the confirmed paths to a file in the scratchpad, one per line, and check each
again before it goes:

```sh
lsof +D . 2>/dev/null | awk 'NR>1 && $(4) != "cwd" {print $NF}' | sort -u      # any confirmed path here goes back to keep
if command -v trash >/dev/null; then del=(trash); else del=(rm -r --); fi   # macOS trash takes no --
while IFS= read -r p; do "${del[@]}" "./$p"; done < "$list"
```

The listing is a snapshot. A path changed since Step 1, or held open now, goes back to **keep**, even though the operator confirmed it, and the report says so.
End with the size and entry count before and after: `du -sh .` and `ls | wc -l`.
