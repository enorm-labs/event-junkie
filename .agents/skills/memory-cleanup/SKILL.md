---
name: memory-cleanup
description: "Claude Code's auto-memory for this repository sorted into delete, promote, merge, update and keep by the repo, GitHub and the dates it names; changes only what the operator confirms"
disable-model-invocation: true
---

# Memory Cleanup

Claude Code keeps a per-repository auto-memory: one Markdown file per fact under `~/.claude/projects/<checkout path>/memory/`, and the index `MEMORY.md`
that every session loads. Nothing removes a memory when the fact behind it stops being true, or when the repository starts to say the same thing. This
command checks every memory against the repository, GitHub and the dates it names, and sorts it into **delete**, **promote**, **merge**, **update** and
**keep**. It changes only what the operator confirms.

Argument: memory names (the file name without `.md`), to check only those. Without one, every memory.

## Important

- **Read-only until the operator answers.** Steps 1 to 4 change nothing. Step 5 changes only the items the operator confirmed.
- **Other sessions write memories at the same time.** A file changed in the last hour is **keep**, whatever it says. Read a file again just before you
  change it.
- **A memory is evidence of something once true, not of what is true now.** Check every file, script, flag, issue and version it names against `origin/main`
  and GitHub. The main checkout can lag `origin/main`.
- **The repository is public; the memory is private.** A memory can hold a name, an e-mail address, a path in the operator's home or a machine detail. A
  promotion carries the rule, never those. AGENTS.md § Privacy applies to every line that goes into the tree.
- **A promotion is a pull request, not a memory edit.** The memory stays until the PR merges. The next run then finds the rule in the repository and offers
  the memory as **delete**.
- **An operator decision stays a memory** ("declined", "parked", "do not propose"), unless the decision belongs to the project. Then it is a promotion to an
  ADR (`/write-adr`) or to the document a reader reaches for.
- Delete with `trash` where it exists, so a mistake can be undone from the Trash. Never `rm -rf` on the memory directory.

## Step 1 — List

```sh
main=$(git worktree list --porcelain | sed -n '1s/^worktree //p')
mem="$HOME/.claude/projects/$(printf '%s' "$main" | sed 's/[^A-Za-z0-9]/-/g')/memory"
ls "$mem"
git fetch -q origin
```

Read `MEMORY.md` and every memory file in full. Check the index against the directory:

- a file with no line in `MEMORY.md`, or a line whose file is gone
- a file without the `name`, `description` and `metadata.type` frontmatter
- an index line whose hook no longer matches the file's content
- a `[[name]]` link to a memory that does not exist (a link is allowed to point ahead; list it, do not count it as a defect)

## Step 2 — Collect the evidence

For each memory, collect what decides it. Pace `gh` calls (`sleep 0.45`) when there are many.

- **It names its own end.** "then delete this memory", "until #N merges", "untested", "confirm on the first …", a due date, an expiry. Check whether the end
  came: the issue or PR state, the date against today, the logs or runs that would show it.
- **Issues and PRs it names.** `gh issue view <n> --json state,closedAt` and `gh pr view <n> --json state,mergedAt`. A memory about a workaround for an open
  issue becomes stale when the issue closes.
- **Files, scripts, flags, settings and commands it names.** `git --no-pager grep -n '<name>' origin/main` and `git cat-file -e origin/main:<path>`. A
  renamed or removed name is **update** or **delete**.
- **The repository already says it.** Search `origin/main` for the rule's key terms in `AGENTS.md`, every `*/AGENTS.md`, `.github/instructions/`,
  `.agents/skills/`, `docs/` and the KDoc or comment next to the code it is about. Same rule, same strength: the memory is a duplicate.
- **Another memory says it, or most of it.** Two memories about one tool, one script or one failure mode are a candidate for one.
- **Dates and versions.** A "since", "next expiry" or "due" date, or a pinned version, against today and the version files on `origin/main`.

## Step 3 — Who needs it

For a memory that is still true, decide where it belongs:

| The fact is about                                                                  | It belongs in                                                                             |
| ---------------------------------------------------------------------------------- | ----------------------------------------------------------------------------------------- |
| The operator: preferences, eyesight, accounts, how they want to be asked           | memory                                                                                    |
| The operator's machine: Colima, tmux sessions, local tunnels                       | memory, or `docs/DEVELOPMENT.md` when every contributor's machine has it                  |
| A decision the operator made for themselves (declined a tool, parked a mail)       | memory                                                                                    |
| A trap any agent or contributor in this repository hits (a gate, a script, CI, gh) | the rule file or `AGENTS.md` that loads where the trap is, or the script's `--help`       |
| How one skill must run                                                             | that skill's `SKILL.md`                                                                   |
| A recurring task done by hand, with steps                                          | a new skill, or a step in the skill that already runs near it                             |
| One venue, source or parser                                                        | the scraper's KDoc, or `docs/EVENT_DATA_SOURCES.md`                                       |
| The world: Berlin, the scene, the event business, a genre, an event type           | the matching note in `docs/knowledge/`, with a source and a `Checked:` date by its README |
| A CI flake with a known cause                                                      | an issue, and the memory until the fix merges                                             |

A Claude Code session is not the only reader: Codex, Copilot and the cloud agents in `.github/workflows/` never see this memory. A trap they hit too is a
promotion.

A fact about the world is a promotion for the same reason: `/instagram-post`, `/event-gaps`, `/fix-events` and `/enrich` read the notes, not the
memory. The notes are public, so the promotion carries the fact and its source, and names a person only for the public work the person publishes. The
operator's taste for a post, and a note on strategy or audience, stay in memory: they are not facts about the world, and the notes are no place for them.

## Step 4 — Classify, then report

Check the rows in order. The first row that matches decides.

| Evidence                                                                                       | Class       |
| ---------------------------------------------------------------------------------------------- | ----------- |
| Changed in the last hour                                                                       | **keep**    |
| Its own end came: the issue closed, the check ran, the date passed and nothing replaced it     | **delete**  |
| What it names is gone from `origin/main`, and nothing took its place                           | **delete**  |
| The repository says the same rule at the same strength                                         | **delete**  |
| Still true, and Step 3 puts it in the repository                                               | **promote** |
| Another memory covers the same subject                                                         | **merge**   |
| Partly wrong: a renamed file, a closed issue in a still-true rule, a past date, a broken index | **update**  |
| Still true, belongs in memory, index line matches                                              | **keep**    |

Lead with the verdict, then the lists. Every line carries its evidence. A **promote** line names the target file; a **merge** line names the memory that
remains; an **update** line shows the change.

```text
Memory cleanup: 4 delete, 3 promote, 2 merge, 3 update, 78 keep

DELETE
  1. open-pr-watcher-fail-path-untested   its end came: PR #6812 printed `watcher: fail` on 2026-12-18
  2. kotlin-bump-waits-for-codeql         same rule as ci-cd.instructions.md § Required checks

PROMOTE
  3. gates-skip-untracked-files           → AGENTS.md § Agent Instructions, beside "Build verification"
  4. playwright-route-api-glob-…          → testing.instructions.md § Playwright

MERGE
  5. code-quality-run-not-retryable + kotlin-bump-waits-for-codeql   → one memory, code-quality-kotlin

UPDATE
  6. spring-tools-agent-plugin-declined   5.6.0 released 2027-03-17: trial #6993 can start
  7. MEMORY.md                            line for colima-docker-setup: hook says 2026-12-01, file says 2026-11-17

KEEP
  user-colour-blind                       the operator, still true
  remote-control-private-mac              the operator's machine
```

Then stop and wait. The operator answers with numbers, a class name, or `all`.

## Step 5 — Apply

Re-read each confirmed memory first. A file changed since Step 1 goes back to **keep**, and the report says so.

- **delete**: `trash "$mem/<name>.md"`, then remove its line from `MEMORY.md`. Remove or repoint every `[[name]]` link to it.
- **update**: edit the file and its `MEMORY.md` line. Keep the frontmatter and the **Why:** and **How to apply:** lines.
- **merge**: write the merged memory into the file that remains, keep its frontmatter, trash the other, fix the index and the links.
- **promote**: in a worktree of its own ([AGENTS.md](../../../AGENTS.md)), write the rule into the target in that file's own style: Simplified Technical
  English under `docs/`, replace rather than append, no counts. Run the gates the target needs (`scripts/format-markdown.sh`, `scripts/skill-parity.sh`
  for a skill, `scripts/rules-parity.sh` for a rule file), then open one PR for every promotion through `/open-pr`. Leave the memory. Add to its body:
  `Promoted in PR #<n>; delete when it merges.`

End with the counts before and after (`ls "$mem" | wc -l`, and the lines of `MEMORY.md`), and the PR link if one opened.
