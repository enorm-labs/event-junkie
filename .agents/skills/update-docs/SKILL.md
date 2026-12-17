---
name: update-docs
disable-model-invocation: true
description: "Find documentation that stopped being true; correct, delete or leave it, with the proving check"
---

# Update Docs

Find documentation that has stopped being true and fix it — by correcting it, deleting it, or leaving it alone with a reason. The counterpart to
[`/update-dependencies`](../update-dependencies/SKILL.md) for prose: that one starts from "what is out of date" in `gradle.properties`, this one starts from the
same question asked of `docs/`.

## Important

- **This command mutates.** Invoking it **is** the permission to edit documents and open a pull request.
- **Staleness is a claim that can be checked, not a feeling about tone.** Every edit here answers "this sentence says X, and X is no longer true" with the
  command that proves it. A paragraph you would have written differently is not stale.
- **This is the workload [#387](https://github.com/enorm-labs/event-junkie/issues/387) warns about, in its own words:** an agent that "tidies" prose "can quietly
  delete the reasoning while leaving the sentence, which is the single worst failure mode available here." A wrong answer is a plausible-looking paragraph that
  nobody notices for months, which is why detection comes first and rewriting comes last.
- **Modality is content.** [documentation.instructions.md](../../../.github/instructions/documentation.instructions.md) is binding: _may have failed_ never becomes _failed_,
  _is likely to_ never becomes _will_. The same holds for a scope qualifier, a safety condition or a number. A shorter sentence that upgrades a hedge is a
  different claim, not a simplification.
- **Shorter is not the goal.** Stop when a sentence is unambiguous, not when it is shortest. There is no word-count target here on purpose.

## Usage

```
/update-docs                # every document in § What is swept — the default
/update-docs <path>         # one file or directory
/update-docs --report       # detect and report, change nothing
```

### What is swept

With no path, the sweep reads `docs/` and the documents outside it that describe the system:

- `README.md`, `CONTRIBUTING.md` and `SECURITY.md`
- the module and directory READMEs: `events-*/README.md`, `infra/README.md`, `deploy/**/README.md`, `perf/README.md` and `scripts/README.md`

It does not read these, even when a path names them:

- **The instructions to agents**: every `AGENTS.md`, `.github/instructions/`, `.claude/rules/`, `.agents/skills/` and `.github/copilot-instructions.md`.
  An unattended run that edits its own instructions changes what the next run does, and nobody sees it happen.
- **The site copy**: the `*.md` files under `events-frontend/src/views/`. They hold a voice, and the legal pages change only with LEGAL.md.
- **Generated and vendored files**: a file whose header says it is generated, and every `VENDORED.md`.

## What "stale" means here, in the order worth checking

Each row is mechanical. Start at the top: the findings get less certain as you go down, and rows 5 to 7 are where judgement is required.

| #   | Staleness                                                              | How to prove it                                                                    |
| --- | ---------------------------------------------------------------------- | ---------------------------------------------------------------------------------- |
| 1   | **A path that no longer exists**                                       | The document names a file, directory, function or flag. Resolve every one of them. |
| 2   | **A command that fails**                                               | Run it, where running it is safe and reaches nothing outside this repository.      |
| 3   | **A number with a source of truth elsewhere**                          | Compare against the source. This repository has several such pairs, listed below.  |
| 4   | **A closed issue described as open**, or an open one described as done | `gh issue view <n> --json state`                                                   |
| 5   | **An intermediate state that shipped**                                 | "will be", "planned", "once X lands" — where X has landed. git log is the check.   |
| 6   | **A statement a later ADR contradicts**                                | Read the ADR. The ADR wins, and see the ADR rule below.                            |
| 7   | **A list that should name every entry, and misses a new one**          | List the entries from the source of truth, then diff. The lists are named below.   |

Rows 1 to 6 ask whether what a document says is still true. Row 7 asks the reverse: whether what exists is in the document. A row-1 sweep cannot
find a missing entry, because there is no sentence to resolve. The outbound box in `PLATFORM_SETUP.md` §1.1 missed the application's data sources
for months, and every nightly run read it as clean.

**A count with no parity script is not corrected to the new number.** AGENTS.md forbids writing how many of something the repository holds. Rewrite the
sentence so it names the items, links the place that lists them, or says "every". Change nothing else in the sentence. A count stays only when a parity
script checks it, or when it is a dated measurement.

### Start from what changed

Drift starts in a change that missed its document. Before the full sweep, find what changed since the previous run, and check those documents first:

1. List the changed paths: `git log --name-only --format= <previous-sha>..HEAD | sort -u`. With no previous commit, use `--since='2 days ago'`.
2. For each changed path, find the documents that name it, or name its class, script, workflow or chart key: `git grep -l -- '<name>' -- docs '*.md'`.
3. Read those passages against the change, before anything else. Report which commit each finding comes from.

### The lists that must name every entry

Each list below claims to be complete. Check each one against its source of truth, in both directions:

- **Outbound connections.** The source is the egress rules in `deploy/charts/event-junkie/templates/networkpolicy.yaml`, and the `base-url` and
  `*-base-url` keys in each `application.yaml`. Three documents list them: the _Outbound connections_ table in `docs/security/THREAT_MODEL.md` §1, the
  outbound boxes in `docs/ops/PLATFORM_SETUP.md` §1.1, and the _B_ boundaries of THREAT_MODEL.md §2. A host in the source and not in a document is a
  finding.
- **Processors and sources.** Each outbound service that receives personal data on our behalf is a processor in `docs/LEGAL.md` §7.3a. Each service
  that only gives us data is named as a source in §7. A new outbound service in neither place is a finding. **Report it, never apply it.** A processor
  is a legal decision, and the privacy notice changes with it.
- **Hand-made Secrets.** The source is every `existingSecret` in `deploy/charts/event-junkie/values.yaml` and both `deploy/clusters/*/helm-release.yaml`.
  The document is `docs/ops/SECRETS.md`. `secrets-parity.sh` checks the document against itself, not against the chart.
- **Components.** The source is every module `settings.gradle.kts` includes, and every top-level directory with a `package.json`. The document is the _Architecture_ table in `README.md`, and _Project Overview_ in AGENTS.md is reported, never edited.
- **Trust boundaries.** A new outbound client, a new inbound route group or a new Secret is a new boundary or a change to one. Check that a _B_ row in
  THREAT_MODEL.md covers it.

### The duplication pairs this repository keeps deliberately

Each is documented as "these must move together", so each is a place where drift is a real defect rather than a style preference. Check them explicitly:

- **`docs/CREDENTIALS.md` §2 ↔ the `CREDENTIALS` table in `credential-expiry-reminder.yml`** — the expiry dates.
- **A CI tool pin set in more than one workflow** — `HELM_VERSION`, `HELM_UNITTEST_VERSION`, `SHELLCHECK_VERSION`, `FLUX_VERSION`, `TRIVY_VERSION` and any
  other. List the files each one is in rather than trusting a list here: `grep -rn '_VERSION:' .github/workflows/ | grep -vE 'VERSION: \$\{\{'`.
- **The required-check list in [ci-cd.instructions.md](../../../.github/instructions/ci-cd.instructions.md) ↔ the `main` ruleset** — `gh api repos/:owner/:repo/rulesets`.
- **The pairs a parity script checks** — run the script rather than reading. For documentation: `skill-parity.sh` (the skills list in `.agents/skills/README.md`),
  `rules-parity.sh`, `sources-parity.sh` (EVENT_DATA_SOURCES.md's counts), `secrets-parity.sh` (SECRETS.md), `collector-parity.sh` (a log field name),
  `features-parity.sh` (PRODUCT_OVERVIEW.md § Surfaces), `scope-parity.sh`, `index-parity.sh` (`scripts/README.md`) and `dashboard-parity.sh check` (LINKS.md
  and the operations page). [scripts/README.md](../../../scripts/README.md) lists every one; a bare `dashboard-parity.sh` regenerates rather than checks.

Where a script already checks a pair, run the script. A check that exists and was not run is the reason the pair drifted.

## What must not be touched

- **`docs/adr/` is a record of decisions, not a description of the system.** An ADR describing something that is no longer true is not stale — it is a decision
  that was later changed, and the fix is a **Status** line, never a rewrite of the argument. `## Status` carries `**Accepted (date) — what was decided**`; a
  superseded one says so and names the ADR that replaced it. Rewriting the body destroys the only record of why the old choice was made.
- **`docs/BRANDING.md` and `docs/LOGO_IDEAS.md`** — voice-carrying copy, exempt by name in
  [documentation.instructions.md](../../../.github/instructions/documentation.instructions.md). They argue a case and hold a tone, which is what the standard says it is not
  for.
- **`docs/data-quality/ACCEPTED_LIMITATIONS.md`** — generated from `AcceptedLimitations.kt` by its test. Its header says so. An edit here is overwritten by the
  next run, and the real change is in the Kotlin.
- **A hedge, a qualifier, a safety condition or a number**, unless the change is the finding itself.
- **A long sentence that is long because the subject is.** `scripts/ste-lint.sh` measures sentence length and its baseline moves down on its own schedule. That
  is a separate sweep, and folding it into this one is how a currency fix becomes an unreviewable rewrite.

## Steps

1. **Detect first, and write the list down before editing anything.** First § Start from what changed, then the seven rows above, in order. This step is the whole
   value of the command, and it is the one an author skips.
2. **Classify each finding**: `CORRECT` (the fact changed, the sentence must follow) · `DELETE` (the thing it documents is gone) · `LEAVE` (still true, or true
   and merely ugly). Deletion is a real answer — a section describing a removed feature is not improved by rewording.
3. **Fix one document at a time, and say per document in the PR body what changed and why.** The branch lands as one commit (AGENTS.md
   § Agent Instructions), so the PR body is what lets a reviewer check each document.
4. **Simplify only what you already touched, and only if it stays as strong.** This is the last step and the optional one. Invoke the `asd-ste100` skill on a
   sentence that has to stay: ≤25 words, active voice, simple tenses, no semicolons, no phrasal verbs. Then read it against the original and confirm no hedge,
   qualifier or number moved.
5. **Verify.** `scripts/format-markdown.sh check`, `scripts/ste-lint.sh check`, and `scripts/rules-parity.sh` plus `scripts/skill-parity.sh` when the change
   touches the rules or skills lists. A `.md`-only change does not need the backend gate.
6. **Ship** by [`.agents/skills/open-pr/SKILL.md`](../open-pr/SKILL.md), read and followed.

## Running unattended

[`agent-docs.yml`](../../../.github/workflows/agent-docs.yml) invokes this prompt as `/update-docs --unattended`. #387 is explicit that this workload comes last and starts
narrow: _"start with detecting staleness and reporting it, before letting anything rewrite prose."_ That is what the fence encodes.

- **You have no subagent tool, and you work serially (#2102).** Check one `docs/` subtree, then the next, in this one turn. Do not plan work for helpers.
- **Rows 1 to 4 only.** A path that does not resolve, a command that fails, a number that disagrees with its named source of truth, an issue whose state is
  wrong. Each is provable in one command and checkable by a reviewer in one glance.
- **Start from what changed.** The workflow writes the commit the previous successful run read to `build/agent-docs/previous-sha`. Use it in
  § Start from what changed. The checkout has the full history.
- **Row 7 is reported, never applied.** Report the missing entry, the command that lists the source, and the proposed row or box. An added entry is new
  prose, and in LEGAL.md it is a legal statement.
- **Rows 5 and 6 are reported, never applied.** "This shipped" and "a later ADR contradicts this" both need a judgement about what the author meant. Report the
  sentence, the evidence and the proposed wording, and let a human write it.
- **Step 4 does not run at all.** No simplification, no rewrite for length, no `asd-ste100` pass. The unattended run corrects facts and nothing else. A prose
  improvement nobody watched being made is indistinguishable from a prose regression.
- **Never delete a paragraph.** `DELETE` is reported unattended, not applied — deleting the record of why something exists is the failure mode #387 names, and
  it is invisible once merged.
- **`--dry-run`** on top of it opens no pull request and writes the report to the job summary. Use it first, and after any change to this section.

**Your final message is the report, and there is no second turn.** The run ends the moment you stop calling tools, so a closing line like _"I'll compile the
report once the checks finish"_ ends it with that sentence as the whole deliverable — and the job fails its stub check, with the work lost. There is nobody to hand off to and
nothing to wait for: no reviewer reads the transcript, no follow-up prompt arrives, and any work you plan but do not do in this turn is simply lost. Finish the
work, then write the Output section below as your last message.

**Every count in the report carries the command that produced it, zeros and non-zeros alike** — a `git grep -c`, a script's summary line,
a test name — so a reviewer or the next run can re-run it and get the same number. A number not produced by a command is a guess, and a
human acts on the guesses in a section headed _reported for a human_.

## Output

Lead with what stopped being true, not with a file list:

```
CORRECT   4   two dead paths, one renamed script, one closed issue called open
DELETE    1   a section describing the removed dev-seed profile
LEAVE     3   true, and long because the subject is
──────────────
5 documents changed, 0 arguments rewritten

pairs checked   <n> of <n> in step, each parity script with its result
ste-lint        at or below baseline, unchanged
```

Then, in order of what a reviewer needs:

- **Every new finding not acted on, with the reason.** Out of scope, needs a judgement, reported for a human. This is the half that makes the report
  trustworthy — a sweep that quietly fixed the four easy findings and said nothing about the two real ones reads exactly like a clean tree.
- **The findings carried over, one line each.** Unattended, the workflow puts the previous run's report at `build/agent-docs/previous-report.md`. A finding
  that report already made, and that is still true, is not written out again. List it as one line: the file, the line and "still open since <date>". Say
  in the line if it changed. A report that repeats the same paragraphs every night is a report nobody reads.
- **Any sentence whose wording changed**, quoted before and after, with the fact that forced it. If a change cannot be paired with a changed fact, it should not
  have shipped.
