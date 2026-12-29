---
name: update-dependencies
description: "Bump backend and frontend dependencies safely: the routine sweep of Gradle, npm, toolchain pins and vendored skills that Dependabot and Renovate leave to judgement, with one report and evidence per count. Use when asked to update dependencies; CVE-driven bumps go to /security-triage."
---

# Update Dependencies

Update the dependencies this project manages to their latest stable versions. Never override a version a Spring Boot or Spring Modulith BOM controls.

## Important

`git --no-pager` on every git command.

**This is the routine sweep, not the security one.** A CVE-driven bump belongs to [`/security-triage`](../security-triage/SKILL.md), which starts from the alert.
The two overlap on the same files, so do one, ship it, then the other.

**A person runs this, from a terminal; nothing schedules it.** Two bots own the mechanical half, and this prompt must not touch what they own — editing a
version they watch produces a second pull request against the same file (ADR-024):

| Owner           | Watches                                                                                                                                                                          |
| --------------- | -------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| **Dependabot**  | `gradle`, `npm`, `github-actions`, `opentofu`, `docker`, `docker-compose`                                                                                                        |
| **Renovate**    | Flux and the charts it installs, images in plain Kubernetes manifests, the CI tool pins in `.github/workflows/`, `.pre-commit-config.yaml`, the Gradle wrapper                   |
| **This prompt** | the judgement the bots cannot make: which major to take, whether a BOM override is obsolete, the toolchain pins and the other pins no bot reads, the whole picture in one report |

Read the CI tool pins without touching them: `grep -rn '_VERSION:' .github/workflows/ | grep -vE 'VERSION: \$\{\{'`. A stale one is a Dependency Dashboard
question.

**A Dependabot `docker-compose` pull request that moves `postgres` fails the backend build** until `POSTGRES_TEST_IMAGE` in
`events-core/src/testFixtures/` moves with it (#4222). Push that one-line edit onto the Dependabot branch; `PostgresTestImageTest` holds the two equal.

**Every count in the report carries the command that produced it, zeros and non-zeros alike** — a `git grep -c`, a script's summary line,
a test name — so a reviewer or the next run can re-run it and get the same number. A number not produced by a command is a guess, and a
human acts on the guesses in a section headed _reported for a human_.

## Step 1: The report

```bash
./gradlew dependencyUpdates          # build/dependencyUpdates/report.txt — read all of it
```

## Step 2: What we manage

- **Every `*.version` property in `gradle.properties`** except `java.version` (the toolchain, below) and the CVE-remediation overrides (below).
  **`settings.gradle.kts` `pluginManagement`** — every plugin there: Kotlin, Spring Boot, dependency-management, Kover, ktlint, `dev.detekt`, versions plugin,
  OWASP, license-report. The ktlint _tool_ version is `version = "…"` in the root `build.gradle.kts` `configure<KtlintExtension>` block.
- **Bumping `dev.detekt` needs no second edit**: `:detekt-rules` follows the plugin (`./gradlew :detekt-rules:detektToolVersion`). A 2.0 alpha can move its API,
  so a bump that fails that module is the rule needing an update, not a bad version.
- **Anything declared without a version string comes from a BOM and is not touched**: `spring-boot-starter-*`, `spring-*`, `kotlin-*`, `kotlinx-coroutines-*`,
  `reactor-kotlin-extensions`, `jackson-module-kotlin`, `flyway-*`, `postgresql` / `r2dbc-postgresql`, `testcontainers`, `junit`.
- **Existing CVE-remediation overrides are the exception**, and they are temporary by design. A property named exactly as the Boot BOM names it
  overrides the BOM in every Boot module. Every other override is a property in the "Pins that are not ordinary project versions" block of
  `gradle.properties`, applied in one of three places: a module's `constraints` block, the root `subprojects` block (`resolutionStrategy` or
  `dependencies.constraints`, for the detekt and test classpaths), or the root `buildscript` block (the plugin classpath, which no BOM reaches). Each
  property's comment names what pulls the old version in, and `scripts/override-check.sh` says whether the override is still needed. Never bump these because a newer
  release exists; **do check on every run whether they are obsolete** (Step 5).

## Step 3: Stable only

Reject any version containing `alpha`, `beta`, `rc`, `cr`, `m1`–`m3`, `dev`, `snapshot`, `eap`, `-M`, `preview` (case-insensitive).

## Step 4: Compatibility, and the release notes

- Spring Boot ↔ Spring Modulith: the [compatibility matrix](https://github.com/spring-projects/spring-modulith#compatibility-matrix). Kotlin ↔ Spring Boot: the
  Boot release notes. **A major bump is flagged for the user with its migration guide, never applied silently.**
- **Read the release notes for every minor and major bump**, and write what applies to this repository under _What the release gives us_: a new API that
  replaces a workaround here, a deprecation that names code we have, a default that changed. [docs/LINKS.md § 11](../../../docs/LINKS.md#11-stack-reference-documentation)
  pairs every framework with its release notes; `context7` answers how the version we have works.

## Step 5: Apply, and prune

Library versions → `gradle.properties`; plugin versions → `settings.gradle.kts`; ktlint → root `build.gradle.kts`.

**Every run re-checks every CVE-remediation override**, and a move of Spring Boot or Spring Modulith makes it urgent, because the BOM may now supply the
fix:

```bash
scripts/override-check.sh      # one line per override, Gradle and npm; exit 1 when one is removable
```

It reads the tree with every override in place, because removing the property fails configuration (`Could not get unknown property`). A `needed`
line names what still asks for less than the pin. When the script cannot run, read the tree by hand:
`./gradlew -q <project>:dependencies --configuration <configuration>`, where a line `<old> -> <pinned>` means the override stays.

A `removable` line: delete the override — kept past its purpose it holds the project _behind_ the BOM invisibly. Otherwise keep it and name the CVE. These are
upper-bound removals, never bumps; raising an override belongs to `/security-triage`.

## Step 6: Verify

`./gradlew clean build detektMain detektTest -PwarningsAsErrors` — `build` runs only the syntax-level `detekt` (#4013). On a failure caused by the bump: fix an import or a minor API change; revert a complex break and flag it.

**Two generated files follow the versions, and CI fails each when it is stale.** Run both once every bump is in, the frontend's included, and commit what they write:

- `scripts/notices-parity.sh` — `events-frontend/src/assets/notices.json` lists every backend and frontend version (`Validate Notices`).
- `scripts/api-schema-parity.sh` and `scripts/api-schema-parity.sh importer`, after the gate wrote each OpenAPI document. A springdoc bump can change the
  document with no code change: 3.3.0 made a Kotlin request field with a default optional, and the admin app's tests needed `!` (#6722). Then the
  app's `npm run type-check`.

## Frontend (`events-frontend/`)

Dependabot watches `npm` weekly, grouped, with `versioning-strategy: increase` — **check the open PRs first**; a `^` or `~` in `package.json` means that setting
was lost, not that a convention changed. This sweep is for taking everything at once and deciding a major deliberately.

1. `npm outdated` — and read [events-frontend/AGENTS.md](../../../events-frontend/AGENTS.md): a stale local Node hides versions whose `engines` it fails.
2. Edit `package.json` by hand to exact pins, stable only (`alpha`, `beta`, `rc`, `next`, `canary`, `dev`, `snapshot`, `preview` rejected). Majors flagged, not
   applied. `oxlint` and `eslint-plugin-oxlint` move together; `vue` and `vue-router` stay compatible.
3. `npm update --save --save-exact`.
4. `npm run build`, then `npm run lint` and `npm run test:unit`. Same failure rule as Step 6.
5. `npm audit`, in `events-frontend/` and in `events-admin/`. Report the count before and after the sweep. A finding the sweep did not remove goes to
   [`/security-triage`](../security-triage/SKILL.md); this prompt does not pin a transitive package for a CVE.
6. The `overrides` blocks of both apps are on the `scripts/override-check.sh` report from Step 5. Delete a `removable` one, then `npm install` and
   step 4 again.

## Toolchains (`.sdkmanrc`, `.nvmrc`)

No bot watches these two files. CI's `setup-java` and `setup-node` and the runtime images take the newest patch of the major by themselves, so only a local
checkout falls behind.

1. **JDK patch.** `.sdkmanrc` pins an exact Temurin build by its SDKMAN identifier. Take a newer one only when SDKMAN can download it. SDKMAN can
   list a build that its download broker answers with 404: on 2026-10-29 that was every identifier with a `+`, such as `25.0.5.0+8-tem`.

    ```sh
    v=$(curl -s 'https://api.foojay.io/disco/v3.0/packages?distribution=temurin&version=<major>&latest=available&package_type=jdk&os=macos&architecture=aarch64&archive_type=tar.gz' | jq -r '.result[0].java_version | sub("\\+.*"; "")')
    ids="$v-tem $(curl -s 'https://api.sdkman.io/2/candidates/java/darwinarm64/versions/all' | tr ',' '\n' | grep -E "^${v}[.+0-9]*-tem$")"
    for id in ${=ids}; do echo "$id $(curl -s -o /dev/null -w '%{http_code}' "https://api.sdkman.io/2/broker/download/java/$id/darwinarm64")"; done
    ```

    Take the first identifier that answers 302: `sdk install java <identifier>`, then the backend gate (Step 6). A patch moves nothing else. When none
    answers 302, keep the pin and name the newer patch in the summary.

2. **Node.** Each `.nvmrc` holds a major only, so a patch needs no edit. Check that `engines` in every `package.json` (both apps,
   `perf/lighthouse`, `tools/jscpd`, `tools/skillland` and `tools/brave-search-mcp`), the `@tsconfig/node*` pin, the injector's Vite `target` and image, and the `node-version:` lines in `.github/workflows/` name the
   same major.
3. **Majors are reported, never applied.** The JDK stays on its LTS line, and Node follows the LTS line.
   When a newer LTS major exists, name it in the summary with its date. Moving the JDK also moves the runtime image (ADR-017), so it needs its own issue.

## Pins no bot reads

**First, find the pins nobody owns.** `scripts/unowned-pins.py` lists every version pin that Renovate, Dependabot, a `*-reminder.yml` workflow and
this prompt all leave alone (#6721). Exit 0 is the normal outcome. For every line it prints, report the pin for a human, with one of two proposals:
an owner (an entry below, a reminder, or a Renovate regex) or a line in `.unowned-pins-ignore` with its reason. Never add either one in the sweep's
own pull request.

Then check each pin below. A bump takes the version and its checksums together, then runs the check named with it.

| Pin                                                         | Where                                                                                        | Newest                                                                                                                                                                                                        | Check after a bump                                                                                                   |
| ----------------------------------------------------------- | -------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | -------------------------------------------------------------------------------------------------------------------- |
| `IJHTTP_VERSION` + `IJHTTP_SHA256`                          | `.github/workflows/http-test.yml`                                                            | `curl -s https://formulae.brew.sh/api/cask/ijhttp.json \| jq -r '.version, .sha256, .url'`; `.url` must be `https://download.jetbrains.com/resources/intellij/http-client/<version>/intellij-http-client.zip` | `HTTP client tests` on the pull request                                                                              |
| `ghcr.io/shopify/toxiproxy`                                 | `ConnectionResetTest.kt` in `events-bff` and `events-importer`, both lines                   | `gh release view -R Shopify/toxiproxy --json tagName -q .tagName`; the image tag has no `v`                                                                                                                   | `./gradlew :events-bff:test :events-importer:test --tests '*ConnectionResetTest'`                                    |
| `PMTILES_VERSION` + 4 checksums                             | `scripts/map-assets.sh`                                                                      | `gh release view -R protomaps/go-pmtiles --json tagName,assets`: each asset carries `digest`                                                                                                                  | `scripts/map-assets.sh --help`, then a build                                                                         |
| `ASSETS_COMMIT` + `ASSETS_SHA256`                           | `scripts/map-assets.sh`                                                                      | `gh api repos/protomaps/basemaps-assets/commits/main --jq .sha`, then the archive's SHA-256                                                                                                                   | A map assets build                                                                                                   |
| `KUBEDIAGRAMS_VERSION`                                      | `scripts/architecture-diagram.sh`                                                            | `curl -s https://pypi.org/pypi/KubeDiagrams/json \| jq -r .info.version`                                                                                                                                      | `scripts/architecture-diagram.sh render`                                                                             |
| `GH_STACK_VERSION`                                          | `scripts/setup-mac.sh`                                                                       | `gh release view -R github/gh-stack --json tagName -q .tagName`; pre-1.0, so read the release notes before a bump                                                                                             | `gh extension remove stack`, `scripts/setup-mac.sh contributor`, then `scripts/setup-mac.sh check` names the new tag |
| `ghcr.io/enorm-labs/minio` and `minio-client` (report only) | The table in `mirror-test-images.yml`; the digests in `MinioTestImage.kt` and `compose.yaml` | The MinIO release and the `mc` package inside the images, never their digests: the commands below the table                                                                                                   | Not this sweep's: a new copy needs a dispatch of the workflow first                                                  |

**MinIO is reported, never applied, and only when a release moved.** Chainguard rebuilds `latest` daily, so the upstream digest changes even when
nothing we run does; a rebuild of the same release is not reported. Compare what each image runs, upstream against the newest row in the workflow's table:

```sh
docker run --rm --pull always cgr.dev/chainguard/minio:latest --version | grep 'minio version'
docker run --rm cgr.dev/chainguard/minio@<digest from the table> --version | grep 'minio version'
docker run --rm --pull always --entrypoint sh cgr.dev/chainguard/minio-client:latest-dev -c "grep -A1 '^P:mc$' /usr/lib/apk/db/installed"
docker run --rm --entrypoint sh cgr.dev/chainguard/minio-client@<digest from the table> -c "grep -A1 '^P:mc$' /usr/lib/apk/db/installed"
```

`mc --version` prints `DEVELOPMENT.GOGET` in every build, so the `mc` package version is the one to compare. A new release means a new row in the
workflow's table, a dispatch, and then the copied digest in the Kotlin files and `compose.yaml`. The workflow file is out of this sweep's reach (Step 8),
so name the new release and its upstream digest in the summary.

### Claude models (report only)

**A model ID is reported, never bumped in the sweep.** A new model changes what the importer writes and what it costs, and a new generation can reject
a request the old one took. A move is its own issue and pull request, with a measured comparison on real events (ADR-041).

```sh
git grep -nE 'claude-(opus|sonnet|haiku|fable)-[0-9]' -- events-importer/src/main deploy/charts   # the importer's pins
git grep -n -- '--model' .github/workflows                                                        # the agent workflows
gh variable list | grep CLAUDE_MODEL                                                              # a repository variable overrides the alias
```

Compare each pin with two pages: the newest model of its tier under "Latest models" on
[Models overview](https://platform.claude.com/docs/en/models/overview), and its row under "Model status" on
[Model deprecations](https://platform.claude.com/docs/en/about-claude/model-deprecations). Report:

- A pin whose tier has a newer model. Name the open migration issue, or propose one.
- A pin that is deprecated, or whose "not sooner than" retirement date has passed. This one goes first in the summary: a retired model fails
  every call.
- A workflow `--model` default or a `CLAUDE_MODEL*` variable that is a full model ID. The workflows pass an alias (`opus`), which the Claude Code
  CLI in `claude-code-action` resolves, so the Renovate bump of the action brings a new model without an edit here.

## Vendored skills

A skill under `.agents/skills/` with a `VENDORED.md` is a copy of a third-party repository. `vendored-skill-reminder.yml` opens an issue when one falls
behind, and this sweep does the update, with or without that issue.

1. `scripts/upstream-vendored-skills.sh` prints one line per skill. Exit 0 is current, 1 is behind, and 2 means the check could not be made, which is
   never "up to date". `--json` adds the compare URL.
2. **Read the upstream diff before you copy it.** A skill is instructions an agent follows, and it can carry scripts an agent runs. Report anything that
   sends data out, widens permissions or contradicts [`AGENTS.md`](../../../AGENTS.md), and leave that skill at its pin.
3. Run the commands under **Updating** in that skill's `VENDORED.md`, then record the new commit and its date there. Edit no other file in the directory.
4. Run the script again: every refreshed skill reads `current`. Then `scripts/skill-parity.sh`.
5. `gh issue list --search "Refresh the vendored in:title"` finds the reminder's open issue. Put `Closes #N` in the pull request body for each skill refreshed.

## Step 7: README badges and the Kotlin link

The badge row in [`README.md`](../../../README.md) carries no exact version, so a minor or a patch leaves it alone. `Kotlin` shows no version at all;
`Spring Boot`, `Java` and `Vue.js` show the major only. Edit a badge only when that major moves, and then the version segment of the shields.io URL alone
(`%20` is the space in `Spring%20Boot`). Nothing fails when a badge is wrong, so check all four on every run. A Kotlin minor also moves the `whatsnew<major><minor>.html` row in `docs/LINKS.md` § 10, then
`scripts/dashboard-parity.sh` regenerates the page. The `--gradle-version <x>` example in `docs/DEVELOPMENT.md` should match `distributionUrl`; this prompt does
not bump the wrapper.

## Step 8: Ship it

**An edit that is not committed did not happen.** Run whichever verification the diff touched, then open the pull request by [`.agents/skills/open-pr/SKILL.md`](../open-pr/SKILL.md), read and followed, with the summary as the
body. **One pull request per sweep. Nothing under `.github/workflows/` but the `ijhttp` pin. If nothing moved, ship nothing and say so** — an empty sweep is the normal outcome.

## Output Summary

| Dependency | Previous Version | New Version | Location |
| ---------- | ---------------- | ----------- | -------- |

Then: the output of `scripts/unowned-pins.py` with each line's proposal; the pins no bot reads, which moved and which MinIO or `mc` release is new; each Claude model pin with the newest model of its tier and its retirement status; the toolchains, the JDK patch taken and any newer LTS major of the JDK or Node; each vendored skill refreshed, with its old and new commit and what changed upstream; which README badges were refreshed; what was skipped for lacking a stable release; each major applied, with its breaking changes; **What the release
gives us** per minor or major ("Nothing for us" is valid; skip patches); what was already current; **CVE overrides removed** because the BOM caught up, and
**kept**, naming the CVE. **Nothing about cluster components, the CI tool pins Renovate reads, or anything else Renovate and Dependabot own** — a list invites the duplicate PR.

## Appendix: reviewing a Renovate pull request against a cluster component

**Not a step; nothing here is swept.** Renovate opens the PR; this is what it cannot know, for the review:

- **`openobserve-collector`: read the diff that `Lint & render` prints**, or run `scripts/collector-chart-diff.sh` on the branch. A render with our values
  is the only way to see a pipeline the chart adds, or a change to a list we restate. The check fails when the chart does not render or `otelcol validate`
  refuses the new config. It does not judge the diff.
- **[ADR-015](../../../docs/adr/ADR-015_OBSERVABILITY_STACK.md) measured `openobserve-standalone` 0.92.2.** A bump
  invalidates the measurement, not the decision: re-check resident memory against the ~1.5 GB ceiling and say so. **The `ZO_*` defaults change between
  versions** (`ZO_LOCAL_MODE` is topology, `ZO_LOCAL_MODE_STORAGE` is the backend); read the changelog for default changes.
- **`cert-manager` is pinned in both clusters and must not drift**; Renovate groups them. A split PR means the grouping broke — wait.
- **Five images are digest-pinned**: `signal-cli-rest-api`, `postgres-exporter`, the imgproxy sidecar, and the two `helm test` hook images,
  `curlimages/curl` and `grafana/k6` (#1751, #6582). Tag and `@sha256:` move together, or the digest silently wins. All five carry the digest **inside the tag string**, which is what makes Renovate
  move both: its replace template for each is `…{{#if newDigest}}@{{newDigest}}{{/if}}`. So this is a glance at the diff, not an edit to make by hand — and a
  bump that arrives with the tag alone is the thing to stop. An imgproxy bump also needs the candidate scan its `values.yaml` comment describes.
- **Flux**: Renovate edits the strings in `gotk-components.yaml` and does not regenerate it (#1075). First check `flux install --export … | diff -`
  (CLUSTER_BOOTSTRAP.md §9b); empty means complete. Then the Pod Security Admission patch's _"Re-check after a Flux upgrade"_ — a controller that violates
  `enforce: restricted` will not schedule, and takes every deploy with it. `FLUX_VERSION` in `validate-chart.yml` arrives as a second PR; **merge them
  together**, so staging and CI validate the same Flux version (#384).
- **None is routine.** One at a time, watch the reconcile, and read [docs/ops/OPENOBSERVE.md](../../../docs/ops/OPENOBSERVE.md) § _Keeping it up to date_.
