# Data Model

The domain model: what is stored, and how the pieces relate. It exists to capture music events scraped from Berlin venue websites — every source is listed in
[EVENT_DATA_SOURCES.md](EVENT_DATA_SOURCES.md).

## The short version

An `event` belongs to one `venue` and links to `artist`, `promoter` and `genre_tag` through join tables.
`event.sourceId` is what makes imports idempotent — an upsert keyed on it, not on the title. `event_source` holds the
per-venue import configuration and the conditional-request headers (ETag, Last-Modified) that let an unchanged one-page
source cost one 304. It also holds the licence status that decides whether an event's description and image are served.

**Everything lives in the `events` schema, never `public`.** The name comes from the `EVENTS_SCHEMA` constant in
`events-core`, not from a YAML property. See [ADR-004](adr/ADR-004_DEDICATED_DATABASE_SCHEMA.md) and
[.github/instructions/architecture.instructions.md](../.github/instructions/architecture.instructions.md). Migrations
are owned by the importer ([ADR-005](adr/ADR-005_MIGRATIONS_OWNED_BY_IMPORTER.md)). Two more schemas hold what the BFF
writes: `accounts`, the visitor accounts ([ADR-053](adr/ADR-053_VISITORS_SIGN_IN_BY_EMAIL_LINK_IN_THE_BFF.md)), and
`counters`, the aggregate views and clicks (#482). This document describes `events` only.

## Class Diagram

**This diagram is generated from the domain classes in `events-core`.** Do not edit it by hand. `DomainClassDiagramTest` writes it and the backend build
fails when it stops matching. Rewrite it with `./gradlew :events-core:updateDataModelDiagram`.

<!-- generated: domain class diagram -->

```mermaid
classDiagram
    direction LR

    class Venue {
        Long? id
        String name
        String slug
        String? address
        String city
        String? postalCode
        String? district
        BigDecimal? latitude
        BigDecimal? longitude
        String? websiteUrl
        String? instagramUrl
        String? facebookUrl
        String? imageUrl
        String? imageAttribution
        String? imageLicenceId
        String? imageSourceUrl
        String? description
        String? descriptionLanguage
        String? descriptionAlt
        String? descriptionAltLanguage
        List venueTypes
        Int? capacity
        String? sizeClass
        List programmeFamilies
        List programmeEventTypes
        String? programmeUrl
        Instant? reviewedAt
        Instant? programmeCheckedAt
        LocalDate? closedOn
        Instant? createdAt
        Instant? updatedAt
    }

    class Artist {
        Long? id
        String name
        String slug
        String? description
        String? descriptionLanguage
        String? descriptionAttribution
        String? descriptionLicenceId
        String? descriptionSourceUrl
        String? descriptionAlt
        String? descriptionAltLanguage
        String? descriptionAltAttribution
        String? descriptionAltLicenceId
        String? descriptionAltSourceUrl
        String? descriptionAltOrigin
        String? imageUrl
        String? imageAttribution
        String? imageLicenceId
        String? imageSourceUrl
        String? websiteUrl
        String? facebookUrl
        String? instagramUrl
        String? youtubeUrl
        String? bandcampUrl
        String? soundcloudUrl
        String? discogsUrl
        String? wikidataUrl
        String? residentAdvisorUrl
        String? spotifyUrl
        String? deezerUrl
        ArtistType? artistType
        String? founded
        String? foundedIn
        String? country
        String? musicbrainzId
        MusicBrainzMatch musicbrainzMatch
        Instant? musicbrainzCheckedAt
        Instant? musicbrainzEnrichedAt
        Long? discogsId
        DiscogsMatch discogsMatch
        Instant? discogsCheckedAt
        Boolean namePinned
        Instant? createdAt
        Instant? updatedAt
    }

    class Promoter {
        Long? id
        String name
        String slug
        String? websiteUrl
        String? instagramUrl
        String? imageUrl
        String? imageAttribution
        String? imageLicenceId
        String? imageSourceUrl
        String? description
        String? descriptionLanguage
        String? descriptionAlt
        String? descriptionAltLanguage
        String? kind
        Instant? reviewedAt
        Instant? createdAt
        Instant? updatedAt
    }

    class GenreTag {
        Long? id
        String name
        String slug
        GenreFamily? family
        Instant? createdAt
        Instant? updatedAt
    }

    class ArtistType {
        <<enumeration>>
        PERSON
        GROUP
        ORCHESTRA
        CHOIR
        OTHER
    }

    class MusicBrainzMatch {
        <<enumeration>>
        EXACT
        AMBIGUOUS
        NONE
        UNCHECKED
    }

    class DiscogsMatch {
        <<enumeration>>
        EXACT
        AMBIGUOUS
        NONE
        UNCHECKED
    }

    class GenreFamily {
        <<enumeration>>
        ELECTRONIC
        HIP_HOP
        POP
        ROCK
        PUNK
        METAL
        WAVE
        SOUL_FUNK
        JAZZ_BLUES
        FOLK
        LATIN_WORLD
        CLASSICAL
        CHARTS
    }

    Artist --> ArtistType: artistType
    Artist --> MusicBrainzMatch: musicbrainzMatch
    Artist --> DiscogsMatch: discogsMatch
    GenreTag --> GenreFamily: family
```

<!-- /generated: domain class diagram -->

Domain classes are organized by feature in `events-core`:

```
de.norm.events
├── artist/
│   └── Artist.kt         (Artist, ArtistType, MusicBrainzMatch)
├── event/
│   ├── EventEnums.kt     (EventType, EventStatus, ArtistRole)
│   └── EventChangeField.kt
├── genretag/
│   ├── GenreTag.kt
│   └── GenreFamily.kt
├── licence/
│   └── SourceLicence.kt
├── promoter/
│   └── Promoter.kt
└── venue/
    └── Venue.kt
```

### What is generated, and what is not

The diagram shows the **domain classes**. The field tables below show the **database**. The two layers are separate by
[ADR-003](adr/ADR-003_ENTITY_DOMAIN_SEPARATION.md), and they do not always agree.

The `event` table is the example. It exists and both applications map it. The shared model has no `Event` class, so
the diagram draws none. **Where the two disagree, the table is right about the database**, because the column is what
exists. The diagram is right about what the shared code can pass around.

The tables are written by hand. They carry a description and an example for each column, and no generator writes those.

### How much of the code uses these classes

Less than the diagram suggests, and the difference is worth knowing before you add a field to one.

One caller uses all four. The importer's admin API round-trips each one through the pattern
[ADR-003](adr/ADR-003_ENTITY_DOMAIN_SEPARATION.md) describes: `Response.fromDomain(entity.toDomain())` in `VenueService`,
`ArtistService`, `PromoterService` and `GenreTagService`.

**The BFF uses none of them.** No file in `events-bff` declares a `toDomain` or a `fromDomain`. It reads its own
entities and builds its responses straight from them.

**The event path has no domain class at all.** The importer writes entities from `ScrapedEvent`. The BFF reads entities
and builds `EventResponse` with its own `LineupEntryResponse`. #1725 deleted the `Event` and `LineupEntry` classes that
nothing used. The two applications' `EventEntity` classes differ on purpose, so one shared class would fit neither side.

The same answer covers `genreTags`. The join table `event_genre_tag` exists and the public API returns the array on
every event. The shared model carries neither, and a property there would give the code nothing (#1717).

## Entities

### Venue

Represents a physical venue where music events take place (e.g. Astra Kulturhaus, Badehaus Berlin, SO36).

| Field                      | Type           | Nullable | Description                                                                                                                                                                                                                                                     | Example                                           |
| -------------------------- | -------------- | -------- | --------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | ------------------------------------------------- |
| `id`                       | `BIGINT`       | No       | Auto-generated primary key                                                                                                                                                                                                                                      | `42`                                              |
| `name`                     | `TEXT`         | No       | Display name of the venue                                                                                                                                                                                                                                       | `Astra Kulturhaus`                                |
| `slug`                     | `TEXT` (UQ)    | No       | URL-friendly identifier                                                                                                                                                                                                                                         | `astra-kulturhaus`                                |
| `address`                  | `TEXT`         | Yes      | Street address                                                                                                                                                                                                                                                  | `Revaler Str. 99`                                 |
| `city`                     | `TEXT`         | No       | City (defaults to `Berlin`)                                                                                                                                                                                                                                     | `Berlin`                                          |
| `postal_code`              | `TEXT`         | Yes      | Postal code                                                                                                                                                                                                                                                     | `10245`                                           |
| `district`                 | `TEXT`         | Yes      | One of the 23 pre-2001 Berlin districts or a zone-C town (`bernau`, `falkensee`, `hennigsdorf`, `kleinmachnow`, `koenigs-wusterhausen`, `ludwigsfelde`, `neuenhagen`, `oranienburg`, `potsdam`, `schoeneiche`, `werder`, `woltersdorf`), as a slug (V370 CHECK) | `kreuzberg`                                       |
| `latitude`                 | `DECIMAL(9,6)` | Yes      | Geographic latitude                                                                                                                                                                                                                                             | `52.507242`                                       |
| `longitude`                | `DECIMAL(9,6)` | Yes      | Geographic longitude                                                                                                                                                                                                                                            | `13.451803`                                       |
| `website_url`              | `TEXT`         | Yes      | Venue's official website                                                                                                                                                                                                                                        | `https://www.astra-berlin.de`                     |
| `instagram_url`            | `TEXT`         | Yes      | Instagram profile, a plain link entered by hand, never fetched                                                                                                                                                                                                  | `https://www.instagram.com/astra_kulturhaus/`     |
| `facebook_url`             | `TEXT`         | Yes      | Facebook page, a plain link entered by hand, never fetched                                                                                                                                                                                                      | `https://www.facebook.com/astrakulturhaus/`       |
| `image_url`                | `TEXT`         | Yes      | Venue logo or photo                                                                                                                                                                                                                                             | `https://example.com/astra.jpg`                   |
| `image_attribution`        | `TEXT`         | Yes      | Who to credit for `image_url`. Null exactly when `image_url` is                                                                                                                                                                                                 | `Photographer Name, via Wikimedia Commons`        |
| `image_licence_id`         | `TEXT`         | Yes      | SPDX identifier of the image licence                                                                                                                                                                                                                            | `CC-BY-SA-4.0`                                    |
| `image_source_url`         | `TEXT`         | Yes      | The image's description page                                                                                                                                                                                                                                    | `https://commons.wikimedia.org/wiki/File:…`       |
| `description`              | `TEXT`         | Yes      | Short prose description shown on the detail page                                                                                                                                                                                                                | `A former power plant turned techno institution…` |
| `description_language`     | `TEXT`         | Yes      | Language of `description`: `de` or `en`                                                                                                                                                                                                                         | `en`                                              |
| `description_alt`          | `TEXT`         | Yes      | The same text in the other language                                                                                                                                                                                                                             | `Ein früheres Kraftwerk…`                         |
| `description_alt_language` | `TEXT`         | Yes      | Language of `description_alt`                                                                                                                                                                                                                                   | `de`                                              |
| `venue_types`              | `TEXT[]`       | No       | `VenueType` slugs, curated by hand. Empty until curated                                                                                                                                                                                                         | `{live-venue,club}`                               |
| `capacity`                 | `INTEGER`      | Yes      | Visitors the largest room holds, as the venue publishes it                                                                                                                                                                                                      | `1500`                                            |
| `size_class`               | `TEXT`         | Yes      | `small`, `medium` or `large`, curated by hand where no capacity is published                                                                                                                                                                                    | `small`                                           |
| `programme_families`       | `TEXT[]`       | No       | `GenreFamily` slugs, derived from the venue's events                                                                                                                                                                                                            | `{rock,punk}`                                     |
| `programme_event_types`    | `TEXT[]`       | No       | `EventType` names, derived from the venue's events                                                                                                                                                                                                              | `{CONCERT,PARTY}`                                 |
| `programme_url`            | `TEXT`         | Yes      | Where a venue we do not import publishes its programme                                                                                                                                                                                                          | `https://ra.co/clubs/185172`                      |
| `reviewed_at`              | `TIMESTAMPTZ`  | Yes      | When a person last confirmed address, coordinates and opening                                                                                                                                                                                                   | `2026-10-06 18:00:00+00`                          |
| `programme_checked_at`     | `TIMESTAMPTZ`  | Yes      | When a person last read `programme_url` for new events                                                                                                                                                                                                          | `2026-10-12 09:00:00+00`                          |
| `closed_on`                | `DATE`         | Yes      | The last day the venue is open, when it closes for good                                                                                                                                                                                                         | `2026-10-31`                                      |
| `created_at`               | `TIMESTAMPTZ`  | No       | Record creation timestamp                                                                                                                                                                                                                                       |                                                   |
| `updated_at`               | `TIMESTAMPTZ`  | No       | Last modification timestamp                                                                                                                                                                                                                                     |                                                   |

**Venue types and capacity are curated. The programme columns are derived (#327).** An operator sets `venue_types` and
`capacity` through the admin API or a guarded data migration. A venue can have more than one type. `capacity` stays null
when the venue does not publish a figure. `size_class` stands in for it there: small holds up to 250, medium up to 999,
large 1000 or more (#7785). A check constraint refuses a class that contradicts a stored capacity, and the BFF returns the
class the capacity gives where one is set. `VenueProgrammeStore` writes the two `programme_*` columns after each import of
the venue, and `VenueProgrammeSweep` writes them for every venue each night. Do not write them by hand: the next pass
overwrites them.

**A venue with no `event_source` row and no event from today on is one we know but do not import (#2766).** No column
says so. The BFF derives `imported` from the source rows and the upcoming events. The state changes when an importer
lands, or when an Instagram draft or a hand edit adds an event (ADR-048). Such a venue has no upcoming events. Its page
links to `programme_url`, which is never fetched. A person sets `reviewed_at` through the admin API after confirming the
venue's facts. An import never sets it. The site check in `venue_site_check` reads it.

**A person enters the events of a venue we do not import by hand (#2993).** `GET /api/admin/venues/manual` lists every
open venue that no `event_source` row points at. The list leaves out a venue whose every event has the
`christmas-market` feature, because a square or a park has no programme (#5039). A venue with a `programme_url` stays. A venue with no event stays on the list. Each row carries `programme_checked_at` and the `created_at` of the
newest event at the venue. The list starts with the venues nobody checked, then the oldest check.
`PUT /api/admin/venues/{id}/programme-checked` sets `programme_checked_at` to now. A venue PUT keeps the column, and an
import never sets it. It is not `reviewed_at`: that column records the review of the venue's facts.

**A venue that closes for good keeps its row (ADR-046).** A person sets `closed_on`, the last day the venue is open,
through the admin API or a data migration. From the day after, the BFF venue list leaves the venue out unless the request
asks for `closed=true`. The page and the past events stay. A PUT without `closedOn` reopens the venue, because a PUT
replaces the row. A PATCH without `closedOn` keeps it (#7507).
An event source on the venue keeps importing until a person disables it with
`scripts/seed-sources.py --env <env> --disable <slug> --yes`.

The derivation reads the venue's events from 365 days back, plus all future events. Cancelled events do not count. A
value counts when it is on at least 15 % of those events and on at least 3 of them. The top three values are kept, most
frequent first. `OTHER` never counts as an event type. A family share counts only events that carry a genre family.
A venue whose importer declares a house genre always gets the families of that genre, and they come first. The
thresholds do not apply to them, because a short season can leave too few tagged events. The venue needs at least one
event in the window.

**Both descriptions are our own prose, in two languages (#1210).** The English was written by hand and read against
each venue in #1124. The German says the same thing and was read the same way. So there is no origin column and no
source hash here. On `event` those two columns exist because the second language can be a machine translation. Such a
text must be disclosed, and it goes stale when the venue rewrites the original. Neither applies to a venue. A
correction to one language must be carried to the other by hand.

### venue_character_tag (Side Table)

What a venue says about itself, beyond its type and its programme: its kind of space, its door and its access (#2379). One row per tag on a venue.

| Field        | Type          | Nullable | Description                                                   | Example                      |
| ------------ | ------------- | -------- | ------------------------------------------------------------- | ---------------------------- |
| `venue_id`   | `BIGINT` FK   | No       | References `venue.id`. Deleting the venue deletes its tags    | `42`                         |
| `tag`        | `TEXT`        | No       | `VenueCharacterTag` slug, such as `queer` or `awareness-team` | `queer`                      |
| `source_url` | `TEXT`        | No       | The venue's own page that states the tag                      | `https://www.so36.com/about` |
| `created_at` | `TIMESTAMPTZ` | No       | When the tag was set                                          |                              |

The primary key is `(venue_id, tag)`. A side table and not a `TEXT[]` beside `venue_types`, because a tag must carry its
source URL. **A tag goes on a venue only where the venue's own page states it.** A review, a listing or an impression is
not a source. A venue with an unclear page stays untagged. The admin API sets and removes tags under
`/api/admin/venues/{id}/character-tags`. `scripts/venue-character-tags.py` writes the reviewed rows from
`docs/venue-character-tags/PROPOSED.tsv`. There is no `open-air` tag, because the `open-air` venue type covers it.

### venue_site_check (Side Table)

The last monthly check of a venue without an importer (#2812). One row per venue, overwritten by each pass.

| Field                  | Type          | Nullable | Description                                                             | Example                    |
| ---------------------- | ------------- | -------- | ----------------------------------------------------------------------- | -------------------------- |
| `venue_id`             | `BIGINT` FK   | No       | References `venue.id`. Deleting the venue deletes its row               | `42`                       |
| `checked_at`           | `TIMESTAMPTZ` | No       | When the last pass checked the venue                                    |                            |
| `url`                  | `TEXT`        | Yes      | The URL that decided the outcome: the first failure, else the first OK  | `https://funkloch.berlin/` |
| `outcome`              | `TEXT`        | No       | `OK`, `HTTP`, `DNS`, `TLS`, `TIMEOUT`, `CONNECTION`, `OTHER`, `SKIPPED` | `DNS`                      |
| `http_status`          | `INTEGER`     | Yes      | The status of an `HTTP` outcome, or the 403 or 429 of a `SKIPPED` one   | `404`                      |
| `consecutive_failures` | `INTEGER`     | No       | Passes in a row that failed. `OK` resets it, `SKIPPED` leaves it        | `3`                        |
| `failing_since`        | `TIMESTAMPTZ` | Yes      | When the current run of failures began. Null while the site answers     |                            |

`VenueSiteCheckService` runs on the 1st of each month. It probes `website_url` and `programme_url` of every venue that
has no `event_source` and no `closed_on`. It uses the scraper's client, so `robots.txt` and the per-host throttle apply.
It never contacts Resident Advisor, Facebook, Instagram or Eventbrite: their terms forbid automated access (#356). Such a
link, a `robots.txt` disallow, or a 403 or 429 is `SKIPPED`. A skip is not a failure: it neither adds to nor ends the
run of failures. A 403 or 429 is bot protection or a rate limit refusing the client, not a dead site. The summary log
line counts these refusals apart from the other skips. Any other 4xx or 5xx, and a DNS, TLS, connection or timeout
fault, is a failure. Any URL that fails makes the venue fail.

**A dead site is not a closed venue.** A first or second failure in a row logs an `INFO` line that names the venue.
Three failures in a row log a `WARN` and put the venue on
`GET /api/admin/venues/needs-review`. A `reviewed_at` later than `failing_since` takes it off the list. The pass writes
neither `closed_on` nor `reviewed_at`: a person sets both. `POST /api/admin/venues/site-check` runs one pass now.

### transit_stop

The U-Bahn, S-Bahn and tram stations from VBB's GTFS feed, under CC BY 4.0 (#2724). One row per station that such a
line serves. No other table refers to it.

| Field          | Type           | Nullable | Description                                                      | Example                |
| -------------- | -------------- | -------- | ---------------------------------------------------------------- | ---------------------- |
| `gtfs_stop_id` | `TEXT` PK      | No       | The station's `stop_id` in the feed: the parent of its platforms | `de:11000:900120004`   |
| `name`         | `TEXT`         | No       | The name in the feed, less a trailing ` (Berlin)`                | `S+U Warschauer Str.`  |
| `latitude`     | `NUMERIC(9,6)` | No       | The station's latitude                                           | `52.505289`            |
| `longitude`    | `NUMERIC(9,6)` | No       | The station's longitude                                          | `13.449250`            |
| `lines`        | `TEXT[]`       | No       | The lines that stop here: S-Bahn, then U-Bahn, then tram         | `{S3,S5,S7,S75,U1,U3}` |
| `imported_at`  | `TIMESTAMPTZ`  | No       | When the import that wrote the row ran                           |                        |

`TransitStopImportService` runs at 04:45 UTC on the 2nd of January, April, July and October. It downloads the feed to
a temporary file and replaces every row in one transaction. A failed download, or a feed with fewer than 300 stations,
keeps the stored rows and logs `ERROR`. `ej-transit-stops-stale` alerts when no import replaced the rows in 95 days.
`POST /api/admin/transit-stops/import` runs one import now. The BFF computes the nearest stations of a venue per
request: up to three within 1,500 m on foot. The walk is the straight line times 1.3.

### Event

Core entity representing a single music event at a venue on a specific date.

| Field                  | Type            | Nullable | Description                                                                            | Example                                                    |
| ---------------------- | --------------- | -------- | -------------------------------------------------------------------------------------- | ---------------------------------------------------------- |
| `id`                   | `BIGINT`        | No       | Auto-generated primary key                                                             | `101`                                                      |
| `venue_id`             | `BIGINT` FK     | No       | References `venue.id`                                                                  | `42`                                                       |
| `room`                 | `TEXT`          | Yes      | The room the whole event is in, as the venue names it (#316)                           | `Saal`                                                     |
| `title`                | `TEXT`          | No       | Event headline                                                                         | `THE ADICTS`                                               |
| `subtitle`             | `TEXT`          | Yes      | Tour name or support acts line                                                         | `„Adios Amigos Tour 2026" + Support: MAID OF ACE + KAOS`   |
| `description`          | `TEXT`          | Yes      | Longer description / artist bio                                                        | `Formed in Ipswich in the late 1970s…`                     |
| `description_withheld` | `BOOLEAN`       | No       | The licence kept a description out; nothing of it is stored (#2130)                    | `false`                                                    |
| `event_type`           | `TEXT`          | No       | The primary event category (see `EventType` enum)                                      | `CONCERT`                                                  |
| `extra_event_types`    | `TEXT[]`        | No       | Further `EventType` names an operator or a source sets; the type filter matches them   | `{COMEDY}`                                                 |
| `spoken_languages`     | `TEXT[]`        | Yes      | What is said on stage: as the venue states it, or as an operator sets it (#6707)       | `{en}`                                                     |
| `subtitle_language`    | `TEXT`          | Yes      | The subtitles of a screening in the original version                                   | `de`                                                       |
| `status`               | `TEXT`          | No       | Scheduling status (see `EventStatus` enum, default `SCHEDULED`)                        | `SCHEDULED`                                                |
| `relocated_to`         | `TEXT`          | Yes      | Where a `RELOCATED` show moved to, as its note says (ADR-030)                          | `Hole44`                                                   |
| `relocated_on`         | `DATE`          | Yes      | The new date of a `RELOCATED` or `POSTPONED` show, as its note says (ADR-056)          | `2027-04-13`                                               |
| `slug`                 | `TEXT`          | No       | URL-friendly identifier                                                                | `2026-06-12-the-adicts`                                    |
| `event_date`           | `DATE`          | No       | Calendar date of the event                                                             | `2026-06-12`                                               |
| `doors_time`           | `TIME`          | Yes      | When doors open                                                                        | `19:00`                                                    |
| `start_time`           | `TIME`          | Yes      | When the show starts                                                                   | `20:00`                                                    |
| `end_date`             | `DATE`          | Yes      | Last day, only when the venue states one (ADR-029)                                     | `2026-06-15`                                               |
| `end_time`             | `TIME`          | Yes      | When it ends on `end_date`, never without `end_date`                                   | `10:00`                                                    |
| `image_url`            | `TEXT`          | Yes      | Event poster / flyer URL                                                               | `https://example.com/adicts-poster.jpg`                    |
| `image_withheld`       | `BOOLEAN`       | No       | The licence kept an image out (#2130)                                                  | `false`                                                    |
| `source_url`           | `TEXT`          | Yes      | Original URL on the venue website                                                      | `https://www.astra-berlin.de/events/2026-06-12-the-adicts` |
| `lineup_source_url`    | `TEXT`          | Yes      | The page the line-up came from, credited on the page (ADR-036)                         | `https://sisy.fan/events/from/25.09.2026/to/28.09.2026`    |
| `source_id`            | `TEXT` (UQ)     | No       | Unique import key for idempotent upserts                                               | `astra:2026-06-12-the-adicts`                              |
| `ticket_url`           | `TEXT`          | Yes      | External ticket shop URL (eventim, dice, etc.)                                         | `https://www.eventim.de/event/...`                         |
| `facebook_event_url`   | `TEXT`          | Yes      | Direct link to the Facebook event page                                                 | `https://fb.me/e/60JFqXAUr`                                |
| `genre`                | `TEXT`          | Yes      | Raw music genre/style text from the source venue (display only)                        | `Punk`                                                     |
| `price_presale`        | `DECIMAL(10,2)` | Yes      | Presale ticket price (Vorverkauf)                                                      | `38.00`                                                    |
| `price_box_office`     | `DECIMAL(10,2)` | Yes      | Box office price (Abendkasse); a tiered door stores its lowest tier                    | `45.00`                                                    |
| `price_currency`       | `TEXT`          | No       | ISO 4217 currency code (default EUR)                                                   | `EUR`                                                      |
| `price_note`           | `TEXT`          | Yes      | Free-form pricing info for non-standard pricing                                        | `donation 2-5€`                                            |
| `sold_out`             | `BOOLEAN`       | No       | Whether all tickets are sold out                                                       | `false`                                                    |
| `pinned_fields`        | `TEXT[]`        | No       | Fields fixed by hand, which the importer keeps (ADR-042)                               | `{title,lineup}`                                           |
| `festival_id`          | `BIGINT` FK     | Yes      | The festival the event belongs to (#3273). Deleting the festival sets it to null       | `1`                                                        |
| `festival_hint`        | `TEXT`          | Yes      | The festival its importer read off the page, for a title that does not name it (#7416) | `MaerzMusik`                                               |
| `created_at`           | `TIMESTAMPTZ`   | No       | Record creation timestamp                                                              |                                                            |
| `updated_at`           | `TIMESTAMPTZ`   | No       | Last modification timestamp                                                            |                                                            |

**A hand edit pins the fields that it changes (ADR-042).** `PUT /api/admin/events/{id}` adds each changed field to
`pinned_fields`, by its name in the request. `PATCH /api/admin/events/{id}` changes only the fields that it sends, and pins them the same way. `lineup`, `promoters` and `genres` pin the join tables.
The edit rewrites the genre tags and pins `genres` only when the `genre` text changes. Otherwise the stored tags stay, derived tags too.
After the save, the edit derives the tags again from the lineup, unless `genres` is pinned (#5262).
After the save, a create or an edit also reads the event features off the text, unless `features` is pinned (#5334).
`PUT /api/admin/events/{id}/features` sets the event features and pins `features`. The importer keeps a
pinned field and updates every other field. A pinned title, date or venue also keeps the slug, and a pinned date keeps
the end. A hand edit keeps the slug when it changes none of the title, the date and the venue. So a second sitting keeps its
`-HHmm` suffix. `DELETE /api/admin/events/{id}/pins/{field}` removes a pin. The next import that reads the page then writes
the source's value.

**A changed slug keeps the old one (#5560).** The slug is the date, the venue and the stored title, so a retitle changes the URL.
An import that updates a row writes the old slug to `event_slug_alias` with the event's id. `PUT /api/admin/events/{id}` does the same.
`GET /api/events/{slug}` returns the event when no `event` row has the slug. The response carries the current slug.
The event page then replaces its URL with it. A write that gives an event a slug deletes the alias with that slug.
So a live slug always wins over an alias. Deleting the event deletes its aliases.

### Artist

Represents a musical artist or band. Normalized separately so artists can appear in multiple events.

| Field                    | Type          | Nullable | Description                                                             | Example                                        |
| ------------------------ | ------------- | -------- | ----------------------------------------------------------------------- | ---------------------------------------------- |
| `id`                     | `BIGINT`      | No       | Auto-generated primary key                                              | `7`                                            |
| `name`                   | `TEXT`        | No       | Stage or band name. An unpinned `EXACT` row takes MusicBrainz's case    | `The Adicts`                                   |
| `slug`                   | `TEXT` (UQ)   | No       | URL-friendly identifier                                                 | `the-adicts`                                   |
| `description`            | `TEXT`        | Yes      | Artist biography                                                        | `Formed in Ipswich in the late 1970s…`         |
| `image_url`              | `TEXT`        | Yes      | Photo or logo URL                                                       | `https://example.com/adicts.jpg`               |
| `website_url`            | `TEXT`        | Yes      | Official homepage                                                       | `https://theadicts.net/`                       |
| `facebook_url`           | `TEXT`        | Yes      | Facebook page URL                                                       | `https://www.facebook.com/theadicts`           |
| `instagram_url`          | `TEXT`        | Yes      | Instagram profile URL                                                   | `https://www.instagram.com/theadictsofficial/` |
| `youtube_url`            | `TEXT`        | Yes      | YouTube channel URL                                                     | `https://www.youtube.com/@theadictsofficial`   |
| `musicbrainz_id`         | `TEXT`        | Yes      | MBID, set exactly when the verdict is `EXACT` (ADR-031)                 | `41f4d85a-0bd7-4602-a3e3-8c47f36efb0a`         |
| `musicbrainz_match`      | `TEXT`        | No       | `EXACT` / `AMBIGUOUS` / `NONE` / `UNCHECKED` — the lookup's verdict     | `EXACT`                                        |
| `musicbrainz_checked_at` | `TIMESTAMPTZ` | Yes      | When the verdict was reached; a later `name_changed_at` queues it again |                                                |
| `discogs_id`             | `BIGINT`      | Yes      | Discogs artist id, set exactly when the Discogs verdict is `EXACT`      | `130715`                                       |
| `discogs_match`          | `TEXT`        | No       | The Discogs verdict. Asked only when `musicbrainz_match` is `NONE`      | `EXACT`                                        |
| `discogs_checked_at`     | `TIMESTAMPTZ` | Yes      | When the Discogs verdict was reached (ADR-035)                          |                                                |
| `created_at`             | `TIMESTAMPTZ` | No       | Record creation timestamp                                               |                                                |
| `name_changed_at`        | `TIMESTAMPTZ` | No       | When the name last changed (V062); only a rename moves it               |                                                |
| `updated_at`             | `TIMESTAMPTZ` | No       | Last modification timestamp                                             |                                                |
| `name_pinned`            | `BOOLEAN`     | No       | The name was fixed by hand, and the enrichment keeps it (ADR-042)       | `false`                                        |

**A hand edit of the name pins it (ADR-042).** `PUT /api/admin/artists/{id}` sets `name_pinned` when the name changes.
The MusicBrainz enrichment then keeps the name and logs the spelling that it did not write.
`DELETE /api/admin/artists/{id}/pins/name` removes the pin and queues the row for the enrichment again.
The next read then writes MusicBrainz's letter case on an `EXACT` row.

**A rename keeps the old slug (#3289).** A changed name changes the slug, and the import finds an artist by the slug of the scraped name.
So `PUT /api/admin/artists/{id}` writes the old slug to `artist_slug_alias`, and the import looks a slug up there when no `artist` row has it.
The next import of an event that bills the old name then bills the renamed artist, and creates no new row.
The public API reads the same table: `GET /api/artists/{slug}` returns the artist when no `artist` row has the slug (#4447).
The response carries the current slug, and the artist page replaces its URL with it.
A rename back to a former slug removes that alias.
The admin API refuses a new artist or a rename whose slug is the alias of another artist, with a 409.

**A second act can have the same name (#8000).** `homonym=true` on the `POST`, `PUT` and `PATCH` of `/api/admin/artists` allows a name that another artist holds.
The new slug is the plain slug with the first free number, such as `romero-2`.
A number is not free when an artist row, an alias or a slug override entry holds it.
Without the flag, the admin API answers a 409 that names the other artist.
The import still bills the bare name on the artist with the plain slug.
A venue that bills the second act needs an entry in `SOURCE_ARTIST_SLUG_OVERRIDES`.

Deleting the artist deletes its aliases.

**A venue's page fills an act's empty links (#5564).** A scraper reads a link only where the page places it under that one act.
`ArtistLinkSync` writes it into an empty column and never replaces a stored value.
An artist row is shared by every venue that bills the name, so some rows take no link:

- a name of one word
- a name that MusicBrainz or Discogs marks `AMBIGUOUS`
- a row that still waits for the MusicBrainz lookup, or for the read after an `EXACT` match
- a row that holds another profile of the same kind

**A removed link stays removed (#5564).** When an admin edit empties a link, the API writes its kind to `artist_link_refusal`.
No import and no lookup fills that kind again. An edit that sets the link deletes the entry.

**A status word is never matched (#5569).** The lookup stores `AMBIGUOUS` for a name that is only a status word, such as `WIRD`, `Abgesagt` or `Ausverkauft`.
It sends no search for that name.
So the enrichment and the Discogs sweep do not read the row, and the row gets no links.

**A person decides an `AMBIGUOUS` name (#2946).** `GET /api/admin/artists?musicbrainzMatch=AMBIGUOUS&upcomingWithinDays=14` lists the rows to review.
`GET /api/admin/artists/{id}/musicbrainz-candidates` returns what the MusicBrainz search finds for the name.
The importer sends that request, on the same queue as the sweep.
`PUT /api/admin/artists/{id}/musicbrainz-id` stores the chosen MBID as `EXACT` and changes no other field.
The _Artists to review_ page of `events-admin` uses these three endpoints.
It also shows the events that bill the artist (`GET /api/admin/events?artistId=`).

### Promoter

Represents an event promoter or presenter. Shared across events and venues.

| Field                      | Type          | Nullable | Description                                                                                                                     | Example                                          |
| -------------------------- | ------------- | -------- | ------------------------------------------------------------------------------------------------------------------------------- | ------------------------------------------------ |
| `id`                       | `BIGINT`      | No       | Auto-generated primary key                                                                                                      | `3`                                              |
| `name`                     | `TEXT`        | No       | Promoter name                                                                                                                   | `36 Concerts`                                    |
| `slug`                     | `TEXT` (UQ)   | No       | URL-friendly identifier                                                                                                         | `36-concerts`                                    |
| `website_url`              | `TEXT`        | Yes      | Website or social page                                                                                                          | `https://www.facebook.com/36Concerts/`           |
| `instagram_url`            | `TEXT`        | Yes      | Instagram profile, a plain link entered by hand, never fetched                                                                  | `https://www.instagram.com/36concerts/`          |
| `image_url`                | `TEXT`        | Yes      | Logo image URL                                                                                                                  | `https://example.com/36-concerts.jpg`            |
| `description`              | `TEXT`        | Yes      | Short prose description shown on the detail page                                                                                | `The in-house agency of Lido, Astra and Bi Nuu.` |
| `description_language`     | `TEXT`        | Yes      | Language of `description`: `de` or `en`                                                                                         | `en`                                             |
| `description_alt`          | `TEXT`        | Yes      | The same text in the other language                                                                                             | `Die Hausagentur von Lido, Astra und Bi Nuu.`    |
| `description_alt_language` | `TEXT`        | Yes      | Language of `description_alt`                                                                                                   | `de`                                             |
| `kind`                     | `TEXT`        | Yes      | What the row is, a `PromoterKind` slug: `promoter`, `collective`, `label`, `party` and so on. Null where nobody decided (#5080) | `collective`                                     |
| `reviewed_at`              | `TIMESTAMPTZ` | Yes      | When a person last reviewed the row; null for one an import minted and nobody looked at (#1336)                                 | `2026-09-11T18:00:00Z`                           |
| `created_at`               | `TIMESTAMPTZ` | No       | Record creation timestamp                                                                                                       |                                                  |
| `updated_at`               | `TIMESTAMPTZ` | No       | Last modification timestamp                                                                                                     |                                                  |

**The descriptions follow the venue's rule (#328).** Both are our own prose, written by hand through the admin API, with
the same language and all-or-nothing constraints V019 gave `venue`. A promoter's own site is not scraped for them: no
`event_source` row records a promoter's terms, so the per-source licence gate never reaches a promoter.

**The kind comes from the review, never from an import.** `docs/promoters/REVIEWED.tsv` holds it and
`scripts/promoter-websites.py` writes it. A row an import mints has no kind until a person decides it. A fix to one row
goes through `scripts/admin-write.py promoter`, and the row in `REVIEWED.tsv` changes with it (#7765).

**A promoter row that no event credits is deleted (#2653).** `OrphanPromoterSweep` runs at 03:40 UTC and deletes such
a row once it is a day old. It keeps a row with a `description` or an `image_url`. A pass does nothing while an import
runs. `OrphanArtistSweep` does the same for `artist` at 03:30 UTC (#350).

### Festival

A festival is one date range across many venues, such as Fête de la Musique or Tag der Clubkultur (#3272). It is not an
event series. An event belongs to one festival at most, through `event.festival_id` (#3273).

| Field         | Type          | Nullable | Description                                                              | Example                               |
| ------------- | ------------- | -------- | ------------------------------------------------------------------------ | ------------------------------------- |
| `id`          | `BIGINT` PK   | No       | Generated                                                                | `1`                                   |
| `slug`        | `TEXT` (UQ)   | No       | `SlugGenerator.slugify(name)`, set by the importer                       | `fete-de-la-musique-2027`             |
| `name`        | `TEXT`        | No       | The festival's name, with the year                                       | `Fête de la Musique 2027`             |
| `url`         | `TEXT`        | No       | The festival's own programme page                                        | `https://www.fetedelamusique.de/`     |
| `first_day`   | `DATE`        | No       | The first day, a Berlin date                                             | `2027-06-21`                          |
| `last_day`    | `DATE`        | No       | The last day, a Berlin date. A CHECK keeps it on or after `first_day`    | `2027-06-21`                          |
| `notice_de`   | `TEXT`        | No       | One or two sentences for the home page, in German                        | `Musik an hunderten Orten der Stadt.` |
| `notice_en`   | `TEXT`        | No       | The same notice in English                                               | `Music at hundreds of places.`        |
| `match_terms` | `TEXT[]`      | No       | Whole words of a title that link an event to the festival. Default empty | `{CTM}`                               |
| `created_at`  | `TIMESTAMPTZ` | No       | Record creation timestamp                                                |                                       |
| `updated_at`  | `TIMESTAMPTZ` | No       | Last modification timestamp                                              |                                       |

An operator writes the rows on the admin Festivals page, through `/api/admin/festivals`. The BFF reads them for
`GET /api/festivals/current`. That route returns an array of at most 3 festivals. Each one runs today or starts in the next
14 days. The running festivals come first, then the upcoming ones. Each group is in order of `first_day`, then `id`. When no
festival matches, the array is empty. The home page shows one notice for each festival in the array.

An operator links an event to a festival in the admin event editor. The link goes through `PUT /api/admin/events/{id}` as
`festivalId`. A body without the field keeps the link, and `null` clears it. The admin list shows the count of linked
events per festival, and `GET /api/admin/events?festivalId=` lists them.

`FestivalLinker` also links an event when the festival's `match_terms` find it. A term must occur as a whole word in the
title or in `festival_hint`, and case is ignored. An importer sets `festival_hint` when the venue's page files the event
under a festival that its title does not name, as the Berliner Festspiele do. The days of the event must meet the days of the festival. The linker runs after each
successful import, for the events of that source. It runs after each admin save of an event, for that event. It also runs
after each festival save, for all events. It links only an
event that has no festival, so a manual link stays. An import never clears a link. When an operator clears the link of an
event that still matches, the next pass links it again. To keep such an event out, change the terms. When two festivals
match one event, the festival with the lower `id` wins. A term holds only letters, digits, spaces, `&`, `'` and `-`, so
that the linker can put it into a Postgres regex as it is. The BFF adds
`festival` (`slug`, `name`) to every event response, and `GET /api/events?festival=<slug>` lists the linked events.

`scripts/festival-match.sh` proposes the links from the festival's published programme. It matches on venue and date only.
It writes the proposals to `build/festival-match/<slug>.tsv` and writes nothing to the database or the API.

### event_artist (Join Table)

Links events to artists with role and billing order to model the lineup. Each application maps the table with its own
`EventArtistEntity`. The BFF turns those rows into the `lineup` array of its `EventResponse`.

| Field           | Type          | Nullable | Description                                                                        | Example               |
| --------------- | ------------- | -------- | ---------------------------------------------------------------------------------- | --------------------- |
| `id`            | `BIGINT`      | No       | Auto-generated primary key                                                         | `12`                  |
| `event_id`      | `BIGINT` FK   | No       | References `event.id`                                                              | `101`                 |
| `artist_id`     | `BIGINT` FK   | No       | References `artist.id`                                                             | `7`                   |
| `role`          | `TEXT`        | No       | `HEADLINER`, `SUPPORT`, `GUEST`, `DJ`, or `LIVE`                                   | `HEADLINER`           |
| `billing_order` | `INT`         | No       | Position in lineup (0 = top-billed)                                                | `0`                   |
| `stage`         | `TEXT`        | Yes      | The room or floor of the set, on a lineup split across rooms; else `event.room`    | `Panorama Bar`        |
| `title_derived` | `BOOLEAN`     | No       | The importer read the name from the event title, not from a lineup element (#1145) | `false`               |
| `set_start`     | `TIMESTAMPTZ` | Yes      | Start of the set, from the venue's running order (#2002) or the timetable PUT      | `2026-09-26 23:59+02` |
| `set_end`       | `TIMESTAMPTZ` | Yes      | End of the set. Null when the running order gives only the start                   | `2026-09-27 04:30+02` |
| `slot`          | `INTEGER`     | Yes      | The slot, from 1. The rows of one number play one set on one stage (#5745)         | `1`                   |
| `slot_join`     | `TEXT`        | Yes      | How the acts of the slot share the set: `B2B` or `FEAT`. Null where `slot` is      | `FEAT`                |

Unique constraint on `(event_id, artist_id)` prevents duplicate artist-event associations. Thus one row holds one set, and an
artist with two sets at one event keeps the first.

A slot is two or more rows with one `slot` number and one `slot_join`. The import sets `B2B` where the venue bills
`A b2b B`, and `FEAT` where it bills `A feat. B` (#5751). A featured guest keeps the role `GUEST`. An added act, `A (+ B)`,
gets no slot. A slot that keeps one act after the import drops a name is null, and so is a slot across two stages. One slot
has one join, so in `A b2b B feat. C` the act C plays alone.

An event save that leaves `slot` out keeps the stored slot and its join. The admin app pairs acts into a slot, and a slot it
makes is `B2B`. The BFF returns `slot` and `slotJoin` on each `lineup` entry. The event page prints a slot on one row,
joined by `b2b` or by `feat.`, with the label of the slot's first act.

The set times are instants, not local times. A club night crosses midnight, so the event date does not tell the day of a
04:30 set. Most venues publish no running order, and these rows keep both columns null.

An operator sets the times by hand with `PUT /api/admin/events/{id}/timetable`, or in the admin app's event editor. The
request gives Berlin clock times. A start before the event's doors or start is on the next day. The call pins `lineup`,
because the next import would clear the times otherwise. The event PUT and PATCH keep the stored times (#3026).

### EventPromoter (Join Table)

Links events to their promoters/presenters.

| Field         | Type        | Nullable | Description              | Example |
| ------------- | ----------- | -------- | ------------------------ | ------- |
| `event_id`    | `BIGINT` FK | No       | References `event.id`    | `101`   |
| `promoter_id` | `BIGINT` FK | No       | References `promoter.id` | `3`     |

Composite primary key `(event_id, promoter_id)`.

### event_change (Side Table)

What moved on an event: its date, start, end, status or venue (#2725). The event page shows the last 14 days of it in the
When block.

| Field       | Type          | Nullable | Description                                                                               | Example      |
| ----------- | ------------- | -------- | ----------------------------------------------------------------------------------------- | ------------ |
| `id`        | `BIGINT` PK   | No       | Identity                                                                                  | `7`          |
| `event_id`  | `BIGINT` FK   | No       | References `event.id`. Deleting the event deletes its changes                             | `101`        |
| `field`     | `TEXT`        | No       | `EventChangeField`: `EVENT_DATE`, `START_TIME`, `END_DATE`, `END_TIME`, `STATUS`, `VENUE` | `START_TIME` |
| `old_value` | `TEXT`        | No       | The value before: an ISO date, a time, an `EventStatus` name or a venue id                | `22:00`      |
| `new_value` | `TEXT`        | No       | The value after, in the same form                                                         | `23:00`      |
| `seen_at`   | `TIMESTAMPTZ` | No       | When the import or the admin edit wrote it                                                |              |

The importer writes a row when it updates an event it matched by `source_id` and a tracked field differs. An admin edit
writes one the same way. An insert writes nothing, and neither does a row matched by slug, so a new source logs no change.
One exception applies to a source whose `source_id` carries the date. There, one import can remove a future event and
insert one with the same title on a different date. When no other event of the source has that title, the importer
writes the change on the new event (#3067). A null on either side is not a change: a lost start time is a scrape gap, and a new one was not
published before. Each import deletes its source's rows of ended events and rows older than 14 days.

### GenreTag

Represents a normalized music genre label used for structured filtering. Genre tags are auto-created during event imports from the raw genre text on events. The
raw text is preserved for display, and these tags enable frontend filtering.

| Field        | Type          | Nullable | Description                 | Example   |
| ------------ | ------------- | -------- | --------------------------- | --------- |
| `id`         | `BIGINT`      | No       | Auto-generated primary key  | `1`       |
| `name`       | `TEXT`        | No       | Canonical display name      | `Hip-Hop` |
| `slug`       | `TEXT` (UQ)   | No       | URL-friendly identifier     | `hip-hop` |
| `family`     | `TEXT`        | Yes      | `GenreFamily` slug, or none | `hip-hop` |
| `created_at` | `TIMESTAMPTZ` | No       | Record creation timestamp   |           |
| `updated_at` | `TIMESTAMPTZ` | No       | Last modification timestamp |           |

`family` is the filter's first level: one of the thirteen `GenreFamily` values in `events-core`. The importer assigns it from `GenreFamilies.kt` on
insert and reconciles every row on each start, so a remap needs no re-import. A tag the map does not name has no family. The filter offers it in neither
select, and the importer logs those tags at start.

### EventGenreTag (Join Table)

Links events to their normalized genre tags (many-to-many).

| Field          | Type        | Nullable | Description                                     | Example  |
| -------------- | ----------- | -------- | ----------------------------------------------- | -------- |
| `id`           | `BIGINT`    | No       | Auto-generated primary key                      | `5`      |
| `event_id`     | `BIGINT` FK | No       | References `event.id`                           | `101`    |
| `genre_tag_id` | `BIGINT` FK | No       | References `genre_tag.id`                       | `1`      |
| `origin`       | `TEXT`      | No       | `SOURCE`, `ARTIST`, `DESCRIPTION` or `WIKIDATA` | `SOURCE` |

Unique constraint on `(event_id, genre_tag_id)` prevents duplicate tag-event associations.

`origin` is `SOURCE` for a tag that the event's source published. A venue's house genre is a `SOURCE` tag too. Its event then stores the house
genre's text in `event.genre`. Only by that text can the `ARTIST` derivation know the tag and skip it (#5387). The importer derives `ARTIST` and `DESCRIPTION` tags only for an event with no `SOURCE`
tag (ADR-047). An admin create or edit derives them too, unless the event pins `genres`. A `WIKIDATA` tag comes from the acts' Wikidata genres in `artist.wikidata_genres`, only when no other origin gives a tag (ADR-060). The public
event detail returns the derived tags in `derivedGenreTags`.

### event_enrichment (Side Table)

Which fields of an event an enrichment source filled, and the page it read them from (ADR-043, #2593). A source is an
enrichment source when `event_source.role` is `ENRICHMENT`. Every other source is `MAIN`.

| Field             | Type        | Nullable | Description                                                            | Example                              |
| ----------------- | ----------- | -------- | ---------------------------------------------------------------------- | ------------------------------------ |
| `event_id`        | `BIGINT` FK | No       | References `event.id`. Deleting the event deletes the row              | `101`                                |
| `event_source_id` | `BIGINT` FK | No       | References the enrichment source's `event_source.id`                   | `7`                                  |
| `source_url`      | `TEXT`      | No       | The enrichment source's page for the event, credited on the event page | `https://puschen.example/alpha-band` |
| `fields`          | `TEXT[]`    | No       | The fields it filled, by the names `pinned_fields` uses. Never empty   | `{genre,lineup}`                     |

The primary key is `(event_id, event_source_id)`. **An enrichment source fills only empty fields and never creates or
deletes an event.** It leaves a pinned field alone. The main source's import keeps a filled value where it has none of
its own. When it has one, its value wins and the field leaves `fields`. A row with no field left is deleted.

### event_feature (Side Table)

What kind of night an event is, as its own text or its venue's page states it (#2631). One row per event feature on an
event.

| Field            | Type        | Nullable | Description                                                     | Example        |
| ---------------- | ----------- | -------- | --------------------------------------------------------------- | -------------- |
| `event_id`       | `BIGINT` FK | No       | References `event.id`. Deleting the event deletes its features  | `101`          |
| `feature`        | `TEXT`      | No       | `EventFeature` slug, such as `flinta-only` or `open-end`        | `flinta-only`  |
| `matched_phrase` | `TEXT`      | No       | The words of the event's text that set the feature, on one line | `FLINTA* only` |

The primary key is `(event_id, feature)`. The vocabulary is `flinta-only`, `queer`, `sex-positive`, `dress-code`,
`fetish-dress-code`, `no-photo-policy`, `open-end`, `day-party`, `open-stage`, `for-children` and `christmas-market`. A Christmas market also
has one or two kinds, as `christmas-market-<kind>`: `traditional`, `historic`, `craft`, `funfair`, `kiez` or `alternative`. Where `venue_character_tag` has the same fact, the
two share the slug. **Each night stands alone: no venue tag fills a night that says nothing.** The importer's
`EventFeatureRules` reads the features off the stored title, subtitle and description, with keyword rules in German and
English. Every import replaces the rows of the events it saved. An admin create or edit replaces the rows of its event too (#5334). A description the licence withholds is not stored, so it
sets nothing. `PUT /api/admin/events/{id}/features` sets the rows by hand and pins `features` (ADR-042). The import
then keeps the rows and adds no cue. A feature that no text set has the phrase `set by hand`. The PUT also deletes the
`UNCERTAIN_PARTY_FEATURE` flags of the event. A cue the rules cannot settle sets no feature. Examples are a bare `FLINTA*` and a FLINTA* phrase
about who plays ("open decks for FLINTA*", "Auflegen für FLINTA*"). Such a cue goes to `event_quality_flag`
as `UNCERTAIN_PARTY_FEATURE`, which the data-quality worklist lists. `flinta-only` is a door rule: "FLINTA* only", "nur für
FLINTA*", "Einlass nur für FLINTA*". `for-children` comes from the scraper, not from these rules. Its signal is often not
in the stored text, such as a price per child or a venue category (`ScrapedEvent.features`, EVENT_SCOPE.md §3.5). The
scraper's phrase goes to `matched_phrase`. Where the text sets the same feature, the text's phrase stays. The public API
filters by `feature=` (every given feature must hold) and returns the slugs on the event detail. A list leaves out a
`for-children` or `christmas-market` event unless the request asks for it (EVENT_SCOPE.md §3.5, §3.7).
`christmas-market` and the kinds are only set by hand, through the PUT.

### event_classification_check (Side Table)

The text of an event when the event-classification check last read it (#3241). One row per checked event.

| Field          | Type          | Nullable | Description                                                             | Example            |
| -------------- | ------------- | -------- | ----------------------------------------------------------------------- | ------------------ |
| `event_id`     | `BIGINT` PK   | No       | References `event.id`. Deleting the event deletes the row               | `101`              |
| `content_hash` | `TEXT`        | No       | Hex SHA-256 of the title, subtitle and description, joined by `chr(31)` | `9f86d0…`          |
| `model`        | `TEXT`        | No       | The model that answered                                                 | `claude-haiku-5-5` |
| `checked_at`   | `TIMESTAMPTZ` | No       | When the model answered                                                 |                    |

The check sends an event to the model only when the hash differs from this row, so a dismissed suggestion stays
dismissed. A failed call writes no row, and the event stays a candidate. The check writes its proposals to
`event_suggestion` and never writes to `event` (ADR-041).

### event_flyer_check (Side Table)

The stored flyers that the flyer-lineup check read (#5048, ADR-059). One row per event and image.

| Field          | Type          | Nullable | Description                                                      | Example            |
| -------------- | ------------- | -------- | ---------------------------------------------------------------- | ------------------ |
| `event_id`     | `BIGINT` PK   | No       | References `event.id`. Deleting the event deletes the row        | `101`              |
| `content_hash` | `TEXT` PK     | No       | The `cached_image.content_hash` of the image that the model read | `9f86d0…`          |
| `model`        | `TEXT`        | No       | The model that answered                                          | `claude-haiku-5-5` |
| `checked_at`   | `TIMESTAMPTZ` | No       | When the model answered                                          |                    |

The check sends a flyer only when no row has its event and image hash. A new image for the same night is read again.
A failed call or an answer that is no JSON writes no row, and the event stays a candidate.

### event_classification_usage (Side Table)

The tokens the event-classification check used, per calendar month in UTC (#2996). One row per month.

| Field           | Type          | Nullable | Description                                                     | Example      |
| --------------- | ------------- | -------- | --------------------------------------------------------------- | ------------ |
| `month_start`   | `DATE` PK     | No       | The first day of the month. A check rejects any other day       | `2026-10-01` |
| `input_tokens`  | `BIGINT`      | No       | Input tokens of every model call in the month                   | `412000`     |
| `output_tokens` | `BIGINT`      | No       | Output tokens of every model call in the month                  | `61000`      |
| `calls`         | `INTEGER`     | No       | Model calls that came back with an answer, a rejection included | `230`        |
| `updated_at`    | `TIMESTAMPTZ` | No       | When the last call was added                                    |              |

The check adds each call to the row of its month. A run stops before its next model call when `input_tokens +
output_tokens` reaches `app.data-quality.classification.monthly-token-budget`. The count is in a table because Spring
AI's token meter starts at zero after a restart, and translation adds to the same meter. A failed call has no token
count and adds nothing.

### instagram_venue (Side Table)

The venues whose Instagram business account the importer reads (ADR-048). One row per venue. A row is the switch:
deleting it stops the reading. The handle comes from `venue.instagram_url`.

| Field        | Type          | Nullable | Description                                               | Example |
| ------------ | ------------- | -------- | --------------------------------------------------------- | ------- |
| `venue_id`   | `BIGINT` PK   | No       | References `venue.id`. Deleting the venue deletes the row | `42`    |
| `created_at` | `TIMESTAMPTZ` | No       | When the venue was switched on                            |         |

### instagram_draft (Side Table)

An event that the model drafted from an Instagram post, until a person approves or rejects it (ADR-048, ADR-049). One row
per post and event date. A post that announces no event has one row with status `NOT_AN_EVENT` and no date, so the
model reads each post once.

| Field                               | Type            | Nullable | Description                                                     | Example                                    |
| ----------------------------------- | --------------- | -------- | --------------------------------------------------------------- | ------------------------------------------ |
| `id`                                | `BIGINT` PK     | No       | Generated                                                       | `1`                                        |
| `venue_id`                          | `BIGINT`        | No       | References `venue.id`. Deleting the venue deletes the row       | `42`                                       |
| `media_id`                          | `TEXT`          | No       | Instagram's id of the post                                      | `18356757751169892`                        |
| `permalink`                         | `TEXT`          | No       | The post's page. Must start with `https://www.instagram.com/`   | `https://www.instagram.com/p/DecMBi9gqGk/` |
| `posted_at`                         | `TIMESTAMPTZ`   | No       | When the venue posted it                                        |                                            |
| `caption`                           | `TEXT`          | Yes      | The post's text, only while the status is `PENDING`             |                                            |
| `flyer_text`                        | `TEXT`          | Yes      | The text the model read off the images, only while `PENDING`    | `XTRUDE / SAT 17 OCT`                      |
| `event_date`                        | `DATE`          | Yes      | The drafted day. Null only for `NOT_AN_EVENT`                   | `2026-10-16`                               |
| `start_time`                        | `TIME`          | Yes      | Only when the caption or the flyer text names the hour          | `23:00`                                    |
| `doors_time`                        | `TIME`          | Yes      | Only when the caption or the flyer text names the doors hour    | `23:00`                                    |
| `title`                             | `TEXT`          | Yes      | The party series, show or act. Null only for `NOT_AN_EVENT`     | `XTRUDE`                                   |
| `acts`                              | `TEXT[]`        | No       | Each act as the caption or the flyer text writes it             | `{space.trax}`                             |
| `price_presale`, `price_box_office` | `NUMERIC(10,2)` | Yes      | Only when the caption or the flyer text names the amount        | `12.00`                                    |
| `evidence`                          | `TEXT`          | Yes      | The passage of the caption or the flyer text that gives the day | `next Saturday, October 17th`              |
| `confidence`                        | `DOUBLE`        | Yes      | The model's confidence, from 0 to 1                             | `0.9`                                      |
| `model`                             | `TEXT`          | Yes      | The model that answered                                         | `claude-haiku-5-5`                         |
| `status`                            | `TEXT`          | No       | `PENDING`, `APPROVED`, `REJECTED` or `NOT_AN_EVENT`             | `PENDING`                                  |
| `event_id`                          | `BIGINT`        | Yes      | The approved event. On a `PENDING` row, the event it updates    |                                            |
| `created_at`, `reviewed_at`         | `TIMESTAMPTZ`   | No, Yes  | When the draft was stored, and when a person judged it          |                                            |

Three CHECK constraints hold ADR-048's rules in the database. A caption and a flyer text exist only on a `PENDING` row. An event row
has a date and a title. `UNIQUE NULLS NOT DISTINCT (media_id, event_date)` makes a second read of a post a no-op.

A new post can name a night that a person judged before. If that night was approved and its event exists, the new row is `PENDING` with the event's
`event_id`. It proposes an update to that event. If that night was only rejected, the new row is stored as `REJECTED` and nobody reviews it again.
Deleting the event sets `event_id` to null, and the next post of that night is a new draft again.

## Design Decisions

### Idempotent Imports via `source_id`

Each event has a unique `source_id` (e.g. `astra:2026-06-12-the-adicts`) that identifies it from the import source. This allows the importer to use upsert
semantics: if an event with the same `source_id` already exists, it gets updated rather than duplicated. This is critical for scheduled re-imports.

### What `events-core` Shares

`events-core` holds the three event enums, their `parseOrDefault` parsers, the money scale, the licence vocabulary and
the schema constant. Both applications use every one of them.

It also holds four plain domain classes: `Venue`, `Artist`, `Promoter` and `GenreTag`. Only the importer's admin API
uses those. [ADR-003](adr/ADR-003_ENTITY_DOMAIN_SEPARATION.md) gives the pattern, and its Status line says why no event
class joins them.

### Separate `event_artist` Join Table

A dedicated join table (rather than just a list of artist IDs on the event) captures:

- **Role** — whether the artist is a headliner, support act, or DJ
- **Billing order** — the position in the lineup (lower = higher on the bill)

This information is displayed prominently on venue websites and is important for the UI.

Each application maps the table with its own `EventArtistEntity`, keyed by foreign key IDs. The BFF builds a
`LineupEntryResponse` from those rows. The shared model has no lineup class.

### Inline Price Fields Instead of Separate Table

Pricing is embedded directly on the `event` table as `price_presale`, `price_box_office`, `price_currency`, and
`price_note` rather than in a separate `event_price` table. This was chosen because:

- Berlin venue websites consistently show at most two price types: presale (Vorverkauf) and box office (Abendkasse)
- Some venues use non-standard pricing (e.g. "donation 2-5€") captured by `price_note`
- A door priced by tier (`10,00 € Ladies / 12,00 € Gents`, early and late entry) has no single figure. The lowest tier is the
  price, read as a "from" figure like a presale "ab" price. `price_note` names every tier (#2083).
- A 1:1 relationship between event and its price record adds unnecessary join overhead
- Nullable `DECIMAL` columns cleanly express "no price information available"
- Keeps queries simple — no joins needed to display event listings with prices

### Genre Tags vs. Genre Enum

The `genre` field on events is free-text scraped from venue websites. A separate `genre_tag` table with a many-to-many join table (`event_genre_tag`) provides
normalized genre tags for structured filtering. This approach was chosen over an enum because:

- Scraped genre data is messy and inconsistent across venues (e.g. "Hip-Hop", "Hip Hop", "Rap", "HipHop")
- Events frequently have multiple genres (e.g. "Indie, Rock, Folk")
- A fixed enum would require constant updates as new venues produce new genre labels
- The `GenreNormalizer` maps known synonyms to canonical names while preserving unknown genres as-is
- The raw genre text is kept on the event for display, and normalized tags enable structured filtering. A genre that only repeats the event title is
  not kept, and the data-quality worklist lists it instead (#320)
- Genre tags are auto-created during imports — no manual curation required
- The tags are too many to filter by directly: 173 in September 2026, 110 of them on fewer than three events. Each carries a `family` from a closed enum,
  and the filter offers the family first, then the styles inside it (#363)

### External Ticket URL

The `ticket_url` field stores a link to the external ticket shop (eventim.de, ticketshop.live, vvk.link, dice.fm, etc.). This is distinct from `source_url` (the
venue's own event page). Nearly every event on Berlin venue websites links to an external ticket provider, and this information is valuable for users.

### Event Status for Relocated/Cancelled Events

Berlin venues frequently update event listings to mark events as relocated ("VERLEGT"), cancelled, or postponed. The `status` field captures this state so the
frontend can display appropriate badges and the importer can update events without losing the original record.

`RELOCATED` means the show moved **away** from this venue. Both houses print the same "verlegt" note. The importer reads the direction out of it at the
persistence boundary and stores the destination's name in `relocated_to`. The row at the house the show moved to is a plain `SCHEDULED` event
([ADR-030](adr/ADR-030_RELOCATED_IS_THE_ORIGIN.md)).

`POSTPONED` means the show moved **away** from this row's date. A "verschoben" note also sits on the new date's row. When the note names this row's
own date after "auf", the importer stores `SCHEDULED`, because the show takes place on that date ([#2206](https://github.com/enorm-labs/event-junkie/issues/2206)).
A note can also name a new house after the new date: "auf den 18.03.27 im Säälchen verschoben". When that house is another venue, the row that the show left
is `RELOCATED`, with that house in `relocated_to` ([#2708](https://github.com/enorm-labs/event-junkie/issues/2708)).
A `POSTPONED` row is `RELOCATED` too when a sentence with "verlegt" or "moved" names another house as the destination, with or without a date. UFO
prints "vom UFO in die Columbiahalle verlegt". A sentence that names only this row's house as the origin gives `RELOCATED` with no house, for example "aus
der Max-Schmeling-Halle verlegt" ([#4332](https://github.com/enorm-labs/event-junkie/issues/4332)).

A `RELOCATED` row keeps the new date its note states in `relocated_on`. Lido's "verlegt auf den 13.04.27 ins Hole 44" stores `Hole 44` and 13 April 2027. A
`RELOCATED` row whose note names a new date and no house is stored `POSTPONED`, because only the date moved
([ADR-051](adr/ADR-051_A_MOVED_SHOW_KEEPS_ITS_NEW_DATE.md)).

A `POSTPONED` row keeps the new date in `relocated_on` too. A note that names this row's date before "auf" pairs the two dates. Die Wühlmäuse writes "Der
06.11.2026 verschiebt sich auf den 05.11.2027" for each night of a run. Without a pair, the first date after this row's date counts. The BFF links the
`SCHEDULED` row on that date when one matches. Without one, the page shows the date alone
([ADR-056](adr/ADR-056_A_POSTPONED_SHOW_KEEPS_ITS_NEW_DATE.md)).

### `slug` Fields on All Main Entities

URL-friendly slugs are stored on venues, artists, promoters, genre tags, and events. These are used for:

- Clean REST API URLs (e.g. `/venues/astra-kulturhaus`)
- Matching against source website URL patterns during import
- Human-readable identifiers in logs and debugging

### Per-Source Licence Status on `event_source`

Five columns, added in `V006` for [#283](https://github.com/enorm-labs/event-junkie/issues/283):

| Column                | Holds                                                                        |
| --------------------- | ---------------------------------------------------------------------------- |
| `description_licence` | `PERMITTED`, `PROHIBITED`, `UNCLEAR`, or null while the source is unreviewed |
| `image_licence`       | The same question for images, answered separately                            |
| `licence_reviewed_at` | The date of the review                                                       |
| `licence_source_url`  | The page that was read                                                       |
| `licence_note`        | The sentence that decided it                                                 |

**Two status columns rather than one**, because a venue's own prose and its agency photographs are different answers. A
single column would force the stricter one onto both.

**Three evidence columns beside them**, for the reason `V005` gives about `robots.txt`. A status with no page behind it
cannot be checked by the next person.

**Null is a fourth state and it is not `UNCLEAR`.** Null means nobody reviewed the source. `UNCLEAR` means somebody read
its pages and found nothing that decides it. Both display. To merge them would lose the only signal that says how much
review work is left.

**The read rule is fail-open: only `PROHIBITED` withholds.** It lives in the BFF rather than the frontend, so no API
consumer can get it wrong. [`docs/SCRAPING_POSITION.md`](SCRAPING_POSITION.md) §3.1 records what that accepts.

A `CHECK` constraint holds each column to the vocabulary, because the enum cannot reach a hand-edited row.

### Cached Venue Images on `cached_image`

`V008` adds two tables so a venue image can be served from our own origin, and the visitor's browser
never contacts the venue ([ADR-019](adr/ADR-019_VENUE_IMAGE_DELIVERY.md)).

| Table                  | Holds                                                                         |
| ---------------------- | ----------------------------------------------------------------------------- |
| `cached_image`         | One row per venue image URL: the hash, the type, the size, the intrinsic size |
| `cached_image_variant` | One row per file we serve: a width, a format and its object key               |

**Two tables rather than one.** A single row cannot hold several widths in several formats, and
putting them in columns would fix the set of derivatives in the schema.

**`event.image_url` is not touched.** It keeps the venue's URL, which is the provenance and what a
refetch needs. The BFF substitutes our URL when it builds a response, so the venue's URL never
reaches a browser.

**`failed_at` and `failure_reason` are a negative cache, not an error log.** The import runs daily,
so without them a dead URL is requested every night forever — load on a venue that returns nothing.
A failed URL is retried after `app.images.retry-failed-after` (7 days). A `HTTP 429` is retried after
`app.images.retry-throttled-after` (1 hour), because the host asked us to slow down and the URL is not broken.
`failure_kind` holds the cause as one of a closed set, for the `reason` tag of `images.urls` and the `imageRefused` check.
`failure_reason` holds the text, such as `HTTP 404`.
`deleted_at` is set by the takedown route rather than by a `DELETE`. A removed image is therefore
not fetched again by the next pass, which still sees the URL on the page.

**A `failure_reason` without a `failed_at` marks a blank derivative.** Its `failure_kind` is null. The derivative pass sets it
when the smallest JPEG has almost no luminance spread. The black first frame of an animated GIF is
an example. The pass then writes no variant, and the site shows no image for that row. A fetch that
returns new bytes clears the mark.

**A row whose original is not in the bucket goes back to the cache pass.** imgproxy answers 404 for
such a row. The derivative pass then sends a HEAD for the original. When the bucket also answers
404, the pass clears `content_hash`, `etag` and `last_modified` and deletes the variant rows. It sets
`last_seen_at` to the epoch, so the next cache pass downloads the image again (#5707). Any other
refusal from imgproxy writes nothing.

**A source that prohibits its images has no URL here to find.**
[#807](https://github.com/enorm-labs/event-junkie/issues/807) made the importer store `null` for a
prohibited `image_url`. The exclusion is structural.

### PostgreSQL-Specific Choices

- **`GENERATED ALWAYS AS IDENTITY`** for auto-incrementing IDs (SQL standard, preferred over `SERIAL`)
- **`TIMESTAMPTZ`** for all timestamps (timezone-aware, avoids surprises with UTC conversions)
- **`TEXT`** over `VARCHAR(n)` (PostgreSQL treats them identically, and `TEXT` avoids arbitrary length limits)
- **`DECIMAL(10,2)`** for prices (exact arithmetic, no floating-point rounding)
- **`DECIMAL(9,6)`** for coordinates (6 decimal places ≈ ~11 cm precision)

## Flyway Migration

Flyway in `events-importer` owns the schema. The migrations are in `events-importer/src/main/resources/db/migration/`, and
[ADR-005](adr/ADR-005_MIGRATIONS_OWNED_BY_IMPORTER.md) says which change goes into a migration.

[architecture/schema.sql](architecture/schema.sql) shows the schema after the newest migration, in one file. It contains every table, constraint, index,
trigger and function. `SchemaDumpTest` generates it, and the backend build fails when it is out of date. Rewrite it with
`./gradlew :events-importer:updateSchemaDump`. Where a field table above disagrees with that file, the file is right.
