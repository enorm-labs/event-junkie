# Importer — Data Quality Strategy

How we fix the data-quality gaps we have and prevent new ones from accumulating. This is the **strategy / plan**. The
actionable backlog lives in the [issue tracker](https://github.com/enorm-labs/event-junkie/issues), and each
importer's accepted limitations in its own scraper KDoc. Where this doc names work to do, **the authoritative task is
the issue** and this doc points at it. The two must not drift.

Related: [ADR-007 Web Scraping Strategy](adr/ADR-007_WEB_SCRAPING_STRATEGY.md) ·
[EVENT_DATA_SOURCES.md](EVENT_DATA_SOURCES.md) · [DATA_MODEL.md](DATA_MODEL.md).

## The short version

Four pillars, in order: **Measure**, **Prevent**, **Fix**, **Systematize** (§5). Pillar 1 shipped, so the numbers now
exist per source. Since #2604 a regression of a metric sets off an alert.

The measuring came first on purpose, and §1.3 is why. This document asserted in prose that ~40% of concerts carried no
artist. The first real query put it at **3.5%**. A strategy whose headline problem is ten times smaller than stated
prioritises the wrong pillar.

---

## 1. Where we are today

Data quality is enforced by **deterministic, curated-list normalizers applied at the scrape → domain mapping boundary**. The building blocks:

| Concern             | Mechanism                                                                                                                                                                           | Location                                                       |
| ------------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | -------------------------------------------------------------- |
| Artist display name | `canonicalArtistName` — de-shout, casing-only; an `EXACT` row takes MusicBrainz's case (#2317)                                                                                      | `artist/ArtistNormalizer.kt`, `enrichment/ArtistEnrichment.kt` |
| Promoter identity   | `canonicalPromoterName` — strip trailing descriptors, fold typos via `NAME_CORRECTIONS`                                                                                             | `promoter/PromoterNormalizer.kt`                               |
| De-shouting         | `deshoutWord` and the `ACRONYMS` it keeps in capitals, shared by both of the above                                                                                                  | `common/NameCasing.kt`                                         |
| Event title casing  | `ActTitleCasing` — a title in capitals that is a billed act takes the stored artist name (#4425)                                                                                    | `importing/ActTitleCasing.kt`                                  |
| Non-artist titles   | `isNonArtistName` (`NON_ARTIST_NAMES` denylist), `stripArtistSuffix`                                                                                                                | `scraper/NonArtistNames.kt`, `scraper/ArtistNameCleanup.kt`    |
| Act name at sync    | `stripArtistSuffix` + `isNonArtistName` once more on every line-up entry (#301)                                                                                                     | `importing/ArtistAssociationSync`                              |
| Series tail at sync | `unglueSeriesTails` — the head, when it is already an `EXACT` MusicBrainz row (#302)                                                                                                | `importing/ArtistAssociationSync`                              |
| Promoter co-billing | `splitCoBilledPromoter` — split at a spaced `&` when one side is a stored promoter (#4323), at a spaced `×` always (#4917), unless a name correction names the whole credit (#4916) | `importing/PromoterAssociationSync`                            |
| Title-as-headliner  | `buildArtistsForEventType` / `buildArtistList`                                                                                                                                      | `scraper/ArtistNameMapping.kt`                                 |
| Genre tags          | `GenreNormalizer` — synonym map + `NON_GENRE_TOKENS` stop-list + `looksLikeGenre` gate                                                                                              | `genretag/GenreNormalizer.kt`                                  |

This is sound, cheap, and fast — and it should stay the first pass. But it has three _structural_ weaknesses that adding more curated entries will never
resolve:

1. **It is reactive.** Every mechanism catches only a value we saw before. The phrasings give it away: "handled
   case-by-case as they surface", "new ones need an entry", "slip through until denylisted". Newly-seen bad data
   lands in the DB first, and is corrected later, if ever.
2. **The feedback loop is only partly closed.** Artist-less concerts, `OTHER`-typed events and the sync gate's
   refusals reach the worklist. The dropped non-genre tokens reach it too, except a word on the `NON_GENRE_TOKENS`
   stop list (#5030). The curated lists still grow only when someone reads that worklist.
3. **There is measurement and no gate.** `de.norm.events.dataquality` holds the numbers per source, with a `data_quality_snapshot` history. A trend is
   visible. Since #2604 a regressed metric sets off an alert, but nothing stops the import that caused it.

The first measurement, against staging's 3,409 events, found **3.5%** of concerts without an artist (74 of 2,128). Title-as-headliner extraction
runs in 96 scrapers.

Each metric has two shares. The raw share is what a visitor sees. The unexplained share leaves out each source whose accepted limitations declare
the field (#5002). The venue does not publish that field, so no fix of ours can change that part. Production on 2026-11-14, 13,062 events:

| Metric                  | Raw            | Unexplained   | Of which `manual` |
| ----------------------- | -------------- | ------------- | ----------------- |
| `missingPromoter`       | 10,510 (80.5%) | 1,765 (13.5%) | 635               |
| `missingGenre`          | 9,105 (69.7%)  | 800 (6.1%)    | 553               |
| `missingPrice`          | 6,821 (52.2%)  | 1,092 (8.4%)  | 524               |
| `missingStartTime`      | 882 (6.8%)     | 260 (2.0%)    | 220               |
| `concertsWithoutArtist` | 558 (4.3%)     | 186 (1.4%)    | 45                |
| `eventsTypedOther`      | 234 (1.8%)     | 116 (0.9%)    | 20                |

The `missingPrice` row is from before a source with both `PRICE_BOX_OFFICE` and `PRICE_PRESALE` declared counted as excused. That rule takes at
least 439 more events out of the unexplained count: 277 at BKA Theater and 162 at Renaissance-Theater. `manual` has no source, so nothing excuses
its events. `GET /api/admin/data-quality` gives both shares, and the `data_quality_unexplained` gauge gives the unexplained counts per source.

**The order-of-magnitude gap between the estimate and the measurement is the point of §1.3**, not a footnote to it.
This document asserted ~40% in prose, that figure survived unchallenged into planning, and the first thing an actual
query did was refute it. A strategy whose headline problem is ten times smaller than stated prioritises the wrong
pillar. That is precisely the argument for measuring first.

## 2. What data-quality issues _are_ — a shared taxonomy

Before fixing anything we need a shared vocabulary for _what kind_ of wrong a value is and _where_ it was introduced. Two axes.

### 2.1 By quality dimension (DAMA-DMBOK)

The industry-standard dimensions, mapped to our data. This vocabulary is the backbone of the Pillar 1 metrics.

| Dimension                 | Meaning                                       | In our data                                                                        |
| ------------------------- | --------------------------------------------- | ---------------------------------------------------------------------------------- |
| **Completeness**          | expected value is present                     | missing headliner, genre, promoter, price, start time                              |
| **Validity / Conformity** | value matches the expected type/format/domain | `eventType = OTHER`, malformed date/time, price-parse failure, URL double-encoding |
| **Accuracy**              | value is the _correct_ real-world fact        | non-artist title stored as an artist, wrong promoter, festival-day mislabel        |
| **Consistency**           | the same fact is represented one way          | one act/promoter spelled many ways (ALL-CAPS vs mixed case)                        |
| **Uniqueness**            | no unintended duplicates                      | duplicate events, fragmented artist/promoter rows                                  |
| **Timeliness**            | data reflects the current world               | stale past events, first-page-only, year inferred from weekday                     |

### 2.2 By stage introduced

_Where_ a defect enters decides _where_ it can be fixed — and whether it's even fixable on our side.

| Stage                 | Failure mode                                    | Example                                                            |
| --------------------- | ----------------------------------------------- | ------------------------------------------------------------------ |
| **Source**            | site is ambiguous / incomplete / stale          | Badehaus exposes no artist field; Roadrunner leaves past events up |
| **Fetch**             | 404, JS-rendered, cookie-wall, dead link        | `%`-encoded Arabic-slug 404; JS-only venues unimportable           |
| **Parse / extract**   | wrong or fragile selector, positional fallback  | Cassiopeia `._5` / `._8` positional fallbacks                      |
| **Normalize / map**   | over- or under-normalization (the reactive gap) | `MUNA → Muna`; a new non-artist title slips through                |
| **Entity resolution** | fragmentation or false merge                    | promoter variants; case-insensitive slug collisions                |

### 2.3 Prioritization: Impact × Prevalence × Fixability

Not every issue is worth chasing. Rank by three factors:

- **Impact** — 🔴 user-visible wrong/missing · 🟠 data-quality noise · 🟢 cosmetic/edge case.
- **Prevalence** — how many rows are affected. _This is exactly what Pillar 1 measures_ — which is why we measure before we fix.
- **Fixability** — deterministic rule (cheap) · curated entry (human) · needs a classifier (AI) · source-limited (accept & document). **Fixability sequences the
  pillars.**

Applied to the current catalogue:

| Rank | Issue                             | Dimension    | Impact | Prevalence   | Fix path                                               |
| ---- | --------------------------------- | ------------ | ------ | ------------ | ------------------------------------------------------ |
| 1    | Missing headliner                 | Completeness | 🔴     | 3.5%         | Deterministic — **Pillar 3, done**                     |
| 2    | `eventType = OTHER`               | Validity     | 🟠     | high         | Measure → heuristic / AI (Pillar 4)                    |
| 3    | Non-artist title as artist        | Accuracy     | 🟠     | low          | Classifier (Pillar 4) + curation queue                 |
| 4    | Promoter/artist residual variants | Consistency  | 🟠     | low          | Promoters: done by review (#328); artists: curated map |
| 5    | Missing price / time / promoter   | Completeness | 🟠🟢   | source-bound | Mostly _accept & document_ — low ROI                   |

The lesson: deterministic-and-ready work goes first, as the headliner extraction did. Classifier-needed work waits
for Pillar 4. A source-limited item is _accepted_, not chased.

Row 4 is settled for promoters. A person read every row against the promoter's own site
(`docs/promoters/REVIEWED.tsv`). `PromoterNormalizer.NAME_CORRECTIONS` pins the spellings. Data migrations merged the
rows that existed (V023 onward). `OrphanPromoterSweep` deletes a row that no event credits, so a correction leaves
no public row behind. `promoter.reviewed_at` marks the rows a person read. So "a promoter minted since
the review" is a query (`reviewed_at IS NULL`, or `scripts/promoter-duplicates.py --unreviewed`), not a hunt, and
`/data-quality-audit` reports it as one. Artists still wait for the curated map.

## 3. Principles

- **Deterministic-first, model-second.** Curated rules are fast, free, and auditable — keep them as the first pass. Escalate to AI only for the long tail they
  cannot cover (Pillar 4).
- **Measure before you change.** No normalizer change ships without a baseline number and a golden test that would catch its regression.
- **Close the loop.** Every value the pipeline drops or can't classify becomes a visible curation item, not a silent log line.
- **Preserve the raw.** Normalization is additive — the raw scraped text stays on the event (as `genre` already does), so re-processing is always possible.
- **Fix at the boundary, backfill separately.** New imports are corrected at the mapping boundary. An
  already-persisted bad row is recovered by an explicit backfill pass, never by silently mutating on read.

## 4. Tooling: patterns, not platforms

Our problem is **ingestion / extraction quality plus entity resolution** (an MDM / data-stewardship shape), _not_ warehouse analytics DQ. That rules out most of
the well-known tooling at our scale (~hundreds of events) and stack (reactive Kotlin, operational Postgres):

| Tool                                  | What it is                                    | Verdict                                                                     |
| ------------------------------------- | --------------------------------------------- | --------------------------------------------------------------------------- |
| Great Expectations / Soda             | Python declarative "expectations" + data docs | Great _pattern_, wrong runtime (Python, batch)                              |
| dbt tests                             | SQL tests in a warehouse                      | Wrong shape — we have operational Postgres, not a warehouse                 |
| AWS Deequ / PyDeequ                   | JVM "unit tests for data"                     | Closest JVM fit, but a Spark dependency is massive overkill here            |
| Apache Griffin / Monte Carlo / Bigeye | Big-data DQ / observability SaaS              | Enterprise overkill                                                         |
| OpenRefine                            | interactive cleaning + clustering for dedup   | Not adopted — but its clustering UX is the reference for our curation queue |

**Decision: don't adopt a DQ platform — adopt its patterns natively.** We already have the pieces (Jakarta Bean Validation, Kotest, a clean mapping boundary,
the canonicalizers). Borrow three ideas:

1. **Declarative expectations** — express quality rules as data/config, not scattered `if`s.
2. **DQ-dimensions taxonomy** (§2.1) — for categorizing and reporting.
3. **Quality-as-observability** — track metrics _over time_, not just a snapshot.

For **dashboards and trends**, use an existing tool and do not build a bespoke UI.

- **The dashboard is OpenObserve** ([ADR-015](adr/ADR-015_OBSERVABILITY_STACK.md)). The importer exports the
  `data_quality{source,metric}` gauge through Micrometer and its Actuator. `deploy/dashboards/gen_dashboard.py`
  generates the _Data quality_ tab of the _Is it healthy?_ dashboard. The tab shows each metric per source and over time.
- **The trend is the history of the gauge in OpenObserve.** The 03:00 snapshot writes the gauge once a day. Thus a
  window of a week or more shows a trend.
- **The `data_quality_snapshot` table keeps the same numbers in Postgres.** OpenObserve cannot read it. No BI tool
  reads it at this time. Use SQL for a question that the gauge history cannot answer.

See the Pillar 1 plan for how the metrics are exposed.

## 5. The four pillars

Ordered deliberately: get a baseline and a safety net _before_ changing extraction.

### Pillar 1 — Measure (make quality visible) 🟢 low effort, unblocks the rest

The keystone. Everything else is judged against these numbers.

- **Data-quality report.** A `GET /api/admin/data-quality` endpoint, plus a scheduled summary log and Micrometer
  gauges. Per event source it reports concerts with no artist, events typed `OTHER`, and events missing genre,
  promoter, price or start time. It also reports titles that look like non-artist names and are still stored as
  artists. A last metric counts events whose source has no copyright position yet. A Christmas market has the type
  `OTHER`, no start time and no genre on purpose (#4972). The report, the snapshot and the worklist do not count it in
  these three metrics. All other metrics count it (#5038).
- **Curation queue (API-first).** Promote the existing drop and degrade signals into an explicit, queryable **worklist
  endpoint** — `Dropping non-genre token`, artist-less events, detail-fetch fallbacks. That is the raw material for
  growing `NON_ARTIST_NAMES`, `NAME_CORRECTIONS` and the genre synonym map. A steward acts on the worklist in
  `events-admin` ([ADR-045](adr/ADR-045_ADMIN_FRONTEND_IS_A_LOCAL_APP.md)). Its event editor saves through
  `PUT /api/admin/events/{id}`.
  The operator can also mark a row correct as it is. The row then leaves the worklist until a value that the check
  flagged changes ([ADR-052](adr/ADR-052_A_WORKLIST_DISMISSAL_ENDS_WHEN_THE_FLAGGED_VALUE_CHANGES.md)). The report
  counts do not change.

_Exit criterion:_ a per-source number for each headline metric, chartable in an external tool (§4). Pillars 3–4 are
then judged by whether those numbers move.

_Shipped 2026-08-19_ as `de.norm.events.dataquality` in `events-importer`, closing
[#319](https://github.com/enorm-labs/event-junkie/issues/319). Three definitions were settled in the build and are
worth knowing before reading a number:

- **`missingPrice` excludes a free event and a `price_note`-only one.** Neither is missing a price. Both state one.
- **The worklist returns a lean projection, not an `EventResponse`.** Assembling one resolves artists, promoters and
  genre tags per event — three extra round-trips to attach associations to events selected _because they lack them_.
  `WorklistEntryResponse` carries what a steward needs to decide whether to open something: when it is, where it is,
  and what it is called.
- **A source id that does not resolve gets its own `unresolved-source-<id>` label**, not `manual`.
  `ON DELETE SET NULL` means it should not happen. Folding it into `manual` would attribute a deleted source's events
  to hand curation, and nobody would question that number.

**`unreviewedLicence` joined the pillar on 2026-08-28, and it is the odd one out.**
[#283](https://github.com/enorm-labs/event-junkie/issues/283) added a per-source copyright position. This metric counts
the events whose source has none yet.

Every other metric here measures data a venue published and we mishandled. This one measures work of ours that nobody
did yet. It lives here anyway, for two reasons. A second reporting mechanism for one number is worse than a slightly
wider definition of the pillar. And [#790](https://github.com/enorm-labs/event-junkie/issues/790) showed the cost of an
evidence gap that nothing counts: three of eighty importers recorded a `robots.txt` check, and nobody noticed the rest.

**It counts events and not sources**, which makes it comparable with its neighbours and is the more useful number. A
source with 200 unreviewed events is a different finding from one with 2. Events created by hand have no source, so
they are excluded rather than counted as unreviewed.

`?issue=unreviewedLicence` also works on the worklist endpoint, because the predicate lives on the enum. That answers
"which events am I about to affect" before a review sets a source to `PROHIBITED`.

**`imageRefused` counts only upcoming events, and it reads the image cache.** It lists each event that shows no image
because the image fetch refused the venue's. An event whose refused URL still has an older copy shows that copy, so it is
not counted. Each entry names the cause as a flag, such as `IMAGE_TOO_LARGE`, with the text of the refusal
([#7294](https://github.com/enorm-labs/event-junkie/issues/7294)).

### Pillar 2 — Prevent (stop regressions) 🟠 medium effort, low risk

- **Golden fixture tests.** Freeze real scraped HTML snippets whose current output is correct (`THE BUTLERS - 40 YEARS … → The Butlers`,
  `GREEN LUNG → Green Lung`,
  `Tango or NonTango → Tango`) so a normalizer tweak that breaks them fails CI. These become the regression net for all four normalizers.
- **Validation gate at the sync boundary.** `AssociationSyncService` keeps five kinds of value out of an event:
    - an artist name that slugs to nothing
    - a name that `isNonArtistName` refuses
    - a title-derived name that the event also credits as its promoter, when MusicBrainz does not confirm it as an act
    - a genre that repeats the event title
    - a word in the genre field that names no genre, from `GenreNormalizer`

    The gate records each value in `event_quality_flag`. `?issue=flaggedAtImport` on the worklist lists these
    events, and each entry names the kind and the value. Each import replaces the flags of the events that it imports, so
    a fixed value leaves the queue.

- **Regression gate** ([#2604](https://github.com/enorm-labs/event-junkie/issues/2604)). After the 03:00 snapshot,
  `DataQualityRegressionCheck` compares the share of each `QualityIssue` per source with its median over the seven
  days before, from `data_quality_snapshot`. The check needs at least ten events and three days of history. A share more
  than ten points worse logs a WARN and sets `data_quality_regression{source,metric}` to 1. The share must also count
  at least three more events than the median share gives for today's events. At 13 events, two new gaps pass the ten
  points, so the check writes an INFO line for them and no WARN (#4794). The
  `ej-data-quality-regression` alert fires on it. At start, the importer sets the gauge again from today's stored rows and
  logs no WARN (#3223). Before the 03:00 snapshot, a restart leaves the gauge empty until 03:00. For `flaggedAtImport`, the check counts only the flags that kept a
  value out of an event. A review flag such as `UNCERTAIN_PARTY_FEATURE` removes nothing, so the check ignores it. The
  snapshot stores this count as `flaggedAtImportKeptOut` (#3148). The check skips a metric when the source declares its
  field in `VenueLimitations` (#3195). `missingStartTime` maps to `START_TIME`, `missingGenre` to `GENRE`, `missingPromoter`
  to `PROMOTERS`, `concertsWithoutArtist` to `ARTISTS` and `eventsTypedOther` to `EVENT_TYPE`. `missingPrice` maps to
  `PRICE`, or to `PRICE_BOX_OFFICE` and `PRICE_PRESALE` together (#5002). One of the two alone does not count. A partial declaration also counts.
  The report's unexplained shares use the same rule, through `DataQualityRegressionCheck.excuses`. The snapshot and the report keep these series, and the
  check writes an INFO line instead of the WARN. For `missingPrice`, the check counts only the events that start in the next 30 days, today included. A far-ahead night rarely has a presale yet, so the share of all events moves with the venue's planning horizon. The snapshot stores this count as `missingPriceUpcoming`, and its `totalEvents` holds the events of the window. The ten-event minimum counts these events. The `missingPrice` series keeps every event for the dashboard (#4420). The check never judges `titleDerivedSingletons` and `titleDerivedUnmatched`, because each is a queue for `/musicbrainz-review` and not a defect count (#3314). It never judges `imageRefused` either: one dead image URL on a recurring night moves a small venue past the threshold (#7294). The snapshot and the worklist keep all three. The other metrics are always judged. The table is the baseline, so nobody maintains one. There is no CI
  gate on fixtures: the golden tests of each scraper already fail on changed output.

### Pillar 3 — Fix (recover missing / bad data) 🔴 highest user-visible payoff

- **Title-as-headliner extraction** ([issue #321](https://github.com/enorm-labs/event-junkie/issues/321)). `buildArtistsForEventType` and
  `headlinersFromTitle` take the headliner from the title in 96 scrapers. `isNonArtistName` and `stripArtistSuffix`
  guard against non-artist titles. §1 measures what is left: 3.5% of concerts carry no artist.
- **One backfill pass** over the existing rows, done under [#1632](https://github.com/enorm-labs/event-junkie/issues/1632). On 2026-09-21 it force-imported
  all 86 sources on production, and the artist rows went from 4,933 to 5,006. Upcoming rows re-import every
  day. Slug-keyed data migrations repair past rows.

### Pillar 4 — Systematize (escape the curated-list treadmill) 🔵 biggest lever

The general answer to weakness #1. An **LLM-assisted enrichment stage that runs _after_ the deterministic
normalizers**, handling only the long tail they cannot. That tail is title → artist extraction, event-type validation,
genre and missing-field enrichment, and bad-value correction for artist and promoter names.

- Deterministic rules stay the fast, free, first pass. The model is the fallback, not the front door.
- Human-in-the-loop. A steward confirms or rejects model output on the _Suggested fixes_ page of `events-admin`. A
  confirmed correction that applies to a pattern goes into the curated vocabulary by pull request. A correction for
  one row is a hand edit that pins its field ([ADR-042](adr/ADR-042_CURATED_VOCABULARIES_STAY_IN_CODE.md)).
- **[ADR-041](adr/ADR-041_AI_ASSISTED_DATA_QUALITY.md) decides the model.** Every step calls the hosted Claude model
  through Spring AI, Haiku by default. The model only suggests. An item cap per run and a monthly workspace limit
  bound the cost.
- **The event-classification check** (`EventClassificationCheck`, [#3241](https://github.com/enorm-labs/event-junkie/issues/3241))
  is the first check that writes suggestions. An event is a candidate when one of these is true:
    - Its type is `OTHER`.
    - It has a title-derived artist that `titleDerivedUnmatched` or `titleDerivedSingletons` lists.
    - It has a description, and no start time or no price.
    - It has an `UNCERTAIN_PARTY_FEATURE` flag.

    MusicBrainz goes first (ADR-031). A part of a longer title that names an `EXACT` artist outside the lineup becomes
    a suggestion with no model. A title of one part goes to the model, because "ELVIS" matches and is a production.
    Then one model call per event returns the type, the acts in the title and a verdict on each uncertain cue. It also
    returns a start time and prices from the text. Each answer quotes its evidence. The check drops an answer whose
    quote is not in the event's text, or whose value is outside the vocabulary. It also drops an answer whose
    confidence is below the floor of its field. The floor is 0.8 for the type, 0.85 for the acts, and 0.7 for the other
    fields ([#2997](https://github.com/enorm-labs/event-junkie/issues/2997), [#7196](https://github.com/enorm-labs/event-junkie/issues/7196)). It drops an act when the next
    word of the title is capitalised and is not a tour suffix. It removes a title-derived artist only on evidence beyond the title. Each
    field that differs from the stored value becomes one `event_suggestion` row with `check_name = event-classification`.
    The fields are `eventType`, `extraEventTypes`, `artists`, `features`, `startTime`, `pricePresale` and `priceBoxOffice`.
    An `extraEventTypes` row holds the full new set of extra types, such as `COMEDY` on a `SHOW` with comedians
    ([#6763](https://github.com/enorm-labs/event-junkie/issues/6763)). It never holds the primary type or `OTHER`, and it
    has the floor of the type. The check
    proposes no type against a type that the venue stated. The type is stated when the row is not a fallback and its
    source has at least one fallback row ([#3607](https://github.com/enorm-labs/event-junkie/issues/3607)). Only a
    scraper that tells a stated type from its own default writes fallback rows (ADR-039). A type of `OTHER` always gets
    a proposal. The check proposes no change between `COMEDY` and `SHOW` at any venue, because the venue's own genre
    decides ([#3658](https://github.com/enorm-labs/event-junkie/issues/3658)). It stores no suggestion that a person
    dismissed on another date of the show: the same venue, title, field and proposed value. It also stores no
    suggestion that is open with the same stored value on another upcoming date. A person decides a show once ([#4736](https://github.com/enorm-labs/event-junkie/issues/4736)). A dismissal closes the open twins on
    the other dates. An acceptance in the admin app saves the value on each other date that holds the same stored
    value. The check never writes to `event`. `event_classification_check` keeps a hash of the title, subtitle and description, and the
    check skips an event whose text did not change since its last answer. `app.data-quality.classification.enabled`
    switches it on. It is off by default.

- **The flyer-lineup check** (`FlyerLineupCheck`, [#5048](https://github.com/enorm-labs/event-junkie/issues/5048),
  [ADR-059](adr/ADR-059_THE_DATA_QUALITY_CHECK_READS_STORED_FLYERS.md)) runs after the classification check in the
  same nightly pass. It reads the stored flyer of a scheduled, upcoming party, concert or festival with no act, at a
  source in `app.data-quality.flyer.sources`. The model copies the flyer's text and returns the acts, the start
  time and the doors time. Each value and each evidence passage must occur in that text, and the text must
  name the event's day. The check writes `artists`, `startTime` and `doorsTime` rows with
  `check_name = flyer-lineup`. `event_flyer_check` keeps the image hash, so a flyer is read once. A withheld image is never read. `app.data-quality.flyer.enabled` switches it on,
  beside the classification check, whose key and monthly budget it shares. It is off by default.

    A nightly pass runs the check at 04:00 UTC, after the 03:00 snapshot
    ([#2996](https://github.com/enorm-labs/event-junkie/issues/2996)). The pass takes the sources with a
    `data_quality_regression` first. Then it takes the sources with the most candidates that need a model call. A
    candidate needs a call when the check never answered it, or when its text changed after the last answer. A source
    gets at most a tenth of `max-per-run` in one turn. Then the pass goes to the next source. A source that still has
    candidates goes back to the end of the queue
    ([#5236](https://github.com/enorm-labs/event-junkie/issues/5236)). In each source the pass reads only upcoming
    events, soonest first. `app.scheduling.enabled=false` stops the pass, as it stops every scheduled job.
    An operator can also start the check by hand. `POST /api/admin/data-quality/check/event/{id}` checks one event and
    answers with the result. `POST /api/admin/data-quality/check/source/{slug}` starts a run in the background and
    answers `202`. Both kinds of run share one runner, so a second start answers `409` while a run is going. The
    importer log has the start, the result per source and a failure of each run.

    Two limits stop the spending. `max-per-run` caps the model calls of one run, and of the whole nightly pass.
    `monthly-token-budget` caps the input and output tokens of one calendar month in UTC. `event_classification_usage`
    keeps that count, so a restart does not reset it. At the budget, every run stops before its next model call. The
    Anthropic workspace limit of ADR-041 stays the backstop. The _Data quality_ tab of the dashboard charts the
    suggestions per field and the tokens of the month.
    [#2997](https://github.com/enorm-labs/event-junkie/issues/2997) measures the false-positive rate per field.

- **The review** ([#346](https://github.com/enorm-labs/event-junkie/issues/346)) is the _Suggested fixes_ page of
  `events-admin`. It lists the open suggestions with the stored value, the proposed value and the evidence. Accept
  writes the proposed value with `PUT /api/admin/events/{id}`, which pins the field. Then it calls
  `POST /api/admin/data-quality/suggestions/{id}/accept`. That route sets the status to `ACCEPTED` and writes no event
  field. Reject calls `POST /api/admin/data-quality/suggestions/{id}/dismiss`. An accepted `artists` value uses the
  artist of each name, and creates the artist when none has that name. An accepted `features` value goes to
  `PUT /api/admin/events/{id}/features` as the full set. Accept refuses it when the stored features changed since
  the check ran.

## 6. Decisions

The decisions that shape the pillars, and where each is recorded.

- **Curated-vocabulary storage — decided: code.** The vocabularies stay in Kotlin, and a hand edit pins its field on
  that row ([ADR-042](adr/ADR-042_CURATED_VOCABULARIES_STAY_IN_CODE.md)).
- **Fix / curation surface — `events-admin`.** The DQ work provides the _signal_: the report, the worklist and the
  suggestions. `events-admin` is the _fix surface_ ([ADR-045](adr/ADR-045_ADMIN_FRONTEND_IS_A_LOCAL_APP.md)). It
  writes through the admin API, so Swagger and the `.http` files still work. Do not build a second admin app.
- **Dashboard — an existing tool, not a bespoke UI** (§4). The _Data quality_ tab of the OpenObserve dashboard
  charts the metrics. The `data_quality_snapshot` table keeps them for SQL.

## 7. Sequencing

1. **Pillar 1** — data-quality report + worklist endpoints. Fast, low-risk, and it baselines everything after it.
2. **Pillar 2** — golden fixture tests + boundary validation gate. The safety net that de-risks touching the normalizers.
3. **Pillar 3** — title-as-headliner extraction + backfill. The highest immediate user-visible gain, and safe once
   Pillar 2 exists.
4. **Pillar 4** — AI-assisted enrichment + steward review. The largest lever and the most effort. Decided by ADR-041
   (the model) and ADR-042 (the vocabulary and the pin).

## 8. Success metrics

Tracked via the Pillar 1 report, per source and overall, and charted over time in an external tool (§4):

- **Concert headliner coverage** — % of `CONCERT` events with ≥1 artist. The measured baseline is **96.5%** (§1), not
  the ~60% this section carried before anything was counted.
- **Event-type classification** — % of events _not_ typed `OTHER`.
- **Field completeness** — % with genre / promoter / price where the source exposes them.
- **Curation-queue burn-down** — dropped/flagged items reviewed vs. outstanding.

## 9. How this maps to the backlog

The four pillars are issues [#319](https://github.com/enorm-labs/event-junkie/issues/319) (Measure),
[#320](https://github.com/enorm-labs/event-junkie/issues/320) (Prevent), [#321](https://github.com/enorm-labs/event-junkie/issues/321) (Fix) and
[#322](https://github.com/enorm-labs/event-junkie/issues/322) (Systematize). The admin review frontend and imports-status dashboard are
[#340](https://github.com/enorm-labs/event-junkie/issues/340) and its sub-issues. The data-quality panels in the OpenObserve dashboard (§4)
are [#386](https://github.com/enorm-labs/event-junkie/issues/386). This doc is the _why and in what order_, and the
issues are the _what_.
