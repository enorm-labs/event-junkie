---
name: refactor
description: "Change the shape of the code, not what it does; the acting counterpart to `/codebase-audit`"
---

# Refactor

Change the shape of the code without changing what it does. The **acting** counterpart to [`/codebase-audit`](../codebase-audit/SKILL.md), which measures the same
ground and never mutates — the same pairing as [`/security-report`](../security-report/SKILL.md) and [`/security-triage`](../security-triage/SKILL.md). Use the audit
to find out where the weight is; use this one to move it.

## Important

- **This command mutates.** Invoking it **is** the permission to edit code and open a pull request, the way [`/open-pr`](../open-pr/SKILL.md) is the permission to
  commit and push. Do not invoke it on your own initiative.
- **Behaviour-preserving is the whole contract, and the test suite is the only proof of it.** A refactor that changes one assertion is not a refactor, it is a
  behaviour change wearing the word. If a test has to move, say so in the report and treat it as a finding rather than as housekeeping.
- **Never mix a refactor with a fix.** A pull request that reshapes a class _and_ corrects it gives a reviewer no way to tell which edit caused which diff, and
  no way to revert half of it. Ship the refactor, then the fix, in that order.
- **The safety net is real but not uniform.** Backend coverage is high and the fixture suite is genuinely load-bearing; `infra/` and `deploy/` have syntax gates
  and no correctness ones (see [ci-cd.instructions.md](../../../.github/instructions/ci-cd.instructions.md)). Refactor confidently where tests watch, and barely at all where
  they do not.

## Usage

```
/refactor                     # findings from the current diff — the default
/refactor <path>              # one file, package or directory
/refactor --audit             # run /codebase-audit first, then act on its top findings
```

## Where the targets come from

Do not invent findings. Every change here starts from something that was already measured:

```bash
./gradlew detekt --console=plain -q                    # complexity, long methods, naming
./gradlew detektMain detektTest                        # the type-resolved rules, which CI runs beside detekt (#407)
./gradlew koverLog                                     # coverage per module, the before number
find . -name '*.kt' -not -path '*/build/*' | xargs wc -l | sort -rn | head -30
scripts/duplication.sh report --top 20                 # copied code by file pair; `npm ci` in tools/jscpd first
```

`/codebase-audit` already turns those numbers into a ranked list, and its rubric is the one to use. **Size is a smell, not a verdict** — a long file holding one
cohesive responsibility is finished, and splitting it produces churn and a worse name.

## What is in scope

| Change                      | In scope because                                                                  |
| --------------------------- | --------------------------------------------------------------------------------- |
| **Rename**                  | A better name deletes a comment, and a name cannot go stale                       |
| **Extract function**        | The extracted name carries what an inline comment was saying                      |
| **Extract / split class**   | A file holding two responsibilities, each with its own reason to change           |
| **Deduplicate**             | The same logic in three scrapers, where one shared helper already has a home      |
| **Delete dead code**        | Unreferenced, and git holds it                                                    |
| **Inline a needless hop**   | A one-line wrapper that only forwards, named no better than the thing it forwards |
| **Narrow a public surface** | `internal` or `private` where nothing outside the module calls it                 |

`scripts/duplication.sh` finds exact copies only: a copy with renamed variables is not on its list. Before a deduplication, grep for the constant or string the
copies share. A scan reports pairs, and the map panel it reported twice had a third copy (#4275).

**"Unreferenced" counts what the compiler cannot see.** A script can match a declaration's text: `csp-parity.sh` read `export const CSP_DIRECTIVES` with a
regex. A `.md` view can import an export (`KOFI_URL`). Before you delete or narrow a name, `git grep` it across the whole tree, scripts and Markdown included.
Code that only tests call is dead too: delete it with its tests once the live path's own tests cover the same cases.

A shared helper moves every caller's module onto the helper's module. Run `git grep allowedDependencies` first: a module that declares `[]` fails
`ModularityTests`, and widening it is a decision for the PR body, not a side effect (#5422).

## What is not in scope, and why each one bites

- **Anything that changes an API shape.** A BFF response field, a database column, a public function signature another module calls. Those are features or
  migrations and belong to an issue with a plan.
- **Dependency changes.** [`/update-dependencies`](../update-dependencies/SKILL.md) owns them, and a bump inside a refactor makes the refactor unrevertable.
- **Comment volume.** [`/compact-comments`](../compact-comments/SKILL.md) owns that, and it classifies before it edits. Deleting comments while reshaping code is
  how a load-bearing _why_ leaves without anyone reading it.
- **A deliberate, documented decision.** The ADRs and the scrapers' KDoc record why things are the shape they are. Something an ADR decided is not a smell; if
  the ADR is wrong, that is an issue, said out loud and separately.
- **Anything under `infra/` that reaches `user_data`.** `walg_version` and `k3s_version` feed it — editing what feeds `bootstrap.env` changes what the next
  rebuild boots, production included, and makes every plan warn about drift. That is not a refactor whatever the diff looks like.

## The one that costs an afternoon

**A change to shared normalization is never local, and the tests do not tell you so.** Slug generation, genre normalization, artist-name mapping and price
parsing are called by every importer. A rename inside one of them compiles, passes the whole suite, and still changes the rows that land in the database —
because the fixtures assert the parser's output, not the shape of the corpus it runs against.

The check is not a test, it is a re-seed: `/importer-smoke <slug> --full`, then diff the row counts against the previous full run and treat a drop over 20% at
any source as a finding. [`/start-issue`](../start-issue/SKILL.md) asks the same question for the same reason, and it is usually the difference between an hour
and a day.

So: **if the change reaches `SlugGenerator`, `GenreNormalizer`, `ArtistNameMapping` (with `NonArtistNames`, `ArtistNameCleanup`, `ActSplitting`, `SupportLines`), `MoneyExtensions` or anything else every importer calls, the re-seed is
part of the work.** If you cannot run one, the honest move is to stop and say which finding you left, not to ship the edit and hope. A helper's
`*PropertyTest` is the strongest local proof that its behaviour held, and still no substitute: a generator holds only the shapes someone thought of.

A change to their tests alone does not reach them. Moving tests between test files, with no test body edited and no production file in the diff, needs no
re-seed: the JUnit count per class, before and after, proves it (#4279).

## Steps

1. **Take the before numbers.** `./gradlew koverLog` and the detekt finding count. A refactor that quietly drops coverage is one that deleted a tested branch.
2. **One concern per commit.** Rename, then extract, then dedupe — each verifiable on its own. A single commit doing all three is one nobody can review or
   bisect.
3. **Apply, and re-run the suite after each one.** The suite is the proof; running it once at the end tells you something broke and not what.
4. **Read the diff as a reviewer would.** If a hunk cannot be explained as "same behaviour, better shape", it does not belong in this branch.
5. **Verify.** [`/verify`](../verify/SKILL.md) in full — this touches code, so the backend gate, the frontend gate and the comment checks all apply. Coverage must
   not fall. **A green `./gradlew build` can still fail CI.** CI also runs `detektMain` and `detektTest`, which resolve types, and compiles with
   `-PwarningsAsErrors`. A refactor that leaves an unused extension import is the classic case: the compiler and the plain `detekt` task pass it, and
   `detektMain`'s `UnusedImport` fails it. **`ktlintFormat` removes no unused import here**: delete the lines that `UnusedImport` names. Narrowing changes
   formatting too: oxfmt rewraps a line that `export` no longer pushes past the limit, so the frontend gate's `check:format` and `check:knip` are part of the
   proof. For a move or a split, compare the old and new files as multisets of lines, and the JUnit XML test count before and after.
6. **Ship** by [`.agents/skills/open-pr/SKILL.md`](../open-pr/SKILL.md), read and followed, and say in the body what the shape was before.

## Many tests that restate one rule

A rule that every implementation follows, tested once per implementation, becomes one test over all of them. `ImporterContractTest` (#6461) is the example.

1. **Probe first.** A throwaway test builds every implementation and records what each one does. The contract's tables and exceptions are that output, never a
   guess.
2. **Check each exception** against the code and against its own test before you list it.
3. **Break one implementation on purpose** and see the contract fail. A contract that cannot fail tests nothing.
4. **Delete a per-implementation test only when every statement in it is one the contract proves.** A test that checks one thing more stays, or the contract
   grows to check it for all.

## Running unattended

[`agent-refactor.yml`](../../../.github/workflows/agent-refactor.yml) invokes this prompt as `/refactor --unattended` from a runner, where nobody is reading the diff as it is
made. Three of the rules above stop being advice and become hard limits.

- **Nothing that reaches shared normalization.** The re-seed above is the only check that would catch a regression there, it needs a database and a network
  scrape, and the runner has neither. Findings in that code get reported, never applied. A move-only split of their tests does not reach them, but the size
  limit below still applies.
- **One concern per run — one commit, one pull request — and a small one.** Step 2's "one concern per commit" does not license several commits here. A rename, an extraction, a deduplication, a dead-code deletion. Not a class split, not a package move, not a reshaping that
  touches more than a handful of files — a large diff that nobody watched being made is one a reviewer has to re-derive from scratch, and that costs more than
  the finding was worth.
- **The suite is the gate, not the goal.** If `./gradlew build` goes red, revert the change and report it as a finding. Do not fix the test to match the new
  shape: that is exactly how a behaviour change ships as a refactor.
- **The `--audit` report is not part of the change.** It goes into the pull request body and your final message, never into a commit. A committed audit
  fails the required `Check documentation language` check and blocks the refactor it came with (#1826).
- **Report the findings you did not act on**, with the reason — out of scope, needs a re-seed, too large for one unwatched diff. A run that quietly applied the
  two easy findings and said nothing about the six real ones reads exactly like a clean codebase.

`--dry-run` on top of it opens no pull request and writes the whole report to the job summary. That is the mode to use first, and after any change to this
section.

**Your final message is the report, and there is no second turn.** The run ends the moment you stop calling tools, so a closing line like _"I'll compile the
report once the checks finish"_ ends it with that sentence as the whole deliverable — and the job still reports success. There is nobody to hand off to and
nothing to wait for: no reviewer reads the transcript, no follow-up prompt arrives, and any work you plan but do not do in this turn is simply lost. Finish the
work, then write the Output section below as your last message. It has happened four
times, each on a run that handed work to helper agents and ended its turn waiting for them. The workflow leaves out the subagent tool, so do the work
yourself, one part after another (#2102).

**Every count in the report carries the command that produced it.** A bucket line reading `DELETE 0` with nothing behind it is an assertion, and an assertion is
exactly what cannot be checked after the fact. Show the command and its output — a `git grep -c`, a script's summary line, a test name — so a reviewer, or the
next run, can re-run it and get the same number. This is the rule [`/codebase-audit`](../codebase-audit/SKILL.md) already applies: every claim backed by a
concrete file, count or command output.

**A zero needs its evidence, and so does every other number.** "Nothing to do here" is the finding nobody checks and the one that ends the run early. But the
rule is not "prove the zeros" — a run that carried a command for each of its zeros and none for its one non-zero count reported three candidates where the tree
held fifty-seven, and the count with no command behind it was the only one that was wrong. **A number you did not produce with a command is a guess, whatever
its size**, and a guess in a section headed _"reported for a human"_ is the one a human acts on.

Two runs of this prompt minutes apart once disagreed about whether a pattern still existed at all. Both reports were confident, well formatted, and one of them
was wrong. The command output is the only part of a report that cannot be plausible and false at the same time.

## Output

Lead with the shape, not the file list:

```
RENAME     3   parserFor → scraperFor, and the comment it deleted
EXTRACT    2   date-range parsing out of two scrapers, into ScrapingExtensions
DELETE     1   unreferenced ArtistNameMapping.legacyLookup
──────────────
6 changes across 5 files, 0 assertions touched

kover      82.4% → 82.6%
detekt     14 findings → 9
```

Then, in order of what a reviewer needs:

- **What was left, and why.** Anything out of scope, anything needing a re-seed, anything judged too large. This is the half that makes the report trustworthy.
- **Any test that moved**, with the argument for why it was not a behaviour change. If there is no such argument, the change should not have shipped.
- **What `/verify` did**, in full, including the coverage numbers either side.
