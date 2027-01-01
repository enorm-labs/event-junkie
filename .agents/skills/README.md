# Project skills

One directory per skill, its `SKILL.md` the only copy. Every agent loads each skill's `name` and `description` itself; this list is the one a person
reads. A new skill is a directory with that frontmatter, plus a bullet here. The ones that act on a lot carry `disable-model-invocation: true`, so only a
typed command starts them. [AGENTS.md § Project skills](../../AGENTS.md#project-skills) has the layout.

- `/add-venue <name> [<url>]…` — a venue we do not import, to a row with a programme link: scope check, facts the operator confirms, a seed block, an `## After deploy` seed step
- `/artist-cleanup [<env>] [--kind promoters]` — the stored artists (or promoters) whose name is not an act's, judged into DROP, RENAME, SPLIT, MERGE or KEEP; fixed as a parser change plus a migration, never an admin delete
- `/admin-review [<env>] [--only <page>]` — the admin app's five review pages (worklist, suggested fixes, Instagram drafts, artists, venues): a numbered verdict per item, applied only on the operator's word; `/daily-check` runs it
- `/afk [<issue>…]` — while the user is away: the named issues, or every `afk-ok` one, to draft PRs, with decisions in each PR and a handover in `temp/`; `/afk merge` then guides the merges one PR at a time
- `/code-review` — review the current diff
- `/codebase-audit` — whole-repo review: size, duplication, conventions, simplification
- `/commit-message` — a commit message from the staged changes
- `/compact-comments` — classify each comment block DELETE → RENAME → EXTRACT → RELOCATE → KEEP, apply in that order, measure the drop
- `/daily-check [--no-auto]` — the start of the day: failed runs, bot issues, unread reports, security, logs, traffic, search, `/admin-review`; merges the ready bot PRs, drafts the rest; then acts on every verdict but `UNSURE`, with an undo file, unless `--no-auto`
- `/data-quality-audit [<env>]` — read-only audit of the whole `events` database, production by default; leaves the names to `/artist-cleanup`
- `/enrich [--count N] [--venues]` — websites, Instagram links and descriptions for the promoters with the most upcoming events, from their own sites, into `docs/promoters/REVIEWED.tsv` and one PR; 35 rows a run, the size one review takes
- `/event-gaps [--no-browser]` — what Berlin's listing sites recommend, against the events we hold: the highlights, the gaps by cause and the week's topics; `/daily-check` names it about twice a week
- `/feature-ideas` — features the product and the backlog lack, each checked against the code, all issues and the privacy rules; proposes, files nothing
- `/fix-events [<url> ["<note>"]…]` — events the operator saw wrong on the site, or with no argument the "Report a problem" queue (#4399), each to a verdict: a parser fix with a test in one PR, a scope rule, an accepted limitation, or a numbered hand fix applied only on the operator's word
- `/genre-cleanup [<env>]` — the stored genre tags that are not genres or are one genre spelled twice, judged into DROP, FOLD, FAMILY or KEEP; fixed as a normalizer change plus a migration, never a hand delete; then the Wikidata genres the map lacks
- `/git-cleanup` — worktrees and local branches sorted into safe, ask first and keep by PR state and `git cherry`; removes only what the operator confirms
- `/ide-inspections` — IntelliJ's inspections over the backend through its MCP server, filtered by what is noise here; applies the real findings in one PR
- `/importer-smoke` — seed, import, inspect the rows and check for regressions, for one importer
- `/lineup <file or post URL> [<event>] [<env>]` — a line-up or running order from a flyer screenshot, a text file or a venue's or promoter's Instagram post, onto the event: acts matched or created, floors, the lineup, set times and the acts' own links; a numbered proposal, written only on the operator's word
- `/log-check` — both clusters' logs, Kubernetes events and alerts for the last day, sorted into noise, known, explained and new; drafts issues, files none
- `/maintain [--dry-run] [--auto]` — the maintenance loop in one command: reads the state, names the next of `/daily-check`, filing, `/afk`, `/afk merge`, a cut, `/post-release`, the weekly `/artist-cleanup`, the monthly `/genre-cleanup` and `/data-quality-audit`, and runs the safe ones; `--auto` runs every step that needs no person, one after another
- `/instagram-post [week|fresh|weekend|gems|<big date>]` — an Instagram post from the operator's picks to slides and a caption; `/daily-check` names the day's post; publishes only on the operator's word
- `/k3d-rehearsal` — the chart and all three images on a local k3d cluster, end to end, then torn down
- `/improve-test-coverage` — find and fill coverage gaps
- `/memory-cleanup [<name>…]` — Claude Code's auto-memory for this repository sorted into delete, promote, merge, update and keep by the repo, GitHub and the dates it names; changes only what the operator confirms
- `/merge-prs [<pr>…]` — every open PR, drafts included, that is green and not held: review, fix what a reviewer would send back, mark ready, merge in an order that keeps `main` green
- `/milestone-plan` — a milestone from a list of open issues to an ordered plan
- `/musicbrainz-review [<env>]` — the AMBIGUOUS MusicBrainz matches of the next two weeks' artists, judged from the billing into a file of proposals; writes only on the operator's word. `/admin-review` runs it daily
- `/new-issue` — file an issue: duplicate check, the right form, labels, milestone, board fields
- `/next-importer` — one venue from 🔨 Ready in `docs/EVENT_DATA_SOURCES.md` to an open PR; repeat, or run under `/loop`
- `/next-issue` — what to work on next, and why
- `/open-pr` — branch, commit (Conventional Commits), push, open a PR
- `/owasp-top-10` — OWASP Top 10:2025 against the deployed tree, one line per category; `agent-owasp.yml` runs it weekly
- `/plausibility-check` — the next days' events on the public site against the venues' pages; `agent-plausibility.yml` runs it nightly
- `/post-release` — after a deployment, the checks, forced imports, scripts and admin writes merged pull requests left under `## After deploy` (label `after-deploy`)
- `/refine-issues [<milestone> | <issue>…]` — with the user present, one issue at a time: correct what is stale, ask the one question that keeps it from `afk-ok`, write the answer into the body, add the label
- `/reboot-nodes [staging|production|all]` — clear `ej-reboot-pending` and `ej-service-restart-pending`: what waits on each node, one command the operator runs to reboot them in order, then proof the alerts stop
- `/refactor` — change the shape of the code, not what it does; the acting counterpart to `/codebase-audit`
- `/release-highlights` — the visitor-facing summary that opens a release's notes; `cut-release.yml` runs it before every cut
- `/start-issue <n>` — claim an issue, move the board, cut the branch, read its dependencies, plan
- `/scaffold-importer` — a new venue importer end to end
- `/security-report` — read-only: Dependency-Check findings, Dependabot alerts and `npm audit`, reconciled and triaged
- `/security-triage` — work the Security tab to zero: fix, file or dismiss; the mutating counterpart to `/security-report`
- `/seo-check [--days N] [--per-kind N]` — what Google Search shows of the site, from the Search Console API: clicks and impressions per week, the top queries and pages, the sitemap status, and the index state of a daily sample of detail pages, which ADR-014's server-rendering trigger needs; `/daily-check` runs it
- `/setup-machine` — a new Mac to a working checkout: `scripts/setup-mac.sh` and the `Brewfile`, contributor or operator tier; hands over every step that installs, prompts or needs `sudo`
- `/squash-commit-message` — a squash commit message for the current branch
- `/traffic [production|staging] [--hours N]` — sessions and page loads per day for the 14 days kept, less the crawlers that run the SPA; finds a new one by its night-time sessions; adds the account counts and the aggregate counters (top events, feature use, shop clicks); `/daily-check` runs it
- `/temp-cleanup [--days N]` — the main checkout's `temp/` sorted into safe, ask first and keep by kind, age and the state of its issue or PR; deletes only what the operator confirms
- `/ui-check` — every public page at four widths, both locales and both themes, probed against the design rules; drafts issues, files none
- `/update-dependencies` — bump backend and frontend dependencies safely
- `/update-docs` — find documentation that stopped being true; correct, delete or leave it, with the proving check
- `/verify` — the full pre-PR sequence; the prompt is the check list, and it runs every gate the diff touches
- `/worklist [production|staging] [--issue <key>] [--source <slug>]` — the admin data-quality worklist, one verdict per issue and venue: issue drafts, numbered hand fixes, and a parser-fix draft when hand fixes recur; applies only the numbers the operator names
- `/wrap-up` — before a session closes: what the conversation promised, what still runs, what git and GitHub hold; proposes, changes nothing
- `/write-adr` — the record of a decision already made; claims the next ADR number by writing the file

`scripts/skill-parity.sh` fails when this list and the skill directories disagree, when a `SKILL.md` lacks its `name` or `description`, when
a `SKILL.md` holds a `$` followed by a digit, or when the `.claude/skills` symlink is missing; it greps for the bullet shape above. Claude Code puts a
skill's arguments in for `$0`, `$1` … before the agent reads the body, so a shell function names its arguments (`local query=${@:1:1}`) and an awk
field is written `$(4)` (#7433). `asd-ste100` and `gh` are vendored and not listed.
