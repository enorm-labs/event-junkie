# Vendored skill

Upstream: <https://github.com/cli/cli/tree/trunk/skills/gh>, MIT, © GitHub Inc. — `LICENSE` is the
one from the root of `cli/cli` and is kept verbatim beside this file.

Vendored at `cli/cli` commit `151cd6f54c6a4f81944b4dc71f6379ebea554c8e` (2026-12-06), the last one
to touch `skills/gh`. `SKILL.md` holds the core rules and a table that points at the files under
`references/`, which the agent reads on demand, one feature at a time.

**The skill assumes `gh` is on `$PATH` and authenticated.** It documents how to drive the binary,
not how to obtain it — `brew install gh && gh auth login`. Without the binary the skill is a page of
commands that all fail the same way.

**Why it is in the repository rather than left to each contributor's global install.**
The same reason as [`asd-ste100`](../asd-ste100/VENDORED.md): the skills under
[`.agents/skills/`](..) drive `gh` constantly — `/open-pr`, `/new-issue`,
`/start-issue`, `/next-issue`, `/security-triage` — and a skill present on one machine only makes
those instructions silently weaker for everybody else, with nothing reporting the difference.

**It is upstream's half of the story, not the whole of it.** This file covers generic `gh`
mechanics: `--json`/`--jq`, pagination limits, `-R`, search versus list, when to drop to `gh api`.
The scars specific to this repository — stale `mergeable_state`, secondary rate limits, the
`--label` / `--add-label` split — stay in [AGENTS.md § Automating GitHub with `gh`](../../../AGENTS.md#automating-github-with-gh).
Do not move repository-specific findings into this directory; the next update would erase them.

**Updating** — re-fetch every file at the newest commit and record that commit above. Nothing
here is locally modified except this file, so the diff is upstream's alone. `references/` is
emptied first and listed from upstream, so a file upstream adds or drops follows on its own:

```bash
c=$(gh api 'repos/cli/cli/commits?path=skills/gh&sha=trunk&per_page=1' --jq '.[0].sha')
d=.agents/skills/gh
raw=https://raw.githubusercontent.com/cli/cli/$c
curl -fsSL -o $d/SKILL.md $raw/skills/gh/SKILL.md
curl -fsSL -o $d/LICENSE $raw/LICENSE
rm -rf $d/references && mkdir $d/references
for f in $(gh api "repos/cli/cli/contents/skills/gh/references?ref=$c" --jq '.[].name'); do
  curl -fsSL -o $d/references/$f $raw/skills/gh/references/$f
done
echo $c
```

Read `gh api "repos/cli/cli/contents/skills/gh?ref=$c"` too: a new directory beside `references/`
needs a line in the loop above.

`.agents/skills/` is read directly by Codex, Copilot, Cursor, Gemini CLI and Junie, and by Claude
Code through the `.claude/skills` directory symlink, so there is no second copy to keep in step.

The skill is excluded from `scripts/format-markdown.sh` and from `scripts/skill-parity.sh`'s
`AGENTS.md` list for the same reason as `asd-ste100`: formatting it would fork the copy, and it
is a directory skill invoked by name rather than a command anybody types.
