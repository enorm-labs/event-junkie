---
applyTo: "events-core/**,events-bff/**,events-importer/**"
paths:
    - "events-core/**"
    - "events-bff/**"
    - "events-importer/**"
---

# Backend Architecture Decisions

The decisions the three backend modules are built on, each with the failure mode that is why it is written down. What the code already says — file layouts,
which helper lives where — is not repeated; `grep` answers that.

## The short version

- **No blocking API in a request path**: WebFlux, R2DBC and coroutines throughout.
- **Migrations live in `events-importer` only**, one new file per change; a closed `V` file is never edited.
- **A change to the BFF's public API regenerates the frontend's types in the same PR.**
- **Money is scale 2, and slugs are made on the server**, never taken from a request.

## The decisions

- **Reactive stack throughout**: WebFlux + R2DBC + coroutines. No blocking API (`spring-web`, JDBC) in a request path; repositories extend
  `CoroutineCrudRepository`. ADR-001.
- **R2DBC query derivation is limited**: `findBy*`, `countBy*`, `existsBy*`, `deleteBy*` derive; **`updateBy*` does not** — `@Modifying` + `@Query`. Raw
  `@Query` SQL bypasses `@Table` and the `NamingStrategy`, so it must carry the schema — **as `$EVENTS_SCHEMA`, never a literal** (a `const val` works inside
  an annotation, #540); `SchemaConfigurationTest` fails the build on a literal. ADR-002.
- **The schema is `events`, named by `EVENTS_SCHEMA` in `events-core`, not by the property.** `spring.r2dbc.properties.schema` and `spring.flyway.schemas`
  stay because only they create the schema and set `search_path`, but they are checked against the constant and the context fails to start on divergence
  (ADR-004). The `NamingStrategy` bean in `R2dbcConfiguration` qualifies every derived query; without it Spring emits `INSERT INTO "venue"` against `public`.
- **Migrations live in `events-importer` only** (ADR-005), `V001__…` closed, every change its own file, unqualified (Flyway sets `search_path`; a qualified
  migration pins itself to a schema the configuration no longer controls). **Editing an applied migration is a `FlywayValidateException: Migration checksum
  mismatch`** — the pod never goes Ready and `remediateLastFailure` rolls the release back, presenting as "the deploy reverted" two layers from the cause.
    - **A migration that changes the schema regenerates `docs/architecture/schema.sql`** with `./gradlew :events-importer:updateSchemaDump`, in the
      same pull request. `SchemaDumpTest` fails the build otherwise (#2477). The file is the current schema in one place, so read it before the migrations.
    - **Two branches can each take the next version**, and git conflicts only on one path, so rebase-and-merge lands both and Flyway refuses to start
      (`V021`, then `V072`, #2183). `scripts/migration-versions.sh` fails on a duplicate in `build-backend.yml` and again before `release.yml` builds.
      `migration-versions.yml` re-checks every open PR when a migration lands on `main` and turns its `Migration versions` status red (#2442). Only two
      colliding PRs merged within one of its runs pass both; the publish check stops that tree. Take the number from `origin/main` right before
      merging, and when one has already reached a cluster, renumber the other.
    - **An invisible character in a migration is an escape** (`U&'\FEFF'`), never the literal character: Flyway strips a literal U+FEFF from the file,
      even mid-line, and a regex class written with it silently loses it (V296, #5728).
    - **A data fix is a `V` migration too**, because nothing re-seeds staging or production and a past event is never re-imported (ADR-005 § Data fixes).
      A named slug or a per-source junk row stays a migration for good: the stored name has lost the context the parser decided on. A per-source artist
      drop is one `SELECT drop_artist_billed_only_by('<slug>', '<source>:');` per row (V092), never a hand-written `NOT EXISTS`: `_` in a `LIKE` prefix is a
      wildcard, and a missing guard deletes a row another venue bills. A global name rule
      applied again to old rows (V045, V055, V067, V068, V072) is rule-shaped, and the next one builds the `ArtistNormalizer` repair pass instead of a
      migration. No baseline until a fresh database takes over 5 s to migrate.
    - **`updated_at` is not a change signal.** The `set_updated_at` triggers (V001) move it on every UPDATE, a bookkeeping write included, and their
      `now()` comes after a time the JVM stamped for that write, so "changed since checked" reads true after every check (#1567). Such a check needs a column of its own, set by a trigger
      with a `WHEN` on the watched column, as `name_changed_at` is (V062, #2053).
    - **A `slug` literal in a data migration is checked, because a wrong one fails open**: `UPDATE … WHERE slug = 'mispelt'` updates nothing and Flyway records
      it applied. `MigrationSlugTest` asserts every venue slug literal under `db/migration/` is one `SlugGenerator` derives from a seed venue file (`http/importer/seed/venues/`); a renamed or
      removed venue goes into `RETIRED_VENUE_SLUGS` with a reason, and a second assertion deletes the entry once stale. Never `@Disabled` (#987).
    - **A data fix ships with a migration test, which goes once production has run it** (#4671). The test migrates to just before its migration, plants
      rows, runs it and asserts the result, so no later migration ever runs in it: after production applies the fix, it can only re-prove a one-shot.
      `CreateAccountsSchemaMigrationTest` stays, because every new cluster migrates as an owner that cannot create roles.
    - **Promoter merges** name slugs no seed creates, so each one's migration test runs it against planted rows and asserts a survivor's slug is
      `slugify(name)` (V025 repaired that). Step 1 picks the smallest loser **that exists** (V023 left `tip-berlin` behind on production, #1343); step 3
      inserts the survivor's links rather than updating the losers', or two losers on one event trip `UNIQUE (event_id, promoter_id)` (that failed `v0.13.1`).
      Copy V031's shape.
    - **A migration ships with the fixture row that exercises it** (#272). `fixtures/events.sql` is the shared dataset, and `FixtureTest` in `events-bff`
      loads it and asserts that every column of `event`, `venue` and `artist` is set on some row. A NOT NULL column or a new CHECK breaks the load and names
      itself; a **nullable** column loads and covers nothing, so that test fails until the fixture sets it or `WAIVED` carries a reason. Every `EventStatus`
      and `ArtistRole` value is asserted present for the same reason.
- **Spring Modulith** (ADR-006): each direct sub-package under `de.norm.events` is a module, declared by a `*Module.kt` marker with `allowedDependencies`;
  `ModularityTests` in all three modules verify it. Domain classes in `events-core` carry no Spring Data and no Swagger annotations. Only the importer's admin
  entities convert with `toDomain()` / `fromDomain()` — the BFF declares neither, and the event path has no domain class at all (ADR-003 Status, #1725).
  Controllers take `*Request` and return `*Response`, never a domain object (`EventResponse.fromEntity()` is the exception, because the aggregate resolves
  associations at the entity level). ADR-003.
- **Changing the BFF's public API means regenerating the frontend's types in the same PR** — `events-frontend/src/api/schema.d.ts` is generated from
  `/v3/api-docs`, and `build-backend.yml` fails when it is stale (#370). `./gradlew :events-bff:test --tests '*OpenApiDocumentTest' &&
  scripts/api-schema-parity.sh` regenerates it without a running BFF; the traps are in [events-frontend/AGENTS.md](../../events-frontend/AGENTS.md) § API
  Communication.
- **Metrics** (`micrometer-registry-prometheus`, `health,info,prometheus` exposed, #415), four decisions that fail silently if reversed:
    - **Meter names are an interface.** Dashboards and alert rules are written against the exact strings in `ImporterMetrics`, `EnrichmentMetrics` and
      `BffMetrics`, and the tests assert the literals rather than the constants, so a rename fails the test instead of a panel.
    - **Tag values are constants, never text from a venue's page** — a free-text tag is unbounded cardinality. `scrapeFailureReason()` enforces it; a test
      asserts no exception message reaches a tag.
    - **Gauges are refreshed on a schedule, not by a supplier.** A supplier that queried the database would block a Netty thread at scrape time;
      `MetricsRefreshService` writes atomics, stale by `app.metrics.refresh-interval-ms` (60s).
    - **`@AutoConfigureMetrics` on any test that hits `/actuator/prometheus`**, or it 404s like a wrong exposure list. `src/test/resources/application.yaml`
      **shadows** main in both modules, so an actuator property is repeated there; `MetricsExposureConfigTest` asserts the two lists match.
- **Logging**: kotlin-logging, `private val logger = KotlinLogging.logger {}`, lambda syntax. The BFF's `RequestLoggingFilter` writes one INFO access line per
  request (WebFlux does not). The `local` profile mirrors the console to `<module>/build/dev-env/<service>.log`; `dev-env.sh` redirects stdout itself and
  needs no profile. How a line is written is [logging.instructions.md](logging.instructions.md).
- **Errors**: `GlobalExceptionHandler` maps `*NotFoundException` → 404, `DataIntegrityViolationException` → 409, `WebExchangeBindException` → 400 with field
  details, `IllegalArgumentException` → 500 (an unknown enum value from a manual edit), as RFC 9457 `ProblemDetail`.
    - **The importer's request DTOs carry Bean Validation**: `@field:NotBlank` / `@field:NotNull` / `@field:Size`, a nested list `List<@Valid T>`,
      controllers `@Valid`. A `@field:Valid` on the container is deprecated (HV000270). The element's `@Valid` reaches the bytecode only under
      `-Xemit-jvm-type-annotations`, which only `events-importer` sets.
    - **The BFF has no Bean Validation, on purpose** (#4863). Its account bodies are checked in the controller and refused through `account/Refuse.kt`'s
      `refuse(status, reason)`. Each check trims, normalises or reads stored state first, which an annotation on the raw value cannot do without refusing
      input the site accepts today. Add the starter when a BFF body is all shape-only fields, such as a contact form.
- **Pagination**: `Pageable` from the query string, `@PageableDefault` per controller, `findAllBy(pageable): Flow<Entity>`. The event list bulk-loads
  associations in three extra queries. Two traps:
    - **Both APIs answer a list in the same `PageResponse` envelope** (#810): a bare array cannot say it was cut short. The type is duplicated per module
      on purpose (`events-core` has no web dependency), so change both together, and a client compares `totalElements`.
    - **`StableSortPageableArgumentResolver`** (registered by `WebFluxConfiguration` in **both** modules, duplicated for the same reason) appends `id` as the
      final sort key, because every list sorts on a non-unique column and `LIMIT`/`OFFSET` over ties can show a row twice and skip another. **Do not move it
      to `@PageableDefault`** — that applies only when the request carries no `sort`, and the SPA always sends one. `EventSearchRepository` builds its own
      `ORDER BY … e.id ASC` and allowlists sort properties.
- **Read responses are cached in the BFF at the controller layer** (#269): `ResponseCache` (Caffeine, one shared item budget) for `app.api.cache.ttl-seconds`,
  and `CacheControlFilter` sends the same lifetime. Invalidation is the TTL and nothing else (the importer is another pod, the BFF has two replicas). Not
  `@Cacheable` — it works on suspend functions, but gives a cache per method and no shared bound, and a calendar response holds 92 days where a detail holds
  one. In the controller, not the service, so the loader runs in the caller's coroutine. Keys are a data class per endpoint, so `/events/{slug}` and
  `/venues/{slug}` cannot answer each other; `ResponseCachingIntegrationTest` asserts it.
- **Slugs are server-side** (`SlugGenerator`, the `slug` module, never accepted in a request). Slugify's NFD stripping deletes a letter that does not decompose,
  so `NON_DECOMPOSING_LATIN` maps `ø æ ð þ ł đ ı ß œ` to their base form (`ø`→`o` beside `ö`→`o`; `æ`, `œ`, `ß`, `þ` to their two-letter romanisation).
  Without it `Kėkė Søl` → `keke-sl` and `Søl`/`Sæl` collide. The typographic apostrophes `’ ‘ ʼ` fold to `'`, which slugs as `-`, so `R’n’P` and `R'n'P` are one
  artist (#4904); a Cyrillic or Greek name drops them. **Do not switch to slugify's `locale()` bundles** — `no` rewrites `å`→`aa`, `de` turns `ö`→`oe`,
  changing slugs that are already correct. **Changing the map is a data migration in disguise**: `ArtistAssociationSync` and `PromoterAssociationSync`
  resolve artists and promoters by slug, so an old spelling is missed and re-inserted as a duplicate.
  **A Cyrillic or Greek name with no Latin letter** is transliterated: Cyrillic BGN/PCGN-style without diacritics, Greek by ELOT 743 (`ВУИНДЛИЯ` →
  `vuindliya`, `Кино 2` → `kino-2`, #3475). A name with a Latin letter keeps its plain slug: `Друга Ріка (Druha Rika)` stays `druha-rika`.
  **A second act whose name folds to a stored slug** (`Göre` beside `Gore`) gets a slug of its own from `ARTIST_SLUG_OVERRIDES`. **A second act with
  exactly the same name** gets one from `SOURCE_ARTIST_SLUG_OVERRIDES`, keyed by the billing source's `sourceId` prefix (`admiralspalast:` → `maschine-2`).
  An entry can also go the other way and send a source's short billing to the act's stored row (`crack_bellmer:` `Kiss` → `the-kiss`).
  The admin API makes such a row with `homonym=true`, under the first free number (#8000); the import does not bill it without an entry.
  Every artist slug goes through `artistSlugFor`, in the import and in the admin API alike, and each entry ships with a migration for the stored links
  (#2942, #2954).
- **Money is scale 2** (`normalizeMoneyScale()` in `events-core`, applied where prices enter `EventEntity`), because `BigDecimal.equals()` is scale-sensitive
  and `10.0 != 10.00` would defeat the scraper's change detection.
- **Genre tags**: `genre` on an event is the raw text for display; `genre_tag` + `event_genre_tag` hold the normalised many-to-many. `GenreNormalizer` splits
  on `,`, `//`, `&`, `/`, strips noise suffixes, maps synonyms (`Hip-Hop`/`Rap` → `Hip Hop`), keeps unknowns in title case; shared by `EventService` and
  `GenreTagAssociationSync`. No manual tag CRUD. **`event_genre_tag.origin` says where a tag comes from** (ADR-047): `SOURCE`, or derived by
  `GenreDerivationService` for an event with no source tag — `ARTIST` from the acts' other source tags, `DESCRIPTION` from vocabulary words in the
  description, and last `WIKIDATA` from the acts' Wikidata genres through `WIKIDATA_GENRES` (ADR-060). A derived tag never feeds another derivation, and a source tag replaces every derived one.
- **Web scraping** (ADR-007), the `scraper` module: Jsoup, a throttled `WebClient` (`PerHostThrottlingFilter`, `app.scraper.polite-delay-millis`, 200ms per
  host, transparent to every `HtmlFetcher` and `ApiClient` call), conditional requests by ETag / Last-Modified, for an entry page that is the whole source
  only (`EventImporter.fetchesBeyondEntryPage`, #2020). `EventSource` is the enum registry; each
  value's KDoc is **one line about the venue**, and everything else about a source — platform, pages read, traps, accepted limitations — lives on that
  venue's sub-package under `scraper/<venue>/`, the single home. A repairable defect is an issue (🔍 Importer / data defect), not KDoc.
    - **Three modules.** `scraper` is the framework and the venue packages, and depends on `event`, `genretag`, `slug`, `licence` and `common` only.
      `importing` is the pipeline: the sources, the run, the upsert, the sweeps, `ImporterMetrics`. `enrichment` is the MusicBrainz, Discogs and Wikipedia
      lookups. `importing` depends on both, and neither depends on it (#2855). A new importer reads only `scraper`.
    - `EventImportService` orchestrates (concurrent under `app.import.max-concurrency`, 4). `EventSourceStatusService` moves the source RUNNING →
      SUCCESS/FAILED/MISCONFIGURED under optimistic locking (ADR-009). The run delegates to
      `EventUpsertService` (dedupe, change detection, upsert, stale cleanup) and `AssociationSyncService` (one step class per kind —
      artists, promoters, genre tags — each resolving by slug, created by `INSERT … ON CONFLICT DO NOTHING` for concurrent safety, join tables diffed).
      Sources are rows created through `POST /api/admin/event-sources`, never Flyway.
    - **Shapes**: `AbstractTwoPageWebsiteImporter` for overview → detail (the common case; `grep -rl 'AbstractTwoPageWebsiteImporter('` is the list, and
      subclasses pass their two scrapers to the constructor as `<Scraper>()::scrape`, and override `fillGapsFromOverview` only for a field the listing owns — the default, `ScrapedEvent.withGapsFrom`, fills every gap, #2139); `AbstractSinglePageWebsiteImporter` for one listing, given its scraper as `<Scraper>()::scrape` (#2242), paged by a next link through `maxListingPages` and `nextListingPage`, and for a list whose rows share a detail page through `sharedPages` (`enrichFromSharedPages` fetches each distinct URL once — Bar jeder Vernunft resolves 28 cards to 2 pages), and for one more page or request over the whole listing through `afterListing` (Heideglühen's lineup, Gretchen's ticket popups), and for an event page that can drop its row through `eventPageReader` (Olympiastadion's sport pages, the other Zig Zag house); `AbstractMonthPagesWebsiteImporter` for an entry page that only links month pages, with the same `sharedPages`. The three run one `HtmlImportPipeline` (#4643): a row with no date without its own page gets a second read, an undated row is dropped and counted, and the two-page base takes `cookies` and `sharedPages` too;
      `AbstractJsonApiImporter` for a JSON feed in one response, with each event's own page read through `eventPages` (LabSaal, Zita Club), and `AbstractTecImporter` for The Events Calendar, each with one pure
      `*ApiScraper.kt` (**prefer a JSON source over HTML when one exists**), and `AbstractWpRestImporter` for a paged WordPress REST collection, over `walkWpRestPages`;
      `AbstractFanOutImporter` for a programme read as a list of `inputs(url)`, each through `read(input)`, with no validators and a failed input leaving the
      run incomplete — fixed pages (Hafenbar, Karakas), one POST per calendar day (Quatsch), and an undated weekly programme expanded over a rolling horizon
      (Havanna; **never for a venue that publishes dates**). It is not on the pipeline: Hafenbar and Karakas fetch no entry page, and an input can be a POST or a script;
      `EventImporter` directly for a single page that needs more than one fetch or its own result, and for a listing read through its own fetch without validators (Downstairs,
      silent green). The shared helpers — `ScrapingExtensions.kt`, `DateParsingExtensions.kt`,
      `EventTypeMapping.kt`, `ArtistNameMapping.kt` and its siblings, `ActSlots.kt`, `LineupVocabulary.kt`, `EventFieldMapping.kt` — are used, not reimplemented.
      detekt's `PrivateLineUpPattern` refuses a private line-up label in a venue package.
    - **JSON inside a `<script>` assignment is read with a parser, not `readTree`.** Jackson 3's `readTree` fails on the text after the value
      (`var filme = {…}; var wallpaper = …`), so `createParser(…).use { it.readValueAsTree<JsonNode>() }` reads one value and stops
      (`CapitolKwSeriesPageScraper.seriesJson`, #6808). Never cut the text at `;`: a string inside the object can hold one.
- **Scheduled imports** (ADR-008): one `@Scheduled(fixedDelay = 60s)` tick starts the due sources (`import_interval_minutes`, default 1440) in
  `ImportJobLauncher` and does not wait for them (#7845). Retries back off exponentially **capped at six hours** — doubling a daily interval produced a retry slower than the healthy cadence (#659) —
  and a source that spends its budget returns to its interval, never dropped, because a source not attempted is indistinguishable from one with nothing to
  import. RUNNING for >30 min resets to FAILED. `app.scheduling.enabled: false` in tests.
- **OWASP Dependency-Check** (`dependencyCheckAggregate`, fails on CVSS ≥ 7, suppressions in `owasp-suppressions.xml`):
    - **`scanProjects` stays unset.** The plugin matches `project.path` (`:events-core`), not `project.name`, so a name list matches nothing and the report reads
      `Dependencies Scanned: 0` while the CVSS gate passes trivially — live here until 2026-08-05. **A green OWASP run is not evidence the scan looked at
      anything**; read `Dependencies Scanned` (baseline ~268). A `continue-on-error` step always shows conclusion `success`, too;
      [`/security-report`](../../.agents/skills/security-report/SKILL.md) has the detail.
    - **`skipConfigurations` excludes the build-tool classpaths** (`detekt`, `detektPlugins`, `ktlint*`, the Kotlin compiler and plugin ones), which carry old Kotlin and
      logging copies that never ship. Add nothing that ships. Matching is `contains` with no globbing, so a renamed tool configuration silently rejoins the scan.
    - **Suppression `packageUrl` regexes fail open when scoped wrong** — `org.jetbrains.(kotlin|kotlinx)/` missed `org.jetbrains.intellij.deps.kotlinx`. Check a
      pattern against the real package URLs in the HTML report.
