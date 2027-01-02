# Event Scope — what belongs in Event Junkie

## The short version

**If a venue in the Berlin area puts it on a stage in the evening, it is in scope.** The Berlin area is the VBB Berlin ABC
fare zone (§1). Scope is decided by **format**, not by genre,
and **the venue decides what kind of night it is** (§1). What is deliberately left out, and which questions are still
open, is §3 and §5.

This document is the standing reference for that question. Related, and deliberately not duplicated here:

- [EVENT_DATA_SOURCES.md](EVENT_DATA_SOURCES.md) tracks _which venues_ are imported
- [DATA_MODEL.md](DATA_MODEL.md) describes the schema
- the [issue tracker](https://github.com/enorm-labs/event-junkie/issues) holds the actionable backlog

---

## 1. The rule

Scope is decided by **format**, not by genre. A venue's evening programme is in. Things listed on the same page that
are not a programme are out.

**The area is the VBB Berlin ABC fare zone.** Zone C includes Potsdam, so the Waschhaus in Potsdam is in scope (#6460).
A venue outside zone C is out, also when a listing files it under Berlin. The tagline "Can't get enough of Berlin" names
the scene, so the area does not change it.

**A town in zone C is one district.** A visitor filters on the town (#6468):

- A venue outside Berlin has its town as `city` and one `District` value for the town. The value is the town's name in
  lowercase ASCII. Write an umlaut as `ae`, `oe` or `ue`, and join words with `-`: `bernau`, `neuenhagen`, `potsdam`,
  `koenigs-wusterhausen`.
- The first importer of a town adds the value. It adds the `District` enum entry, a migration that widens
  `venue_district_valid` and an entry in `events-frontend/src/lib/districts.ts`. V347 did this for `potsdam`.
- A source that covers several venues in one town gives all of them the value of that town. The three BigFeeling halls
  are all in `bernau`.
- Do not give a part of a town its own district. Do not use one shared `brandenburg` value.

That rule has one deliberate corollary, and it is the most useful thing in this document:

> **The venue decides what kind of night it is.**

Where a venue publishes its own category, that label is mapped rather than second-guessed — Astra's "Konzert",
Badehaus's "Quiz", Bar jeder Vernunft's genre. It stops the importers from encoding one person's taste about whether a
burlesque revue is a `SHOW` or a `CONCERT`. It also means a venue that reclassifies its own programme is followed
automatically. The mapping table lives in
[`EventTypeMapping.kt`](../events-importer/src/main/kotlin/de/norm/events/scraper/EventTypeMapping.kt). A
venue-specific label is passed in per scraper, rather than polluting the shared table.

## 2. Event types in the model

Ten values on [`EventType`](../events-core/src/main/kotlin/de/norm/events/event/EventEnums.kt). Every one is in real use,
and this is not an aspirational list. The shares come from the 4,889 upcoming events on production in October 2026.
They show the _mix_, not the coverage:

| Type         | Share | What it covers                                                       | Where it comes from                             |
| ------------ | ----: | -------------------------------------------------------------------- | ----------------------------------------------- |
| `CONCERT`    |  ~50% | Live music, from back rooms to arenas, open stages and jams included | `konzert` / `concert`, and most venues' default |
| `COMEDY`     |  ~23% | Stand-up, Kabarett, comedy shows and comedy theatre                  | `comedy` / `stand-up` / `kabarett`, a comedian  |
| `PARTY`      |  ~14% | Club nights and parties, one-off or recurring                        | `party`                                         |
| `SHOW`       |   ~7% | Staged performance — burlesque, musicals, variety                    | `show`                                          |
| `OTHER`      |   ~3% | The genuine remainder, plus anything a venue labels `sonstiges`      | fallback                                        |
| `READING`    |   ~1% | Literary readings, spoken word, poetry slams, talks and panels       | `lesung` / `reading`                            |
| `FESTIVAL`   |   <1% | Multi-day or multi-stage events                                      | `festival`                                      |
| `QUIZ`       |   <1% | Pub quizzes and game nights                                          | `quiz`                                          |
| `SCREENING`  |   <1% | Film screenings, open-air cinema, football "public viewing"          | `screening`, `public viewing`                   |
| `EXHIBITION` |   <1% | A run, opening day to closing day; the vernissage is its evening     | `ausstellung` / `exhibition` / `vernissage`     |

**`OTHER` is a fallback, not a bin.** `parseOrDefault` logs a warning whenever it resolves to `OTHER`. An
unrecognised label is therefore a signal to extend the mapping, not something that silently accumulates. The 3% share
is a health metric. If it climbs, a venue is using vocabulary nobody mapped.

**`PARTY` holds every club night.** There is no separate club-night type (#1783). A `PARTY` keeps a lineup that the
venue publishes. Tresor, Matrix and OHM bill their DJs as `PARTY`.

One path discards artists for `PARTY`: `buildArtistsForEventType`, which reads artists from a title when the venue
publishes no lineup. A party title names the night, not an act. The same applies to `FESTIVAL`.

**No new type for dance, theatre or talks.** Dance and theatre stay `SHOW`: Delphi, Admiralspalast and Kesselhaus map
`tanz` and `theater` to `SHOW`. The site labels the type "Theatre & shows", in German "Theater & Show". A talk, a panel,
a debate or a live podcast is a `READING`. On 2026-10-09, `OTHER` held 158 of the 5,278 upcoming events on production
(3.0%). Of the 86 `OTHER` events from 2026-10-09 to 2026-11-09, 9 were talks and 2 were dance or theatre. A type for 11
events in a month buys no useful filter (#332).

**A ceilidh is a `CONCERT`.** A band plays, and the audience dances to it. Kesselhaus files The Berlin Ceilidh under
`tanz`, so its scraper types the night by its title and bills the band from the subtitle.

**A milonga is a `PARTY`.** DJs play tango, and the guests dance. A live milonga is a `CONCERT`, because an
orchestra plays. A tango class or a práctica is a participation format (§3.2).

**An open stage, a jam session or a song slam is a `CONCERT` with no act.** Its venue declares the `ARTISTS`
limitation, so the `concertsWithoutArtist` check does not count the night as a defect. A club night that has no
category gets `PARTY` from the signal on its venue's own page. That signal is a late start, a `Dj:` line or a dancefloor
in the text. A night with no such signal stays `OTHER` (#2992).

**`EXHIBITION` is a _run_.** An event carries an optional end since ADR-029, and an exhibition uses it. It is one row
from opening day to closing day, with `end_date` set and `end_time` empty. The vernissage time is its `start_time`
when the venue states one. A gallery that lists the show once per open day is folded by `collapseExhibitionRuns` in
the importer, so silent green's 23 rows are one row. Gärten der Welt lists the show once, with the run as a date
range, and the importer stores that range. A festival's days are not folded: each has its own lineup
(issue #337).

**A long-running show is a run too.** A production that plays almost every day for several weeks at one house is one
`SHOW` row. It goes from the first performance to the last, with `end_date` set and `end_time` empty. Roncalli's Christmas
circus at Tempodrom, the Grand Shows at the Friedrichstadt-Palast and the shows of the Wintergarten Varieté and the Chamäleon are stored like this. When a page lists only the
days to come, the import keeps the first day it stored. Near its end, a run lists fewer performances than a new run needs.
A stored run stays one row then, and its performances fold into it (#7586). A play in a repertoire is not a run: its performances are single
evenings between other plays, so each one is a row.

**`COMEDY` can come from the act.** Tempodrom gives no category for a night billed by a name only. When the headliner is
a comedian or a cabaret performer on Wikidata, the night is `COMEDY`. A cue from the venue always wins.
A title that bills the act with a band (`Ina Müller und Band`) is a music night, so it keeps the fallback type.
[ADR-039](adr/ADR-039_A_COMEDIAN_HEADLINER_TYPES_AN_UNTYPED_NIGHT.md) has the rule.

**The importer reads the spoken language only from the venue's own words.** An explicit phrase sets it: "in English", "auf Deutsch",
"Sprache: Deutsch", "OmU". The importer reads German, English, Spanish, French, Italian, Turkish, Russian and Polish. For the
six other languages, a phrase in the language itself also counts, for example "en español" or "po polsku". It is set for `COMEDY`, `QUIZ`, `READING`, `SCREENING`, `SHOW` and `OTHER` only. The language of the
description is never used, because a German text often describes an English show (#2523). An operator can also set the
languages in the admin editor. That pins `spokenLanguages`, and the next import keeps the value (#6707).

**A venue can have one house language for all its shows.** Its importer declares it on one of two grounds. The venue
states the language, and the KDoc quotes the statement with its URL. Or the programme is German in practice, and the
KDoc gives the measured share and the date. German in practice needs at least 90% German descriptions among the
language-type events. It also needs no show in another language without an explicit phrase. A mixed programme gets no
house language. A small sample, or one that is mostly `OTHER`, also gets none. An event whose own text states no
language gets the house language, if the event has a language type. An explicit phrase on the event always wins (#2584).

## 3. What is deliberately excluded

Four exclusions, and two formats that are kept out of the default lists (§3.5, §3.7). Each section names the
predicates that implement it, so a rule can be revisited without archaeology.

### 3.1 Sport

**Not imported.** Esports is sport. There is no `SPORT` event type, and mapping fixtures to `OTHER` would bury the concerts they sit among. The arenas force the question rather
than avoid it:

- **Uber Arena / Uber Eats Music Hall** — home to ALBA Berlin and the Eisbären. Roughly a third of the listing is
  basketball and ice hockey. `AegOverviewPageScraper.isSport` drops it, matching both the label and the platform's
  numeric taxonomy.
- **The three Velomax halls** — handball, volleyball and basketball are the biggest strand. `VENUE_EVENT_TYPES`
  simply omits `sport`, so an unmapped row is skipped rather than filed.
- **Tempodrom** — the snooker German Masters plays here each January. The venue publishes no category. The scraper drops a
  row when its title or format line names a sport, for example `Snooker` or `Darts`. An esports tournament is sport, so
  `GeoGuessr` and `E-Sport` also drop a row. `World Championship` alone does not, because a music or dance contest can
  use it.
- **Metropol** — a boxing night plays here, filed under the `Boxing` category. `MetropolOverviewPageScraper.isSport`
  drops a row whose category is `Boxing`, `Boxen` or `Sport`.
- **Columbiahalle** — a boxing night plays here. The venue publishes no category. The scraper drops a row when its title,
  a subtitle line or the teaser names `Boxen`, `Boxing` or `Boxkampf`. It does not read the description, because
  `Boxen` also means loudspeakers.
- **S Arena Bernau** — the LOK Bernau basketball games, a youth tournament and a fight night. BigFeeling files each under
  `Sport`, and `BigFeelingListingPageScraper` drops a card filed under `Sport`.

The consequence is worth stating plainly. **An arena's imported event count is well below what its own programme page
shows**, and that is correct rather than a bug.

### 3.2 Participation formats

Guided tours, workshops, yoga and qigong sessions, environmental-education slots, drop-in handicraft afternoons. These are things you _take part in_, not things
you _go and see_. An open stage, a jam session or a karaoke night is not on this list. People come to watch it, and it
is a recurring night (§5). **A games night is not on this list either**, also when the guests play and nobody performs. It is
a `QUIZ` (§2), like a pub quiz.

**A sing-along is in when acts on stage play or sing, and the audience sings with them.** Frannz Club's `SingAlong`
night and Kulturhaus Spandau's `Das Mitsingding` are examples. A family sing-along is in for the same reason, and §3.5
marks it `for-children`. **A sing-along is out when the audience is the choir.** A choir leader teaches the audience
the songs, and no act is on stage. The `Yes Choir!` evenings are this format. The word `Mitsing` or `sing-along` alone
does not decide it, so a predicate names the choir format and not the word.

**An ice disco is in when the venue bills its DJs.** It is a club night on an ice rink, and the guests come for the DJs.
Komplex Berlin's `… on Ice` nights are examples. It is a `PARTY`.

**A market day is out when the venue bills no act.** A DJ set beside the stalls does not make it a performance.
Lokschuppen's `wieder: BOILER ROOM SETUP + MARKETPLACE` Sundays are this format. The same day is in when the venue
bills an act.

**Gärten der Welt** set the precedent: 28 of its 41 upcoming rows were park activities. Importing them would have
swamped the actual programme — the Arena concerts, the open-air cinema, the park festivals. It would present a concert
venue as a tour operator. Each venue that mixes these into its programme has one predicate, on the signal its page gives:

| Venue                                                                                                           | Predicate                                                                        | Signal                                                                                                                                                                                                                                                                                                                                     |
| --------------------------------------------------------------------------------------------------------------- | -------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| Gärten der Welt                                                                                                 | `GaertenDerWeltFieldMapping.isProgrammeCategory`                                 | The park's activity categories                                                                                                                                                                                                                                                                                                             |
| Urania                                                                                                          | `UraniaEventFields.isParticipationFormat`                                        | The format names a `Workshop`, `Spaziergang` or `Rundgang`                                                                                                                                                                                                                                                                                 |
| Urban Spree                                                                                                     | `UrbanSpreeOverviewPageScraper.isUrbanSpreeWorkshop`                             | The `Workshops` category, or a title that opens with `Workshop`                                                                                                                                                                                                                                                                            |
| silent green                                                                                                    | `SilentGreenEventFields.isSilentGreenTour`                                       | No category, and a title that names a `Führung` or `Rundgang`                                                                                                                                                                                                                                                                              |
| Showfenster Theater                                                                                             | `ShowfensterOverviewPageScraper.isOutOfScope`                                    | The Eventfrog category `kurse-seminare`, unless the text says `tanzen für alle`, and a private `geschlossene Gesellschaft`                                                                                                                                                                                                                 |
| Baiz                                                                                                            | `BaizWebsiteImporter.isProgramme`                                                | An uncategorised radar row that names `Schach`, `Beratung` or `Messer`                                                                                                                                                                                                                                                                     |
| HAU1, HAU2, HAU3                                                                                                | `HauScheduleScraper.isOutOfScope`                                                | The `Workshop` category, and an `Online` piece (§5)                                                                                                                                                                                                                                                                                        |
| Haus der Statistik                                                                                              | `HausDerStatistikMonthPageScraper.isParticipationFormat`                         | Every format tag is `Workshop`, `Werkstatt`, `Treffen`, `Kochen` or `Diskussion`                                                                                                                                                                                                                                                           |
| Alte Münze                                                                                                      | `AlteMuenzeApiScraper.typeOf`                                                    | No category, or only `Führung`, `Workshop` or `Sport`                                                                                                                                                                                                                                                                                      |
| Alte Münze                                                                                                      | `AlteMuenzeApiScraper.isProgramme`                                               | The `Brunch` category, beside any other                                                                                                                                                                                                                                                                                                    |
| LabSaal                                                                                                         | `LabsaalCalendarScraper.isProgramme`                                             | A feed entry outside `Alle Veranstaltungen`, or a `Workshop` or `…kurs` named before any `und` in the title or the page slug                                                                                                                                                                                                               |
| Brotfabrik                                                                                                      | `BrotfabrikApiScraper.isStageProgramme`                                          | Only the categories `Bühne` and `Literatur`: no cinema, courses or gallery days                                                                                                                                                                                                                                                            |
| Café Köpenick                                                                                                   | `programmeType` in `CafeKoepenickCalendarScraper.kt`                             | A title with no band bill, open stage or format word, such as `Küfa` or `Beratung`                                                                                                                                                                                                                                                         |
| Kulturhaus Alte Schule                                                                                          | `AlteSchuleCalendarScraper.isOutOfScope`                                         | A title that names `Saatgut`, a `Tauschbörse`, the `Weiße Tafel`, `Basteln` or a `Workshop`, or a text `Für Mitglieder`: a members' evening                                                                                                                                                                                                |
| ZK/U                                                                                                            | `isZkuParticipationFormat` (`ZkuCalendarScraper.kt`)                             | A market, `Workshop`, `OPENHAUS` open studios, a meeting, a reading group, a course or a game `Tournament`, in the title, the subtitle or the event page's first paragraph                                                                                                                                                                 |
| Passionskirche                                                                                                  | `isOutOfScope` (`PassionskircheOverviewPageScraper.kt`)                          | A caption or teaser that names a `Pop-up-Chor`, a `Gottesdienst` or an `Andacht`                                                                                                                                                                                                                                                           |
| Pastiche                                                                                                        | `PasticheProgrammePageScraper.isOutOfScope`                                      | A title, format line, programme blurb or event page name that names a `Workshop`                                                                                                                                                                                                                                                           |
| Volksbühne                                                                                                      | `VolksbuehneSpielplanScraper.isOutOfScope`                                       | A `Workshop` format label, or a title that opens with `Theaterführung`                                                                                                                                                                                                                                                                     |
| KW Institute for Contemporary Art                                                                               | `isParticipationFormat` (`KwInstituteOverviewPageScraper.kt`)                    | No category, or only `Tour` and `Workshop`. The category decides: `Palm Readings` is a workshop                                                                                                                                                                                                                                            |
| Renaissance-Theater                                                                                             | `RenaissanceTheaterSpielplanPageScraper.isOutOfScope`                            | A title that names a `Führung`: the tour of the house                                                                                                                                                                                                                                                                                      |
| Clärchens Ballhaus                                                                                              | `ClaerchensBallhausCalendarScraper.isOutOfScope`                                 | The `Vortrag` house tour, a `Workshop`, a `Dinner` or the `Weinmahl` dinner, a `Lesetreffen`, or the `YesChoir!` by title or `werdet Teil`. A keyword counts only where a word starts with it, so a `Filmvorführung` stays. A `Dinnershow` stays                                                                                           |
| Kulturhaus Spandau                                                                                              | `KulturhausSpandauApiScraper.isOutOfScope`                                       | The `Führung`, `Workshop` and `Ausstellung` categories, or an `Auktion` in the title or subtitle, whatever its category                                                                                                                                                                                                                    |
| 800A Bar & Cabaret                                                                                              | `EightHundredAHomePageScraper.toEvent`                                           | The `workshop` category: the paid improv and songwriting courses                                                                                                                                                                                                                                                                           |
| Interkosmos                                                                                                     | `InterkosmosApiScraper.event`                                                    | The `Yoga` event type, or a title that names a `Workshop` or `basteln`                                                                                                                                                                                                                                                                     |
| Ballhaus Berlin                                                                                                 | `BallhausBerlinTerminePageScraper.OUT_OF_SCOPE`                                  | The `Vintage Market`, a `Geschlossene Gesellschaft` and the `Yes Choir !` sing-along                                                                                                                                                                                                                                                       |
| Kesselhaus                                                                                                      | `KesselhausCalendarScraper.isInvitationOnly`                                     | A ticket label or subtitle that says `nur für geladene Gäste`, `Geschlossene Gesellschaft` or `Privatveranstaltung`                                                                                                                                                                                                                        |
| Studio IIII                                                                                                     | `StudioIiiiOverviewPageScraper.INVITE_ONLY`                                      | A title that says `INVITE ONLY`, `INVITATION ONLY` or `PRIVATE PARTY`                                                                                                                                                                                                                                                                      |
| Peter Edel                                                                                                      | `isClosedToPublic` (`PeterEdelOverviewPageScraper.parseCard`)                    | A subtitle or ticket status that says `nur für geladene Gäste`, `Geschlossene Gesellschaft` or `Privatveranstaltung`                                                                                                                                                                                                                       |
| Bar Tausend                                                                                                     | `TausendOverviewPageScraper.CLOSED_EVENT_ACT`                                    | The act `Closed Event`: a private booking. The words `geschlossene Veranstaltung` alone are not enough                                                                                                                                                                                                                                     |
| Konrad Tönz                                                                                                     | `NOT_A_NIGHT` (`KonradToenzOverviewPageScraper.kt`)                              | A night named only `Geschlossen`, `Geschlossene Veranstaltung` or `Offener Abend`: the bar is shut, booked or open with no programme                                                                                                                                                                                                       |
| Eschschloraque                                                                                                  | `CLOSED`, `billsOnlyOpeningHours` (`EschschloraqueOverviewPageScraper.kt`)       | An entry named only `Geschlossen` or `Heute Geschlossen`: the bar is shut. Prose that only gives opening hours: the bar is open with no programme                                                                                                                                                                                          |
| Arcanoa                                                                                                         | `isWorkshopOnly`, `isBarOpening` (`ArcanoaOverviewPageScraper.kt`)               | A title that names a `Workshop` or a `Werkstatt`, when no karaoke, open stage, jam, session or concert follows it on the same night. A line that names a `Cocktail` and no performance: the bar is open with no programme                                                                                                                  |
| ausland                                                                                                         | `WORKSHOP`, `BREAK_NOTICE` (`AuslandOverviewPageScraper.kt`)                     | A title that names a `workshop`. A title that ends in `Winter Break`, `Summer Break` or a `…pause`: the house is on its break                                                                                                                                                                                                              |
| B.L.O. Kantine                                                                                                  | `isOutOfScope` (`BloKantineDetailPageScraper.kt`)                                | A post with no `konzert`, `concert` or film tag, and a title that names a `Führung` or a `Workshop`. The site lists yoga, workshops, markets and exhibitions beside the concerts                                                                                                                                                           |
| Weltwirtschaft                                                                                                  | `WeltwirtschaftApiScraper.BRUNCH`                                                | A title that names a `Brunch`                                                                                                                                                                                                                                                                                                              |
| Galiläakirche                                                                                                   | `isOutOfScope` (`GalilaeakircheOverviewPageScraper.kt`)                          | A title that names a `Markt` or an `Auktion`, whatever category it is filed under                                                                                                                                                                                                                                                          |
| Zenner                                                                                                          | `isOutOfScope` (`ZennerApiScraper.kt`)                                           | A title that names a `Flohmarkt`, `Eislaufen`, a `Dinner` or a `Gansessen`: the flea market, the ice-skating slots and the set menus                                                                                                                                                                                                       |
| Frannz Club                                                                                                     | `PARTICIPATION_FORMAT` (`FrannzOverviewPageScraper.kt`)                          | A title that opens `Learn to … Dance`, or names a `Tanzkurs`: the Swing Patrol class                                                                                                                                                                                                                                                       |
| Panke Culture                                                                                                   | `MARKET_TITLE` (`PankeProgrammePageScraper.kt`)                                  | A title that names a `Markt` or a `Market`: the Code Green market on Sunday afternoons                                                                                                                                                                                                                                                     |
| Colosseum                                                                                                       | `billsMarket` (`ColosseumOverviewPageScraper.kt`)                                | A title word that ends in `markt`, or the word `market`: the `Weihnachtsrodeo` design market                                                                                                                                                                                                                                               |
| Backsteinboot                                                                                                   | `BacksteinbootProgrammePageScraper.isOutOfScope`                                 | A format line that names only a `WORKSHOP`, a `MARKET` or `OPEN STUDIOS`, or a title that names a `Markt` or a `Market`. A `WORKSHOP, SONIC NEST & CLUB` night stays                                                                                                                                                                       |
| Clash                                                                                                           | `billsMarket` (`ClashOverviewPageScraper.kt`)                                    | A title word that ends in `markt`, or the word `market`: the `TATTOO XMAS - MARKET` tattoo and craft market                                                                                                                                                                                                                                |
| Festsaal Kreuzberg                                                                                              | `FOOD_FAIR` (`FestsaalApiScraper.kt`)                                            | A food festival, food fair, food market or street-food day in the title or the genre: the `Pink Food Festival`. A market stays, typed OTHER                                                                                                                                                                                                |
| Frachtkante                                                                                                     | `billsMarket` (`FrachtkanteOverviewPageScraper.kt`)                              | A title word that ends in `markt`, or the word `market`: the `khisdapaze Wintermarkt`                                                                                                                                                                                                                                                      |
| MAAYA                                                                                                           | `billsMarket` (`MaayaApiScraper.kt`)                                             | A title, or a description's first paragraph, with a word that ends in `markt` or the word `market`: the `MAAYA Christmas` Creative Market                                                                                                                                                                                                  |
| SO36                                                                                                            | `isOutOfScope` (`So36DetailPageScraper.kt`)                                      | A title word that ends in `markt`, or the word `market`: the `NACHTFLOHMARKT` flea market                                                                                                                                                                                                                                                  |
| BKA Theater                                                                                                     | `billsMarket` (`BkaTheaterSpielplanPageScraper.kt`)                              | A title or badge with a word that ends in `markt`, or the word `market`: the `Last minute Weihnachtsmarkt`                                                                                                                                                                                                                                 |
| Ratibortheater                                                                                                  | `SCHOOL_GROUPS` (`RatibortheaterSpielplanScraper.kt`)                            | A title whose second line says `Show überwiegend für Schulgruppen`: a show the house plays for school classes                                                                                                                                                                                                                              |
| Theater der kleinen Form                                                                                        | `GROUPS_ONLY` (`TheaterDerKleinenFormHomePageScraper.kt`)                        | A performance whose row says `für Kindergruppen`: a morning show only Kita and school groups can book                                                                                                                                                                                                                                      |
| Badehaus                                                                                                        | `BadehausDetailPageScraper.isOutOfScope`, `WORKSHOP_TITLE`                       | The event page's `Interactive` category: the `Café com Samba` dance workshop. A title that names a `Workshop`, also when the event page does not load                                                                                                                                                                                      |
| Duncker Club                                                                                                    | `MARKET` (`DunckerOverviewPageScraper.kt`)                                       | A name or style line that names a `Market` or ends in `markt`: the `Dark Market` design and flea market                                                                                                                                                                                                                                    |
| Astra Kulturhaus                                                                                                | `billsMarket` (`AstraOverviewPageScraper.kt`)                                    | A title word that ends in `markt`, or the word `market`: `THE BIG QUEER MARKET`                                                                                                                                                                                                                                                            |
| Mehringhof-Theater                                                                                              | `MehringhofProgrammPageScraper.DARK_DAY`                                         | A row titled `keine Vorstellung`, with or without a clock: a dark day (event 22818)                                                                                                                                                                                                                                                        |
| ufaFabrik                                                                                                       | `billsMarket` (`UfaFabrikMonthPageScraper.kt`)                                   | A title or subtitle with a word that ends in `markt`, or the word `market`: the `Winterzauber unterm Zelt` Wintermarkt                                                                                                                                                                                                                     |
| ufaFabrik                                                                                                       | `UfaFabrikMonthPageScraper.KITA_GROUPS_ONLY`                                     | A title that ends in `Für Kitas`: a morning show that only Kita groups can book (event 22836)                                                                                                                                                                                                                                              |
| House of Music Berlin                                                                                           | `billsMarket` (`HouseOfMusicOverviewPageScraper.kt`)                             | A title word that ends in `markt`, or the word `market`: the `Gear Market / Instrumenten Flohmarkt` for musicians                                                                                                                                                                                                                          |
| L.U.X                                                                                                           | `CLOSED`, `BREAK` (`LuxOverviewPageScraper.kt`)                                  | A night named `geschlossen` or `closed`: the bar is shut. A title that names a `Winterpause`, `Sommerpause` or `Weihnachtspause`: the house is on its break                                                                                                                                                                                |
| Zosch                                                                                                           | `isClosureNotice`, `PAUSE_NOTICE` (`ZoschOverviewPageScraper.kt`)                | A night titled as a closure, or one that says the programme pauses: `Programm pausiert`, `Winterpause`. The house is on its break (event 20728)                                                                                                                                                                                            |
| Sisyphos                                                                                                        | `CLOSED` (`SisyphosCalendarScraper.kt`)                                          | A title or subtitle that names `geschlossen` or `closed`: the club is shut that weekend                                                                                                                                                                                                                                                    |
| Humboldt Forum                                                                                                  | `PARTICIPATION` (`HumboldtForumApiScraper.kt`)                                   | The `Führung`, `Workshop`, `Drop-In`, `Fortbildung`, `Meetup` and `Vorführung` categories, or a subline that opens `World Café` or `Ausstellungsgespräch`                                                                                                                                                                                  |
| Crack Bellmer                                                                                                   | `WORKSHOP_TITLE` (`CrackBellmerOverviewPageScraper.kt`)                          | A title that names a `Workshop`. The lineup field of a workshop names the collectives on its panel                                                                                                                                                                                                                                         |
| Kulturhaus Insel                                                                                                | `WORKSHOP` (`InselApiScraper.kt`)                                                | A title that names a `Workshop`: the `My First Groove` drum workshop for children                                                                                                                                                                                                                                                          |
| Radialsystem                                                                                                    | `RadialsystemOverviewPageScraper.isOutOfScope`                                   | The `Workshop` tag alone, or beside another tag when the title or subtitle names a `Workshop` or an `Embodied Practice` session                                                                                                                                                                                                            |
| Radialsystem                                                                                                    | `COMPANION_ROOM` (`RadialsystemOverviewPageScraper.kt`)                          | A subtitle that names a `Resting Room`: a tea room and library beside a series, where nothing is performed                                                                                                                                                                                                                                 |
| TD Berlin                                                                                                       | `TdBerlinPlay.isFoyerCompanion`                                                  | A short film shown in the foyer before and after another play's performances. Its page names the play, and it has no time of its own                                                                                                                                                                                                       |
| Torhaus Berlin                                                                                                  | `FOOD_ROW` (`TorhausBerlinOverviewPageScraper.kt`)                               | A title that names the `Küfa` community dinner, `Cooking`, `Baking` or `Soup`: a food row                                                                                                                                                                                                                                                  |
| Lindenpark                                                                                                      | `LindenparkEventPageScraper.outOfScope`                                          | Only a course, camp or market category (`Flohmarkt`, `Kurs`, `Camps`), or a competition with a `Startgebühr`                                                                                                                                                                                                                               |
| Bürgerhaus Neuenhagen                                                                                           | `BuergerhausNeuenhagenListingPageScraper.inScope`                                | The title: a `MITMACH` dance, the `Senioren-Universität` lectures, a `Flohmarkt`, a `Blutspende`, a `Chorprobe`, or the tax office's `Finanzamt vor Ort` session                                                                                                                                                                           |
| freiheit fünfzehn                                                                                               | `NOT_PROGRAMME` (`FreiheitFuenfzehnOverviewPageScraper.kt`)                      | A title that names `Bierpong` or `Weihnachtsbaumverbrennen`, or has a word that ends in `markt`: the beer pong cup the guests play, the tree burning in the beer garden                                                                                                                                                                    |
| freiLand Potsdam                                                                                                | `inScope` (`FreilandListingPageScraper.kt`)                                      | A `Beratung`, `Bildung`, `Workshop`, `Werkstatt` or `Jugendarbeit` category, or categories with no stage one: the `Tresen` bar nights                                                                                                                                                                                                      |
| Bergwerk-Club                                                                                                   | `PARTICIPATION` (`BergwerkMonthPageScraper.kt`)                                  | A title that names `paint`: the `PAINTWERK` evening, where the guests paint on canvas to techno                                                                                                                                                                                                                                            |
| Waschhaus Potsdam                                                                                               | `WaschhausApiScraper.inScope`                                                    | The `Workshop` and `Markt` categories, a `Turnier`, and the `drum klub`: the audience plays the drums. The `JugendFEIER`: a coming-of-age ceremony is not a show                                                                                                                                                                           |
| fabrik Potsdam                                                                                                  | `isOutOfScope` (`FabrikPotsdamSpielplanScraper.kt`)                              | A title that opens `Swingtee` or `Tango Café`, practice sessions that teachers lead, or names `Cooking`; a room not named `fabrik…`                                                                                                                                                                                                        |
| Deutsches Theater                                                                                               | `isSchoolVisit`, `isOutOfScope` (`DeutschesTheaterSpielplanScraper.kt`)          | The stage `Mobil`: a play that the house takes to a school. A stage that is not one of the house's, or a title that names a `Führung` or a `Workshop`. A public rehearsal stays, because the audience watches it                                                                                                                           |
| Maxim Gorki Theater                                                                                             | `isOutOfScope` (`GorkiSpielplanScraper.kt`)                                      | A room that is not one of the house's, as the Kronprinzenpalais. A title that names a `Workshop` or a `Führung`, or that opens with `Einführung` or `Nachgespräch`: the talk before or after one performance                                                                                                                               |
| Sophiensæle                                                                                                     | `OUT_OF_SCOPE` (`SophiensaeleProgrammScraper.kt`)                                | A format chip that names a `Workshop`, a `Führung` or a `Warm-up`: the audience takes part                                                                                                                                                                                                                                                 |
| Berliner Ensemble                                                                                               | `isOutOfScope` (`BerlinerEnsembleSpielplanScraper.kt`)                           | A title that names a `Führung`, as the `Historische Führung`. A title that opens with `Einblicke:`: the open-space and workshop sessions for the public in the Gartenhaus. A subtitle `Exklusiv für den BE-Freundeskreis`: a rehearsal visit or a talk for the members only                                                                |
| Hans Otto Theater                                                                                               | `HansOttoTheaterSpielplanScraper.isOutOfScope`                                   | A stage line that is not one of the house's (`zu Gast im Brandenburger Theater`), or a title that names a `Führung`                                                                                                                                                                                                                        |
| Theaterschiff Potsdam                                                                                           | `TheaterschiffPotsdamSpielplanScraper`, `TheaterschiffPotsdamProduction.applyTo` | A card or a showing's page whose place (`Ort:`) is not the ship                                                                                                                                                                                                                                                                            |
| Berliner Kriminal Theater                                                                                       | `ELSEWHERE` (`BerlinerKriminalTheaterSpielplanScraper.kt`)                       | A row whose format line places it on a ship or in a restaurant, as the `EISKALT` whisky readings on the Restaurantschiff Captn Schillow                                                                                                                                                                                                    |
| RambaZamba Theater                                                                                              | `RambaZambaProduction.applyTo` (`RambaZambaProductionPageScraper.kt`)            | A production whose credit line places it `im Prater`: the guest run at the Volksbühne Prater, which that venue imports                                                                                                                                                                                                                     |
| Apostel-Paulus-Kirche                                                                                           | `isOutOfScope` (`ApostelPaulusKircheWidgetScraper.kt`)                           | A `Gottesdienst` category, or a title that names a service, a `Christmette`, an `Andacht` or a `Segen`: the weekly `Marktmusik mit Segen`                                                                                                                                                                                                  |
| Kaiser-Wilhelm-Gedächtnis-Kirche                                                                                | `isOutOfScope` (`GedaechtniskircheCalendarScraper.kt`)                           | A title that names a service (`Gottesdienst`, `Vesper`, `Mette`, `Andacht`, `Christnacht`, `Musik und Wort`), a talk, a tour, a commemoration (`Gedenken`), a parish date or the church shut: the weekly `Fürbittandacht`, the `Orgelmusik mit Orgelführung`. The monthly `BlueChurch`, a jazz, pop and gospel service, stays as a concert |
| T-Werk                                                                                                          | `isOutOfScope` (`TWerkProgrammScraper.kt`); `withProduction`                     | Ecstatic Dance Potsdam, a `Tanzworkshop` everyone dances at; a date the production page places at another house, such as WOW in the Waschhaus Arena                                                                                                                                                                                        |
| The Playce                                                                                                      | `isAtThePlayce`, `isOutOfScope` (`ThePlayceEventsPageScraper.kt`)                | An entry elsewhere in the quarter, by its place line. The types `Market`, `Shopping`, `Fashion` and `Sport`, or a title that names a `Workshop` or a `Markt`. The weekly board game night stays, as a `QUIZ`                                                                                                                               |
| Neue Kammerspiele                                                                                               | `NeueKammerspieleApiScraper.programmeType`, `isFilm`                             | A film: no stage category (`Theater`, `Konzert`, `Comedy`, `Lesung`, `Vortrag`) and a category beside the admission tags, or a cinema language mark in the title, such as a concert film's `(OmU)`                                                                                                                                         |
| Scala Kulturpalast                                                                                              | `ScalaApiScraper.scrape`                                                         | A film: a showing with a `movieId`. Cineamo gives a stage show none                                                                                                                                                                                                                                                                        |
| Klubhaus Ludwigsfelde                                                                                           | `isOutOfScope` (`KlubhausLudwigsfeldeOverviewPageScraper.kt`)                    | The `Kino` category: the Klubkino films in the basement cinema                                                                                                                                                                                                                                                                             |
| Kulturgießerei                                                                                                  | `OUT_OF_SCOPE` (`KulturgiessereiListingPageScraper.kt`)                          | The `Treffen` category (the Café INTERNATIONAL, the FLINTA\*-Tresen, the bar evenings, the Musikwerkstatt) and the `Aktion` category (the blood drive)                                                                                                                                                                                     |
| Parkaue                                                                                                         | `ParkaueProductionPageScraper.feeText`; `withProduction`                         | A production page whose `Kosten` block names a `Workshop`: the `Erinnern und Empowern` workshop that school classes book                                                                                                                                                                                                                   |
| Heimathafen Neukölln                                                                                            | `isInfoEvening` (`HeimathafenApiScraper.kt`)                                     | A description that names an `Info-Abend` or `Infoabend`, or a title or subtitle that names an `Infotreffen`, whatever the category. A show whose text names an `Infotreffen` stays                                                                                                                                                         |
| Stadthalle Falkensee                                                                                            | `NO_PROGRAMME` (`StadthalleFalkenseeOverviewPageScraper.kt`)                     | A title or text that names a `Netzwerkfrühstück` or a `Steuererklärung`: the town's breakfast for founders and the tax office's ELSTER session                                                                                                                                                                                             |
| Orangerie Oranienburg                                                                                           | `OrangerieOranienburgEventPageScraper.eventTypeOf`                               | A page with no stage category: only `Essen und Trinken`, a tour, a workshop or a market. A crime dinner filed under food and theatre stays                                                                                                                                                                                                 |
| Zeiss-Großplanetarium, Archenhold-Sternwarte, Wilhelm-Foerster-Sternwarte, Planetarium am Insulaner, Helleum II | `PlanetariumApiScraper.inScope`                                                  | The `Kino` and `Workshops & Kurse` categories beside any other. A `Sternwarte` row that is no dome show: the observing nights and the tours. A row filed only under `Planetarium`, `Wissenschaftstheater` or `Kita & Schule`: the regular dome shows and the group bookings                                                                |
| Haus der Sinne                                                                                                  | `HausDerSinneApiScraper` (`PARTICIPATION_CATEGORIES`)                            | The `Workshop/Tanzunterricht` or `Tango Práctica` category: the tango classes, the prácticas and the Tuesday class before its milonga                                                                                                                                                                                                      |
| WABE                                                                                                            | `WORKSHOP` (`WabeMonthPageScraper.kt`)                                           | A category that names a `Workshop`: the `Improtheater-Workshop` Sundays                                                                                                                                                                                                                                                                    |

A market in a venue's feed stays out, a Christmas market too. Christmas markets get their own page, entered by hand
(§3.7). The predicates above do not change for it.

A title that names an in-scope format wins at Urania. `Das philosophische Pubquiz` has the format `Workshop`, and it is a
quiz. Arcanoa's `Songwriting workshop` stays, because karaoke follows it on the same night.
Humboldthain's `Vinyl Workshop` stays for the same reason: its open decks follow.

At the Humboldt Forum, a `World Café` is a table discussion that visitors join. An `Ausstellungsgespräch` is a talk in
the galleries, close to a tour. Both are filed under `Gespräch`. The `Nhé’ẽ` talk circles name their speakers, so they stay. A `Vorführung` is a demonstration in the galleries, for example the tea ceremony `Chanoyu`. It is close to a tour, so it drops too.

Note the deliberate asymmetry. A row with **no** category is kept. The park files its one-off evening events under no
category at all: a games night, a quiz show. Dropping an uncategorised row would lose them.

### 3.3 Trade fairs and conferences

Not modelled and not imported. Arena Berlin is the clearest case. All five of its upcoming entries were trade fairs:
deGUT, BUCHBERLIN, Einstieg Berlin. That is why it sits in _Blocked_ despite being trivially scrapable, and the blocker
there was never the markup.

Eleven imported venues mix one into their programme. Each drops it on the words its page uses:

| Venue                 | Predicate                                                     | Signal                                                           |
| --------------------- | ------------------------------------------------------------- | ---------------------------------------------------------------- |
| Uber Eats Music Hall  | `billsTradeFairOrConference` (`TradeFair.kt`)                 | A `…messe`, `Konferenz`, `Conference`, `Kongress` or `B2B`       |
| Theater im Delphi     | `billsTradeFairOrConference`                                  | The same words in the title                                      |
| silent green          | `SilentGreenEventFields.isSilentGreenConference`              | `Konferenz` the only category label, or the same words           |
| Alte Münze            | `AlteMuenzeApiScraper.isProgramme`                            | The `Tagung` category, or the same words in the title            |
| ZK/U                  | `billsTradeFairOrConference`                                  | The same words in the title or the subtitle                      |
| Pastiche              | `PasticheProgrammePageScraper.isOutOfScope`                   | A `Fair` in the title, the format line or the event page name    |
| Humboldt Forum        | `typeOf` (`HumboldtForumApiScraper.kt`)                       | The `Konferenz/Symposium` category, which gives no type          |
| House of Music Berlin | `HouseOfMusicOverviewPageScraper.isConference`                | The same words in the title, or the name `MetalCon`              |
| Radialsystem          | `TRADE_PROGRAMME` (`RadialsystemOverviewPageScraper.kt`)      | The name `Berlinale Talents`, a programme for film professionals |
| Bürgerhaus Neuenhagen | `billsTradeFairOrConference`                                  | The same words in the title (`Hochzeitsmesse`)                   |
| Klubhaus Ludwigsfelde | `isOutOfScope` (`KlubhausLudwigsfeldeOverviewPageScraper.kt`) | The `Buchmesse` category: the WortREICH book fair                |

A bare `Messe` is not a fair: SO36 bills a band of that name.

### 3.4 Classical concerts and orchestras

**Not a taste judgement. A data-model one.** Classical fits the existing `CONCERT` type perfectly well. The shape of
the data differs: an orchestra or ensemble plus a conductor plus soloists, rather than a headliner with support. The
`ArtistRole` vocabulary and the genre taxonomy both need a decision before an orchestral house can be imported
honestly.

An orchestra that accompanies a staged show does not make the show a classical concert. Tempodrom's `Roncalli und
Deutsches Symphonie-Orchester Berlin` is a circus gala, so it stays as a `SHOW` and bills no artist.

A recording of an orchestra is not a classical concert either. The Zeiss-Großplanetarium's `Schallbrücken` nights play a
recorded concert of the Rundfunk-Sinfonieorchester under the dome, with nobody on stage. They stay as a `SHOW` and bill no artist.

A house that mixes classical nights into a varied programme drops them by title. Bürgerhaus Neuenhagen drops its
`Kammerkonzerte Neuenhagen` series and the concerts of a `Staatsorchester`. The Stadthalle am Steintor drops a night
whose page text bills a `Konzertorchester`, `Sinfonieorchester`, `Staatsorchester`, `Kammerorchester` or a `Philharmonie`.
The Apostel-Paulus-Kirche drops a night that bills an orchestra, or whose title names a period or a canon composer
(`Barock`, `Händel`, `Beethoven`). Its Candlelight nights stay in. The Kaiser-Wilhelm-Gedächtnis-Kirche drops an organ recital, its `Orgelsommer` series, a choir (`Solistenchor`, `Ensemble Memoria`) and an orchestra by title. It also drops a title that names a period, a sacred form or a canon composer (`Kantate`, `Passion`, `Mozart`). Its InSpirit jazz series always stays. A gospel night stays, although it bills a choir. CTM's experimental nights at the organ stay too. The Neue Kammerspiele drop the live broadcast of a Berliner Philharmoniker concert in their cinema.
The Deutsche Oper Berlin keeps a night on its own stages only when its `ContentCategory` is a music category: `Pop`, `Jazz`, `Folk`, `Sonstige Musik` or `Neue Musik`.
This drops opera, ballet, `Klassik`, `Kammermusik`, tours, the Unlimited Salon's talks and the Atelier workshops. It keeps the Tischlereikonzerte by title, although the house files them as `Klassik`.
It also drops the children's productions and the nights that the house lists at another venue. The `Pop` nights, Late Night and Glam Night, are club nights and import as `PARTY`.
The Klubhaus Ludwigsfelde files its classical nights under the `Klassik` category, and its importer drops that category. The Orangerie Oranienburg drops the `Klassisches Konzert / Oper` category of the town's calendar.
The Kulturhaus Babelsberg drops the `Musikalische Soireen`, recitals by students of the Universität der Künste.
The Stadtklubhaus Hennigsdorf drops the concerts of the Musikschule Hennigsdorf, recitals by its pupils.

**RBB Sendesaal is the live example.** Its scraping is solved. The ROC calendar is server-rendered and attributes each
concert to a venue, so `.ConcertListItem-location` is the only filter needed. It sits in _Blocked_ on **scope, not on
scraping**. Answer §5's first question and the importer is a short job.

### 3.5 Children's shows

**Imported, marked `for-children`, and kept out of the default lists.** A puppet show for a Kita group at 10:00 is not
an evening on a stage for an adult audience. The same is true for a family sing-along on a Saturday afternoon. But a
parent looks for these shows, so the importers keep them and set the `for-children` event feature (#3796). The public
API lists such an event only when the request asks for it. A request asks for it with `feature=for-children`, or with
a venue, artist, promoter, festival or text filter. The event page and the venue page always show it.
The page `/for-children` lists them all, and the footer links to it (#5079).

The feature does not change the type. A children's concert is a `CONCERT`, and a puppet show is a `SHOW`.

A show with a minimum age of 10 or more, such as "ab 12 Jahren" or "ab 13 Jahre", is not marked. A children's band on a real stage is
not marked, such as `Deine Freunde` at Tempodrom or `Lichterkinder` at Uber Eats Music Hall. Nothing on those pages
marks a show for small children, and adults go to these concerts too.

| Venue                                                                                                                    | Predicate                                                                             | Signal                                                                                                                                                                                                        |
| ------------------------------------------------------------------------------------------------------------------------ | ------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Peter Edel, Wühlmäuse, SO36, Renaissance-Theater, BKA Theater, Volksbühne, Columbia Theater, CAPITOL Königs Wusterhausen | `childrensShowPhrase` (`ChildrensShow.kt`), on title + subtitle                       | `für Kinder`, a `Familien-` show, a `Kinder…` format, an age range (`0-18 Monate`, `ab 4 Jahre`)                                                                                                              |
| ufaFabrik                                                                                                                | `childrensPriceLabel` (`UfaFabrikMonthPageScraper.kt`)                                | A price per child, per Kita child or per Erzieher\*in, or a genre label that starts with `Kinder`                                                                                                             |
| Showfenster Theater                                                                                                      | `ShowfensterOverviewPageScraper.childrensPhrase`                                      | The Eventfrog category `kinderveranstaltungen`, or `childrensShowPhrase` on title + description                                                                                                               |
| Peter Edel                                                                                                               | `PeterEdelOverviewPageScraper.parseCard`                                              | The venue's category `kinder`                                                                                                                                                                                 |
| Brotfabrik                                                                                                               | `BrotfabrikApiScraper.childrensPhrase`                                                | `childrensShowPhrase` on title + description, an age range such as `4 – 8 Jahren`, `Kindershow`                                                                                                               |
| Clärchens Ballhaus                                                                                                       | `childrensShowPhrase`, on the title and the calendar text                             | The same words as above                                                                                                                                                                                       |
| Kulturhaus Spandau                                                                                                       | `KulturhausSpandauApiScraper.childrensPhrase`                                         | The `Kinder und Familie` category, a `maximum_age` of 12 or less, or `childrensShowPhrase`                                                                                                                    |
| Kesselhaus                                                                                                               | `KesselhausCalendarScraper`                                                           | The calendar category `Kinder`                                                                                                                                                                                |
| ZIMMER 16                                                                                                                | `Zimmer16OverviewPageScraper`, on the homepage and `programm-fuer-kinder-mikado-e-v/` | A title that ends in `(Kinder)`                                                                                                                                                                               |
| Zebrano-Theater                                                                                                          | `ZebranoTheaterKinderprogrammPageScraper`, on `kinderprogramm.html`                   | Every public performance on that page. The age is the phrase                                                                                                                                                  |
| Pfefferberg Theater                                                                                                      | `PfefferbergTheaterCalendarPageScraper`, `CHILDRENS_CATEGORY`                         | The `Kindertheater` category, `childrensShowPhrase` on title + subtitle, or a fairy tale's family or school audience line                                                                                     |
| fabrik Potsdam                                                                                                           | `childrensPhrase` (`FabrikPotsdamSpielplanScraper.kt`)                                | An age under ten in the title (`(3+)`), or the `Dance for young audience` genre                                                                                                                               |
| Deutsches Theater                                                                                                        | `DeutschesTheaterSpielplanScraper.childrensPhrase`                                    | An `Altersempfehlung: ab Klasse 4` or lower, or `childrensShowPhrase` on title + credits. The youth plays of DT Jung\* start at year 8, so they stay unmarked                                                 |
| Hans Otto Theater                                                                                                        | `HansOttoTheaterSpielplanScraper.childrensMark`                                       | An age line under ten (`6+ / 9+`), or the `Junges Hans Otto` badge                                                                                                                                            |
| T-Werk                                                                                                                   | `TWerkProgrammScraper`                                                                | An age under ten in the title (`(4+)`)                                                                                                                                                                        |
| The Playce                                                                                                               | `ThePlayceEventsPageScraper`, on the entry types                                      | The calendar's own type `Kids`                                                                                                                                                                                |
| Neue Kammerspiele                                                                                                        | `childrensShowPhrase`, on the title                                                   | `für Kinder`, a `Familien-` show, a `Kinder…` format or an age range in the title                                                                                                                             |
| Klubhaus Ludwigsfelde                                                                                                    | `childrensShowPhrase` (`KlubhausLudwigsfeldeOverviewPageScraper`), on the category    | The `Familienshow` and `Familienkonzert` categories                                                                                                                                                           |
| LabSaal                                                                                                                  | `childrensShowPhrase`, on the title                                                   | `Theater für Kinder: …`                                                                                                                                                                                       |
| Humboldt Forum                                                                                                           | `HumboldtForumApiScraper.childrensAudience`, `childrensPhrase`                        | `Kinder und Familien` as the only target group, a `Kinder (…)` age label, the series `Bilderbuchkino` or `Geschichtentheater` in `partof`, a `Bilderbuch…` title, or `childrensShowPhrase` on title + excerpt |
| FEZ-Berlin                                                                                                               | `FezSpielplanPageScraper`                                                             | Every performance: FEZ plays only for children. The age line is the phrase                                                                                                                                    |
| Theater an der Parkaue                                                                                                   | `ParkaueMonthPageScraper`                                                             | An age under 10 (`(6+)`); without an age, `childrensShowPhrase` on the subtitle (`Familienkonzert`). A 10+ play stays unmarked                                                                                |
| Lindenpark                                                                                                               | `LindenparkEventPageScraper`                                                          | The `Kinder` category, a `Kinderkonzert` label, `childrensShowPhrase` on title + labels, or a `KINDERFASCHING` title                                                                                          |
| Bürgerhaus Neuenhagen                                                                                                    | `BuergerhausNeuenhagenEventPageScraper`                                               | `childrensShowPhrase` on title + text (`empfohlen für Kinder ab 3`), `Kita- und Vorschulkinder` in the text, or `Puppentheater` in the title                                                                  |
| Stadthalle Falkensee                                                                                                     | `StadthalleFalkenseeOverviewPageScraper`, `FAMILY_SHOW`                               | `childrensShowPhrase` on the title and the text, or `Familienmusical`, `Familientheater`, `Kinder von 5-99` or a spelled-out age such as `ab vier Jahren` in the text                                         |
| Stadthalle am Steintor, S Arena Bernau, Ofenhaus am Gaswerk                                                              | `BigFeelingListingPageScraper`                                                        | The `Für Kinder` category; filed under it alone, the night is a `SHOW`                                                                                                                                        |
| Parkdeck Eventlocation                                                                                                   | `childrensShowPhrase` (`ParkdeckApiScraper`), on title + subtitle                     | The `Kinderdisco` in the subtitle of the `PARTYKIDS` afternoons                                                                                                                                               |
| Kulturgießerei                                                                                                           | `KulturgiessereiListingPageScraper`                                                   | The `Für Kinder` category, or `childrensShowPhrase` on the title. The category types nothing, so the title does: the `KinderKino` afternoons are a `SCREENING`                                                |
| Kulturhaus Babelsberg                                                                                                    | `childrensShowPhrase` (`KulturhausBabelsbergListingPageScraper`), on title + subtitle | The age in the subtitle: `Puppentheater (ab 3 Jahre)`                                                                                                                                                         |
| Orangerie Oranienburg                                                                                                    | `OrangerieOranienburgEventPageScraper`, `CHILDREN`                                    | The `Kinder und Jugendliche` category, or `childrensShowPhrase` on the title                                                                                                                                  |
| Stadtklubhaus Hennigsdorf                                                                                                | `StadtklubhausHennigsdorfEventPageScraper.childrensPhrase`, on the title              | `childrensShowPhrase` on the title, or a `Kinder- und Familientheater` title                                                                                                                                  |
| Zeiss-Großplanetarium, Archenhold-Sternwarte, Wilhelm-Foerster-Sternwarte, Planetarium am Insulaner, Helleum II          | `PlanetariumApiScraper.isChildrensShow`                                               | The `Kinder & Familie` category with an age under ten. A children's dome show stays, though the regular dome shows go (§5)                                                                                    |
| Kaiser-Wilhelm-Gedächtnis-Kirche                                                                                         | `childrensShowPhrase` (`GedaechtniskircheCalendarScraper.kt`), on the title           | The same words as above. A children's choir or organ concert is dropped first as classical (§3.4)                                                                                                             |
| Theater JARO                                                                                                             | `TheaterJaroSpielplanScraper`                                                         | Every row: the house plays only for children. The phrase is the row's age range (`Ab 3 – 8 Jahre`)                                                                                                            |
| Theater der kleinen Form                                                                                                 | `TheaterDerKleinenFormHomePageScraper`                                                | Every row: the house plays only for children. The phrase is the row's age (`ab 3 Jahre`)                                                                                                                      |
| Monster Ronson's Ichiban Karaoke                                                                                         | `MonsterRonsonsOverviewPageScraper.FAMILY_NIGHT`                                      | A card whose title or teaser says `All Ages` or `the whole family`: the karaoke afternoon for kids with their parents                                                                                         |

`childrensShowPhrase` leaves a band named after children (`Muttis Kinder`) and a show for ten and up (`ab 12 Jahren`)
unmarked. A new venue with children's shows calls it when its page uses these words, or gets its own signal. Record it
here. A venue that plays only for young audiences is in scope too (#5076). FEZ plays only for children, so its importer
marks every event. Theater an der Parkaue also plays for teenagers, so the age decides there, as above.

### 3.6 Programme announcements

A listing item that announces a run of nights is not an event. The nights are listed on their own, so the item
only duplicates them.

| Venue        | Predicate                                                        | Signal                                                                                     |
| ------------ | ---------------------------------------------------------------- | ------------------------------------------------------------------------------------------ |
| Tresor       | `PROGRAMME_DATE_RANGE` (`TresorOverviewPageScraper.kt`)          | A title that spans days (`28.12 - 02.01`) on an item that bills no one                     |
| Radialsystem | `withoutFestivalPointers` (`RadialsystemOverviewPageScraper.kt`) | A row that links a festival page, on a day that lists an event of that festival on its own |

An item that spans days and bills a line-up stays, because it is one event over several days.

### 3.7 Christmas markets

**Entered by hand, marked `christmas-market`, and kept out of the default lists** (#4972). A Christmas market is not
an evening on a stage, so no list shows it. But visitors look for the markets in the season. The page
`/christmas-markets` lists them, with a map. The home page links to it from 10 November to 6 January.

- **One market is one event**, from its first day to its last (`endDate`), at a venue of its own. The opening hours change
  per weekday, so they go into the description. The entry fee goes into the price fields, or into the price note when it
  depends on the day or the hour.
- **A market has the type `OTHER`, no start time and no genre.** The data-quality checks of these three fields do not
  count it (#5038). All other checks count it.
- **The facts come from each market's own site**, or from its organiser. A list of markets in the press is for discovery
  only. Its text is not copied.
- **The page lists the season's public markets**: Christmas markets, winter craft markets and Christmas funfairs. A
  bazaar, a flea market and a market run by a shop, such as a wine merchant, stay out.
- **Each market has one or two kinds**, set by hand as the feature `christmas-market-<kind>` (#5007). The kinds are
  `traditional`, `historic`, `craft`, `funfair`, `kiez` and `alternative`. The markets page filters by kind.
- **Visitors browse the markets on their page only** (#5019). The feature filter of the events list shows neither the
  market nor its kinds. On the event page, the market's feature pills open the markets page.
- **A market in a venue's feed still stays out** (§3.2). The scrapers do not mark it, because the page is entered by hand.
- The public API lists such an event only when the request asks for it. The request names `feature=christmas-market`,
  or a venue, artist, promoter, festival or text filter. The event page and the venue page always show it.
- A concert on a market stage is a normal event and stays in every list.

## 4. What is in scope, and sometimes surprises people

- **Not just live music.** A theatre, a comedy club or an arena-scale room is in scope. **Bar jeder Vernunft** set that precedent: its programme is imported,
  with the venue's own genre deciding whether a night is a `CONCERT` or a
  `SHOW`.
- **Not just techno.** This is the point of the project, and a scope document should repeat it, because Berlin
  aggregators pull hard in that direction. Punk, jazz, indie, metal, cabaret and singer-songwriter nights are as in
  scope as a Berghain listing.
- **Not just ticketed events.** Free events are detected and badged at import.
- **Wrestling is a show, not sport.** A wrestling night is staged and scripted, so it is in scope as a `SHOW`, like burlesque and circus. Boxing is
  a real contest, so it stays out ([§3.1](#31-sport)). `EventTypeMapping.SHOW_TITLE_KEYWORDS` types a wrestling title as a `SHOW` (#3158).
- **A listening session is in scope.** A venue that plays an album or a curated set on its sound system runs a night of its programme, even with
  nobody on stage. Unkompress and silent green run such nights. Type it `OTHER`. Bill the album's artist only when the artist attends, and bill the
  host who presents the music.
- **Venue categories imported today**: clubs (52), bars (35), techno clubs (31), concert halls (30), open-air spaces (13), arenas (3), theatres (2), comedy
  clubs (1).

## 5. Coverage decisions

Each of these changes what the app _is_, so **none may be settled by an importer PR.** The first five were decided on
2026-08-08, the recurring nights on 2026-09-30, online-only livestreams on 2026-10-04, and the children's shows on 2026-10-24.
The operator decided the planetarium dome shows on 2026-12-17, and the long-running shows on 2026-12-21.
The one that is still open is open on _sequencing_, not on principle.

| Question                                                                                     | Decision                      | Blocked on       | What it costs                                                                                                                                   |
| -------------------------------------------------------------------------------------------- | ----------------------------- | ---------------- | ----------------------------------------------------------------------------------------------------------------------------------------------- |
| **Comedy clubs?** (Comedy Café Berlin, Quatsch Comedy Club, …)                               | ✅ **Yes**                    | nothing          | Cheapest of the eight. Cosmic Comedy is already imported, so this is more venues in a category that exists                                      |
| **Theatres?** (Volksbühne, Schaubühne, Berliner Ensemble, …)                                 | ✅ **Yes**                    | nothing          | Low. Theater im Delphi, Heimathafen and Bar jeder Vernunft are already imported — coverage, not a new category                                  |
| **Classical / orchestras?** (Konzerthaus, Philharmonie, RBB Sendesaal, Berliner Symphoniker) | ⏸ **Deferred** — not rejected | the artist model | Medium. `ArtistRole` and the genre vocabulary need extending **first**; the scraping is already solved for RBB Sendesaal                        |
| **Exhibitions as first-class runs?**                                                         | ✅ **Yes** — done (#337)      | nothing          | Done. ADR-029 gave the row an end; an exhibition is one row from opening to closing day — see §2                                                |
| **Long-running shows?** (a revue, a musical, a circus season)                                | ✅ **Yes** — one row per run  | nothing          | Low. The end date exists since ADR-029. An importer folds the performances into one row — see §2                                                |
| **Sport?**                                                                                   | ❌ **No**                     | —                | Settled. Different venues, different audience, and past the point where this is a music app                                                     |
| **Recurring bar nights?** (a punk Tresen, an Open Jam, a karaoke night)                      | ✅ **Yes** — if not daily     | nothing          | Low. A night that recurs weekly or fortnightly is programme. A bar that is the same every evening is opening hours                              |
| **Children's shows?** (Kita mornings, family afternoons)                                     | ✅ **Marked**                 | nothing          | Imported as `for-children` and kept out of the default lists (#3796). §3.5 holds the rule                                                       |
| **Christmas markets?** (Gendarmenmarkt, Lucia, Spandau, …)                                   | ✅ **Own page**               | nothing          | Entered by hand as `christmas-market` and kept out of the default lists (#4972). §3.7 holds the rule                                            |
| **Online-only livestream?**                                                                  | ❌ **No**                     | —                | Settled. There is no venue to go to. A public viewing at a venue is a `SCREENING` and stays in                                                  |
| **Planetarium dome shows and observing nights?**                                             | ❌ **No**                     | —                | Settled. An astronomy dome show plays several times a day, as a film does. The dome's music shows, audio plays, talks and children's shows stay |

**The opening hours of a bar are not a night.** Crack Bellmer lists its bar opening as `BELLMER BAR` at 19:00, with no
genre and no lineup. `BAR_OPENING` in `CrackBellmerOverviewPageScraper.kt` drops it. Konrad Tönz lists such an evening as `Offener Abend!!`.
`NOT_A_NIGHT` in `KonradToenzOverviewPageScraper.kt` drops it. Arcanoa lists its holiday opening as `Cocktail Weltfrieden`, a cocktail offer.
`isBarOpening` in `ArcanoaOverviewPageScraper.kt` drops it.

**What the two yeses unlock.** A comedy or theatre venue can be moved out of [Blocked](EVENT_DATA_SOURCES.md) and
scaffolded like any other source. No ADR, no model change, no further discussion. Prioritise them by programme richness
as usual.

**What the two deferrals mean in practice.** Deferred is not rejected. Both are wanted, and both are blocked on a
model change that has to land first. Do not import an orchestral house by flattening its programme into
headliner-plus-support. The resulting data would be wrong in a way that is expensive to unpick later. RBB
Sendesaal stays in _Blocked_ until `ArtistRole` grows a conductor and a soloist.

**Sport is settled, and the exclusions in §3.1 are its implementation.** Reopening it means reopening `isSport` and the Velomax type map, not just a
documentation edit.

## 6. Changing scope

If you are adding an importer and the venue's programme does not obviously fit:

1. **Check this document first.** If the answer is here, follow it.
2. **If it is a listed open question, do not settle it in an importer PR.** Say so in the PR and leave the venue in _Blocked_ with the reason. That is exactly
   what RBB Sendesaal is doing.
3. **If it is genuinely new**, add a row here with the reasoning. Put the implementation behind one named predicate —
   `isSport`, `isProgrammeCategory` — rather than scattering conditions through a parser. Every exclusion above is one
   line to find and one line to change, and that property is worth protecting.
