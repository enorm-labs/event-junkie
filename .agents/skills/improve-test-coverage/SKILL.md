---
name: improve-test-coverage
description: "Find and fill coverage gaps: read the Kover and Vitest reports, rank the under-tested code that matters, and write tests in the module's existing style. Use when asked to raise coverage or test an untested class or composable."
---

# Improve Test Coverage

Read the coverage reports, find the under-tested code that matters, and write the tests. `git --no-pager` on every git command.

## Backend (Kover)

1. **Baseline**: `./gradlew koverLog` (per module), `./gradlew koverHtmlReport` (per class, `build/reports/kover/html/index.html`).
2. **Prioritise**: `@Service` business logic → controller endpoints (status codes, validation, error bodies) → `toDomain()` / `fromDomain()` / `fromEntity()`
   → edge cases (null, empty, validation failure, exception paths) → scraper parsers against their fixtures. Skip configuration classes, entry points,
   `*Module.kt` markers and logic-free accessors — Kover already excludes most of them. **A pure parser or normalizer without a `*PropertyTest` is a
   gap Kover does not show**: the slug, act-splitting and price bugs that property tests found were all in lines example tests already covered.
   **Skip a constants-only `$Companion`**, which Kover shows as a gap that is not one: a `…$Companion` entry with 0 covered lines whose
   `companion object` block in the source declares only `val` / `const val` properties — no `fun`, no `init`. The outer class's tests read those
   constants, yet the companion's own lines never count as executed; about 150 scraper companions sit at the top of a list sorted by missed lines this
   way (#6328). A companion with a function in it is not skipped: its 0 is a real gap.
3. **Read the module's existing tests first**: what is covered, the style, the `*RequestFixtures` available. New tests look like their neighbours;
   [testing.instructions.md](../../../.github/instructions/testing.instructions.md) loads with them and is the convention — `BaseControllerTest` for integration,
   `WebTestClient` for the full cycle, MockK for isolation, Kotest assertions, backtick names, `runTest` for coroutines, a fixture factory per entity (create
   one in the same pattern if missing). Test files mirror the source path.
4. **A new test class must not fork a Spring context.** No `@TestPropertySource` or `@Import` on a class that `BaseControllerTest` could carry instead;
   the context count is measured, and a new one costs a container for the whole task.
5. **Verify**: `./gradlew ktlintFormat`, then `./gradlew clean build detektMain detektTest -PwarningsAsErrors`, then `koverLog` again for the after number.

## Frontend (Vitest)

`events-frontend/` and `events-admin/` both test with Vitest. Only `events-frontend/` has a coverage script; in `events-admin/`, read the gaps from the tests
next to the code and verify with `npm run type-check`, `npm run lint` and `npm run test:unit -- --run`.

1. **Baseline**: `npm run test:unit:coverage` (console summary, `coverage/index.html`).
2. **Prioritise**: composables → pure helpers in `src/lib/` → components with real logic (computed, watchers, handlers). Skip layout-only components, the
   router and `main.ts`.
3. Colocated `__tests__/*.spec.ts`, `@vue/test-utils`, `data-testid` selectors, composables tested by calling them.
4. **Verify**: `npm run build`, `npm run test:unit -- --run`, `npm run test:unit:coverage`.

## Output

Before and after per module; the tests added and what each covers; the gaps deliberately left, with the reason — the constants-only companions
skipped as one line, with their count and missed lines. **Coverage floors are floors, not targets**
(kotlin.instructions.md): do not raise `koverVerificationFloor` in this change.
