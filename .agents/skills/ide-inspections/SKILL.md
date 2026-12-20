---
name: ide-inspections
description: "IntelliJ's inspections over the backend through its MCP server, filtered by what is noise here; applies the real findings in one PR"
disable-model-invocation: true
---

# IDE inspections

Run IntelliJ's inspections over the Kotlin of `events-core`, `events-bff` and `events-importer`, keep the findings that are real, apply them, and open one
pull request. It is the acting step for one kind of finding; [`/codebase-audit`](../codebase-audit/SKILL.md) is the wider review and changes nothing.

**This command mutates.** Invoking it is the permission to edit code and open a pull request. Do not start it on your own initiative.

## The short version

1. A worktree of its own, then the operator opens it in IntelliJ as a **new project window** and waits for indexing.
2. `lint_files` in batches of 60, through subagents. Keep only what [Apply](#apply) names; drop what [Skip](#skip) names.
3. Apply by script, then `./gradlew ktlintFormat`, then [`/verify`](../verify/SKILL.md), then [`/open-pr`](../open-pr/SKILL.md).

On 2026-12-20 a run over 2,339 files kept about 100 fixes from roughly 4,500 raw findings and took about 1.5 hours. Most of the yield was KDoc links that
broke when classes moved package (#7051).

## What the MCP server can and cannot do

- **No project-wide Inspect Code and no Code Cleanup.** `execute_tool inspect_code` and `execute_tool code_cleanup` answer "not found". `lint_files` on a
  list of files is the inspection, and it only reports.
- **It reaches only a project IntelliJ has open.** Pass the worktree as `projectPath`. A worktree that is not open in a window answers with nothing to analyse.
  An agent cannot open the window: ask the operator, and wait.
- **Never `reformat_file`.** IntelliJ's style is not ktlint's: it sets an 8-space continuation indent, and once added a self-import that does not compile.
  `./gradlew ktlintFormat` is the only formatter.
- **A machine without IntelliJ cannot run this skill**: a runner, a cloud session, or an agent other than Claude Code with the IDE plugin. Say so and stop.

## Steps

1. **Worktree.** `git worktree add ../event-junkie-ide-inspections -b chore/ide-inspections origin/main`. Ask the operator to open that directory in
   IntelliJ, **File → Open → New Window**, and to say when indexing is done.
2. **Files.** `git ls-files '<module>/src/*.kt'` per module. A module under about 400 files is linted inline. Above that, split the list into parts of about
   640 and give each part to a subagent with the [Skip](#skip) list. The subagent reports one line per kept finding: `path:line | inspection | line text | fix`.
   Raw `lint_files` output for 600 files is too large for the main session.
3. **Check before applying.** Grep every "never used" across all modules, main and test. Check that every KDoc link target exists at the package named.
4. **Apply** with a scratchpad script that replaces exact text and asserts that each old text occurs the expected number of times. No hand edits one by one.
5. **Format and gate.** `./gradlew ktlintFormat`, then `/verify`. Expect detekt's `MaxLineLength` on KDoc lines that gained a package name: wrap them. An
   import used only in a dropped type argument becomes `UnusedImport`: delete it.
6. **Open the PR** with `/open-pr`. Its description lists the categories applied, the categories skipped, and any finding left open because the right fix
   is not clear.

## Apply

| Finding                                              | The fix                                                                      |
| ---------------------------------------------------- | ---------------------------------------------------------------------------- |
| Unresolved KDoc link to a class that moved           | `[Name][de.norm.events.<package>.Name]`                                      |
| Unresolved KDoc link to a test class                 | Backticks: main code cannot see the test source set                          |
| KDoc link to a parameter, or to sample text          | Backticks, for example `` `[ausverkauft]` ``                                 |
| "Never used", and `git grep` agrees                  | Delete it                                                                    |
| A duplicate key in `mapOf`/`setOf`                   | Delete the second entry                                                      |
| `KotlinConstantConditions`                           | Remove the redundant check; the importer tests prove the result is unchanged |
| `MayBeConstant`                                      | `const val`; the build says when it cannot be one                            |
| `RemoveRedundantQualifierName`, upper bounds         | Apply                                                                        |
| `SimplifiableCallChain` for `map{}.min()`            | `minOf {}` / `maxOf {}`                                                      |
| `FoldInitializerAndIfToElvis`, `listOfNotNull`, `+=` | Apply                                                                        |

## Skip

These are noise in this repository. Each one was checked once; do not re-litigate them on a run.

- `DestructingShortFormNameMismatch`, `CustomComponentDestructuringMigration`: the `[a, b] ->` form fails the build, because ktlint cannot parse it.
- `CanConvertToMultiDollarString`: the operator keeps `@Value("\${…}")` (decided 2026-12-20).
- `DestructuringDeclaration`: positional destructuring of a data class breaks silently when its fields are reordered.
- "Never used" on a `*Module` class (Spring Modulith markers), on `@ExceptionHandler`, `@DynamicPropertySource`, `@Scheduled` and `@Bean` methods, and on an
  enum entry read through `valueOf`.
- `RemoveExplicitTypeArguments` on `runBlocking<Unit>`: the argument makes a test method return `Unit`.
- `NonAsciiCharacters`: test names carry German venue terms on purpose.
- `CanUnescapeDollarLiteral`: an escaped `$` marks a literal dollar sign.
- `SameParameterValue` in tests, `HttpUrlsUsage`, `ForEachParameterNotUsed`, `ConvertCallChainIntoSequence`, `ConvertLongToDuration`.
- `RegExp*` simplifications in the scrapers: cosmetic, and a regex change belongs in a parser PR with its fixture test.
- The ERROR "Unknown character category" on `\p{IsExtended_Pictographic}`: JDK 25 compiles it.

## The frontend

Do not include the frontend or the admin app in a run. On 2026-12-20, `lint_files` over the 449 files of `events-frontend/src` gave one real
finding: relative imports in `src/router/index.ts`, now `@/` like the rest. The same day, the 169 files of `events-admin/src` gave none. oxlint, eslint,
knip and `vue-tsc` already catch what IntelliJ would.

- Without `node_modules` in the worktree, IntelliJ reports no TypeScript type errors and does not say so. `npm run type-check` covers them.
- `src/lib/seo.ts` imports with `../` on purpose: Node scripts load it outside Vite (`vite.config.ts` says why).
- The noise there: `HtmlUnknownAttribute` on Vue bindings in a test's string template, `HtmlRequiredAltAttribute` and `HtmlUnknownTarget` on the XSS
  payloads in the tests, `PointlessBooleanExpressionJS` on `matches === true` after optional chaining, `XmlUnusedNamespaceDeclaration` on the sitemap's
  `xmlns:xhtml`, `JSIgnoredPromiseFromCall`, `RegExpRedundantEscape` on `\}`, and `RegExpSuspiciousBackref` on a backreference in a lookahead.
- The admin app adds `NonAsciiCharacters` on its transliteration map, and `HtmlUnknownAttribute` on a test name that contains `<venueSlug>`.

## detekt-rules and the build scripts

Leave them out too. On 2026-12-20 the Kotlin of `detekt-rules` and every `*.gradle.kts` gave two tasks without a `description` and nothing else worth
a change. The noise there: `AvoidApplyPluginMethod` on `apply(plugin = …)` inside `subprojects {}`, which has no `plugins {}` form, and
`UnstableApiUsage` on `repositories {}` in `settings.gradle.kts`.

`VulnerableLibrariesLocal` on a build script names a vulnerable transitive dependency. It is not a cleanup finding: take it to
[`/security-report`](../security-report/SKILL.md).
