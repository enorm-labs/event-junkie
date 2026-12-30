---
applyTo: "**/src/test/**,**/src/testFixtures/**,events-frontend/e2e/**,events-frontend/**/__tests__/**"
paths:
    - "**/src/test/**"
    - "**/src/testFixtures/**"
    - "events-frontend/e2e/**"
    - "events-frontend/**/__tests__/**"
---

# Testing Patterns

Extend what is already here rather than repeating its boilerplate.

## Backend (JUnit, WebTestClient, Testcontainers)

- **JUnit 5 lifecycle, Kotest assertions, in every module** (#946): `io.kotest:kotest-assertions-core` is the one assertion library — no JUnit `Assertions`,
  AssertJ or `kotlin.test`; four libraries once meant a test that failed to _compile_ across a module boundary. Kotest is never the runner. A failure message
  goes in `withClue("…") { … }`; `assertSoftly` replaces `assertAll`. Backtick test names. MockK for mocks.
- **`BaseControllerTest`** (importer) extends the Testcontainers setup, provides a `WebTestClient` bound to `@LocalServerPort`, and truncates every domain
  table in `@BeforeEach`; extend it. Each Boot module has its own `PostgresTestcontainersConfiguration` (`@ServiceConnection`). Every test starts
  `POSTGRES_TEST_IMAGE` from the `events-core` fixtures, never a literal tag; `PostgresTestImageTest` holds it equal to `compose.yaml`. **Reuse is deliberately off** (#954): 13 seconds locally, nothing in CI, and every context would share one database. Each runtime starter
  gets its `-test` companion. `events-core` publishes fixtures via `java-test-fixtures` (`testImplementation(testFixtures(project(":events-core")))`); each
  importer feature has a `*RequestFixtures` object with defaults.
- **Every distinct test-context configuration costs a cached Spring context, a container and an R2DBC pool for the whole task.** Count them with
  `./gradlew :<module>:test --rerun-tasks 2>&1 | grep -c 'Commencing graceful shutdown'`. On 2026-11-28 the importer had 3: `BaseControllerTest`,
  `EventImportServiceIntegrationTest` and `ConnectionResetTest`. It runs two test JVMs by default (`maxParallelForks = importerTestForks`, 1 with `-PimporterTestForks=1`), each with its own cache, so its count was 3 to 6. The BFF runs one JVM and counted 9. Four of them come from a `@DynamicPropertySource`: `PushFlowBase` and `MusicBrainzFlowBase` each give their
  subclasses one shared context, and `SignInFlowTest` (GreenMail) and `CachedImageServingTest` (MinIO) need their own. A `@TestPropertySource`,
  `@DynamicPropertySource`, `@Import`, `@AutoConfigureMetrics` or different `webEnvironment` on a class forks one: put it on `BaseControllerTest` or on a shared
  base, or say in the KDoc why the class needs its own (`EventImportServiceIntegrationTest` does).
- **Nothing scheduled may run in a backend test, and two switches are needed** (#949): `app.scheduling.enabled: false` for the importer's own
  `@EnableScheduling`, and `spring.modulith.moments.enabled: false`, because `spring-modulith-moments` carries its own and registers the
  `ScheduledAnnotationBeanPostProcessor` regardless. **Assert the effect, never the switch**: `SchedulingDisabledInTestsTest` asserts no such bean exists;
  asserting the property passed for hours while the suite deadlocked. **A long interval does not disable a task** — `fixedDelayString` has no `initialDelay`,
  so the first run fires at context refresh, raced `TRUNCATE` in `cleanUp`, and one arbitrary test per run died on `40P01 deadlock_detected` (#934).
- **MockWebServer** (`ApiClientTest`, `HtmlFetcherTest`) drives the real `WebClient` pipeline: the `com.squareup.okhttp3:mockwebserver3` artifact, never the
  legacy `mockwebserver`, whose `MockWebServer` extends JUnit 4's `ExternalResource` and drags `junit:junit` in. `MockResponse.Builder()`, `close()` not
  `shutdown()`, `RecordedRequest.target` (includes the query string).
- **A change to a shared name rule (`ArtistNameMapping`) is proven on real titles, not only on cases.** Export the distinct titles read-only
  (`SELECT DISTINCT title FROM event`), run the rule on `main` and on the branch through a throwaway test that writes `title → result`, and diff the two.
  Over 3,303 production titles this found three regressions the unit tests missed.
- **A pure parser or normalizer also gets a `*PropertyTest`** (`io.kotest:kotest-property`, importer, BFF and `events-core`): `checkAll` inside `runTest`,
  next to the example test, with `NameArbs` for names. Assert what holds for every input — a round trip, the output shape, idempotence,
  case-insensitivity — never a single expected value. A failure prints the input and a seed; pin that input as an example test, then fix the code or
  the property. Compare letter case char by char: `String.lowercase()` turns `İ` into two characters. **Without `runTest`, write `runBlocking<Unit>`**:
  a test method that returns `checkAll`'s result is not void, and JUnit 5 skips it without a word. **One green run proves little**: every run draws a
  new seed, so before a PR that adds a property or changes the code under one, run it ten times
  (`for i in $(seq 10); do ./gradlew :<module>:test --tests '*<Name>PropertyTest' --rerun -q || break; done`). Otherwise a case that one run in
  fifty finds turns up later, failing an unrelated PR on `main` (#4361).
- **Compare a created row with a GET read-back, never with the POST's answer.** The POST answers `createdAt` with the clock's nanoseconds, and Postgres
  keeps microseconds. macOS's clock gives microseconds, so the comparison passes locally and fails only on Linux CI (#7776).
- **A whole flow class failing at `/auth/csrf` is usually a port, not the change.** A 404 from `localhost:<port>/api/auth/csrf`, or a bare
  `NullPointerException` at the CSRF cookie in `@BeforeEach`, means another local process holds the random port the context drew. Check with
  `lsof -nP -iTCP:<port> -sTCP:LISTEN` and rerun only those classes. Never kill the other session's process.
- `FullLifecycleIntegrationTest` walks create → list → get → update → delete across every entity, mirroring `full-lifecycle.http`; extend it for a new
  cross-entity flow. `ModularityTests` in each module verify Modulith structure and write docs to `build/spring-modulith-docs/`.
- **An importer test dated today must hold on both sides of 06:00 Berlin.** Before `GRACE_ENDS`, a scrape that lists a today-event starts the stale window
  today (`StaleEventCleanup.staleWindowStart`), so the sweep deletes an unlisted row of the same source dated today. A test that needs such a row to
  survive passes by day and fails every night run. Give that row **another source**, because the sweep is per source. Do not pin the clock with an
  `@Import`, which forks the context, and do not move the date later, because the window covers every date up to the scrape's last. `TZ` does not
  simulate night: the code reads `LocalDate.now(BERLIN)`.

## Frontend (Vitest, Playwright)

- **Unit**: colocated `__tests__/*.spec.ts`, jsdom, `@vue/test-utils`, `data-testid` selectors, composables tested by calling them. `npm run test:unit`
  (watch), `-- --run`, `test:unit:coverage`.
- **e2e**: `e2e/*.spec.ts` over **five projects** — Chromium, Firefox, WebKit, Mobile Chrome (Pixel 5), Mobile Safari (iPhone 12), the last two ~390 px.
  Dev mode reuses `:5173`; `CI=1` builds and serves `:4173`. CI runs the full matrix; `/verify` runs chromium only.
- **Locale strategy: every suite is pinned to `/en` except `e2e/i18n.spec.ts`, the axe sweep and the aria snapshots.** The others are behaviour tests using English accessible
  names as stable handles — and landmark names are translated, so `getByRole('navigation', { name: 'Main' })` is `'Haupt'` under `/de`. Anything that exists
  only in a second language (the URL contract, the switcher, date formats, the per-locale pages) goes in `i18n.spec.ts`. The axe sweep and `screen-reader.spec.ts` run both locales
  because German is longer, which is where overflow and contrast regress.
- **Two kinds of e2e spec, and the directory is the rule.** `e2e/*.spec.ts` mock the BFF with
  `page.route` and run against a dev server; they cover component behaviour and gate every pull request.
  On a Vite dev server a glob such as `'**/api/**'` also catches the modules under `src/api/`, and the app never mounts: match the path with a
  regular expression, as `e2e/bff-mocks.ts` does, or with `(u) => u.pathname.startsWith('/api/')` in a hand-written script.
  `e2e/real-data/*.spec.ts` mock nothing and run only against a deployment: the chart on k3d, nightly,
  from `e2e-k3d` in `dast.yml` (#1699). **The project exists only when `E2E_BASE_URL` is set**, or a
  bare `npm run test:e2e` would run it against a runner with no cluster behind it. A spec belongs there
  only when it asserts something a deployment has and a dev server does not — nginx serving the bundle,
  Traefik's middlewares and the CSP, the SPA fallback, the rows `fixtures/events.sql` seeded (#272),
  and the signed-in accounts `fixtures/accounts.sql` seeded, through their session cookie (#4106).
  **A `page.route` under `real-data/` fails `npm run lint`** (`no-restricted-syntax`, scoped to that
  directory), because it would put a mock back in front of the thing under test. Chromium only there: what is under test is the deployment, not five engines.
- **`/verify` is chromium desktop and will not see a mobile break** — a header nav overflowing 390 px pushed a control off-screen once. When touching the
  app shell, header, nav or any layout: `npm run test:e2e -- --project="Mobile Chrome" --project="Mobile Safari"` before pushing. On CI such a break also
  burns 30 s × 2 retries × 5 projects.
- **`e2e/visual.spec.ts` holds the layout's screenshot baselines**: the mocked list, detail and search pages at 1280 and 390 px, light theme, clock fixed. It runs
  only in the Chromium job on Linux, because a baseline from another OS differs in every glyph; on a Mac it skips. **A change that moves a gap, a rule
  or a type step fails it on purpose**: run `npm run test:visual:update` (`scripts/visual-baselines.sh`, the Playwright image under linux/amd64), look
  at the new PNGs and commit them with the change. A failed run leaves the diff images in the `playwright-report-chromium` artifact.
