# Event Data Sources — Berlin

Overview of all venues, clubs, and promoters whose websites are potential sources for importing event data. Sources are grouped by **import status** so the
remaining work is visible at a glance.

## The short version

Four tables, one per import status, and a fifth for promoters. The counts below are the state of the work.
**[Ready](#-ready-to-implement) is the one to read** — those rows are the next `/scaffold-importer` runs. Everything in
[Blocked](#-blocked--deferred) names what would unblock it. Each venue has one main source, and a [promoter](#-promoters)
only enriches the events it lists (ADR-043). **Resident Advisor and DICE are not sources.** Their
terms forbid automated access, and [Blocked](#-blocked--deferred) says what that means for a venue that publishes only
there.

**This document answers _which venues_.** For _which kinds of event_, see [EVENT_SCOPE.md](EVENT_SCOPE.md). That is
the standing reference for scope. It records what is in, what is deliberately excluded — sport, participation formats,
trade fairs, classical — and which coverage questions are open. Several rows below sit in _Blocked_ on a scope
decision rather than a technical one, and that document is where those decisions are recorded. The **Comment** column
records what matters for building or maintaining an importer: the platform, where the data lives, and the parsing
quirks. For an implemented importer, its KDoc and scraper tests are the authoritative field mapping. Defects worth
repairing live in the [issue tracker](https://github.com/enorm-labs/event-junkie/issues).

| Status                              | Meaning                                                                              | Count |
| ----------------------------------- | ------------------------------------------------------------------------------------ | ----: |
| ✅ [Imported](#-imported)           | Importer implemented and scheduled                                                   |   272 |
| 🔨 [Ready](#-ready-to-implement)    | Website analyzed, listings are scrapable — these are the next importers to build     |     2 |
| ⛔ [Blocked](#-blocked--deferred)   | Website analyzed, but no usable listings (no programme page, JS-only, or too sparse) |   168 |
| 📣 [Promoters](#-promoters)         | Cross-venue listings; enrich the venues' own events, never add events (ADR-043)      |    19 |
| ❓ [Unanalyzed](#-not-analyzed-yet) | URL recorded, but the website still needs a first look                               |     4 |

A count is the number of rows in its table. `scripts/sources-parity.sh` checks each count, in CI and in the
commit hook.

"Website analyzed" also means the [data model](DATA_MODEL.md) was checked against that source, and no source needed a
schema change.

[Second language](#-second-language) records which imported sources publish a second language, and how.

## ✅ Imported

| Name                              | URL                                                                                       | Type         | Comment                                                                             |
| --------------------------------- | ----------------------------------------------------------------------------------------- | ------------ | ----------------------------------------------------------------------------------- |
| [119]                             | https://119berlin.de/#programm                                                            | Techno Club  | JS literal in a homepage script; lineups, RA ticket links                           |
| 800A Bar & Cabaret                | https://www.800aberlin.com/                                                               | Bar          | Astro island props; Supabase rows; workshops dropped                                |
| 808 Nachtklub Berlin              | https://808.berlin/                                                                       | Club         | Astro island props; opening hours from JSON-LD                                      |
| 8MM Bar                           | https://www.8mmbar.de/program                                                             | Bar          | Squarespace noscript calendar list + event pages                                    |
| A-Trane                           | https://a-trane.de/                                                                       | Club         | EventON cards: JSON-LD, style tags, ticket prices                                   |
| Abstand                           | https://radar.squat.net/en/node/1608                                                      | Bar          | radar group API; bands only in prose                                                |
| ACUD MACHT NEU                    | https://acudmachtneu.de/programm/                                                         | Club         | WordPress; this and next month + event pages                                        |
| ÆDEN                              | https://aedenberlin.com/                                                                  | Techno Club  | WordPress; /events → month pages; no prices                                         |
| Admiralspalast                    | https://www.admiralspalast.theater/                                                       | Theater      | Contao; one event per performance row; no prices                                    |
| Alte Kantine Kulturbrauerei       | https://alte-kantine.eu/                                                                  | Concert Hall |                                                                                     |
| Alte Münze                        | https://www.alte-muenze-berlin.de/programm/                                               | Other        | TEC REST API; skips tours, workshops, runs, brunch                                  |
| AMT                               | https://www.club-amt.berlin                                                               | Techno Club  | Webflow; month pages; calendar stale since August                                   |
| Apostel-Paulus-Kirche             | https://widget.churchdesk.com/de/w/2659/event/465RgMSbRi5g/1/-                            | Other        | ChurchDesk widget, `__NEXT_DATA__` JSON; services, classical dropped                |
| Arcanoa                           | https://www.ssi-media.com/arcanoa/veranst.htm                                             | Bar          | 1990s HTML; title/date only; year from weekday                                      |
| Archenhold-Sternwarte             | https://www.planetarium.berlin/tickets                                                    | Other        | Stiftung feed; dome shows, observing, films out                                     |
| ART Stalker                       | https://www.reservix.de/berlin/venue/art-stalker/v41370                                   | Bar          | Reservix venue page, paged; robots bars the shop's list                             |
| Astra Kulturhaus                  | https://www.astra-berlin.de/                                                              | Concert Hall | schema.org `MusicEvent`; presale + door prices                                      |
| ausland                           | https://ausland.berlin/program/all                                                        | Club         | TYPO3 list + event pages; German page read too                                      |
| B-Flat                            | https://b-flat-berlin.de/events                                                           | Club         | Squarespace HTML, robots bars `?format=json`; event pages add doors and price       |
| Backsteinboot                     | https://backsteinboot.org/program-(landing-page)-1                                        | Club         | Cargo cards; drops workshops, markets, weekly                                       |
| Badehaus                          | https://badehaus-berlin.com/                                                              | Club         | "AUSVERKAUFT"/"VERLEGT" labels; ticket + FB links                                   |
| Baiz                              | https://radar.squat.net/en/node/1609                                                      | Bar          | radar group API; talks and theatre kept; typed by title                             |
| Ballhaus Ost                      | https://www.ballhausost.de/                                                               | Theater      | Home table, year from weekday; production pages                                     |
| Ballhaus Spandau                  | https://ballhaus-spandau.club/events/                                                     | Club         | Tickera listing by an `admin-ajax.php` POST; event pages for text and price         |
| Ballhaus Wedding                  | https://www.ballhauswedding.de/veranstaltungen                                            | Other        | Wix rich text; years by weekday vote; Wix Events                                    |
| Bar jeder Vernunft                | https://www.bar-jeder-vernunft.de/de/programm/kalender.html                               | Bar          | Neos; per-date JSON-LD; one show page per run                                       |
| Bar Tausend                       | https://tausendberlin.com/                                                                | Bar          | Divi JSON-LD graph; full and EN text from blocks                                    |
| Beate Uwe                         | https://beate-uwe.de/                                                                     | Club         | Elementor homepage list; date is the ID; RA links                                   |
| Berghain / Panorama Bar           | https://www.berghain.berlin/de/program/                                                   | Techno Club  | Server-rendered; list + detail                                                      |
| Bergwerk-Club                     | https://www.bergwerk-club.de/veranstaltungen/                                             | Club         | Potsdam; off: Cloudflare refuses the clusters (#6512); Instagram drafts             |
| Berliner Ensemble                 | https://www.berliner-ensemble.de/spielplan                                                | Theater      | Drupal Spielplan, four pages; production pages read once, DE + EN                   |
| Berliner Kriminal Theater         | https://www.kriminaltheater.de/spielplan/                                                 | Theater      | WordPress Spielplan, one page; production pages read once; ship readings out        |
| Bi Nuu                            | https://binuu.de/                                                                         | Club         | No genre or prices on site; only via ticket link                                    |
| BKA Theater                       | https://www.bka-theater.de/spielplan/                                                     | Theater      | PHP list a year out; JSON-LD prices for next 30                                     |
| B.L.O. Kantine                    | https://www.blo-ateliers.de/veranstaltungen/                                              | Concert Hall | WordPress list + event pages; post tags set the scope; free-text times and prices   |
| BlueMax Theater                   | https://showslot.com/de/staedte/berlin/bluemax-theater/                                   | Theater      | ShowSlot cards; one row per run; no times or prices                                 |
| Bricks                            | https://www.bricks-berlin.club/events-guestlist                                           | Club         | Squarespace text blocks; weekday, `dd.MM.`, 12-hour time                            |
| Brotfabrik                        | https://brotfabrik-berlin.de/veranstaltungen/                                             | Other        | The Events Calendar API; `Bühne`, `Literatur` only                                  |
| Bürgerhaus Neuenhagen             | https://www.buergerhaus-neuenhagen.de/veranstaltungen/index.php                           | Other        | Verwaltungsportal tiles + event pages; classical, markets, lectures out             |
| CAPITOL Königs Wusterhausen       | https://www.capitol-kw.de/reihe/S2/Kulturb%26uuml%3Bhne                                   | Other        | Königs Wusterhausen; cinema CMS, series JSON in a script                            |
| Cassiopeia                        | https://cassiopeia-berlin.de/                                                             | Club         | Webflow; genre tags, badges; walks all pages                                        |
| Chamäleon                         | https://chamaeleonberlin.com/de/spielplan/                                                | Theater      | WordPress Spielplan; shows folded into runs; show pages read once, DE + EN          |
| Clärchens Ballhaus                | https://claerchensball.haus/programm/                                                     | Club         | Pie Calendar JSON in a script; own UA past the WAF                                  |
| Clash Club                        | https://clash-berlin.de/                                                                  | Club         | WordPress; prices, doors and blurb only as prose                                    |
| Club der Visionäre                | https://clubdervisionaere.com/programm                                                    | Techno Club  | WordPress; one listing, 3 rooms by CSS class                                        |
| Club OST                          | https://clubost.de/                                                                       | Techno Club  | JSON in a homepage script; acts, floors, set times                                  |
| Colosseum                         | https://www.colosseumberlin.com/event                                                     | Concert Hall | Wix Events warmup JSON; external shops feign sold-out                               |
| Columbia Theater                  | https://columbia-theater.de/                                                              | Concert Hall | WordPress; date in slug; status via `data-*` flag                                   |
| Columbiahalle                     | https://www.columbiahalle.berlin/veranstaltungen.html                                     | Concert Hall | Contao; one page, month headings carry the year                                     |
| Comedy Café Berlin                | https://www.comedycafeberlin.com/                                                         | Comedy Club  | The Events Calendar REST API, as Cosmic Comedy                                      |
| Cosmic Comedy Club                | https://comedyclubberlin.com/wp-json/tribe/events/v1/events                               | Comedy Club  | The Events Calendar REST API; cursor-paged; no prices                               |
| Crack Bellmer                     | https://www.crackbellmer.de/program/this-month                                            | Bar          | Webflow; month tabs filter one list; no prices                                      |
| DARK MATTER                       | https://www.darkmatter.berlin/programm                                                    | Other        | Wix static strips; exhibition runs; English site                                    |
| Der Weiße Hase                    | https://derweissehase.club/events                                                         | Club         | Contao; invalid `<p>` nesting; RA ticket links                                      |
| Deutsche Oper Berlin              | https://deutscheoperberlin.de/de_DE/calendar                                              | Theater      | culturebase `event.json`, paged; music and club nights only                         |
| Deutsches Theater                 | https://www.deutschestheater.de/programm/spielplan                                        | Theater      | TYPO3 Spielplan + production pages; school visits dropped                           |
| Die Stachelschweine               | https://diestachelschweine.de/spielplan                                                   | Theater      | Contao Spielplan, all month panels on one page; programme pages read once           |
| Die Wühlmäuse                     | https://wuehlmaeuse.de/                                                                   | Theater      | WooCommerce Store API; one product per seat tier                                    |
| Donau115                          | https://www.donau115.de/                                                                  | Bar          | Firebase RTDB `events.json`; a date's acts are one night                            |
| Downstairs Comedy Club            | https://www.downstairscomedy.shop/tickets                                                 | Comedy Club  | tickettoaster Turbo frame; JSON-LD per performance                                  |
| Drugstore                         | https://drugstore-berlin.de/                                                              | Other        | radar group API; bill read from the description                                     |
| DSTRKT                            | https://www.dstrkt.de/                                                                    | Club         | Wix Data collection in warmup JSON; no lineup                                       |
| Duncker Club                      | https://www.dunckerclub.de/                                                               | Club         |                                                                                     |
| Erreichbar                        | https://radar.squat.net/en/node/6653                                                      | Bar          | radar group API; Punkrocktresen only                                                |
| Eschschloraque Rümschrümp         | https://www.eschschloraque.de/                                                            | Bar          | Drupal 7; front page = full nodes; RDFa datetimes                                   |
| fabrik Potsdam                    | https://www.fabrikpotsdam.de/spielplan                                                    | Theater      | Ten pages + event pages; exhibition days folded, dance sessions out                 |
| Festsaal Kreuzberg                | https://festsaal-kreuzberg.de/de                                                          | Concert Hall | Nuxt/Wagtail SSR; `ld+json` empty; no prices                                        |
| FEZ-Berlin                        | https://fez-berlin.de/orte/astrid-lindgren-buehne/spielplan                               | Theater      | TYPO3 list, 4 pages by `cHash` link; all for children                               |
| Fitzroy                           | https://fitzroy-berlin.de/events/                                                         | Club         | Shares the LARK parser; every event typed `Party`                                   |
| Flughafen Tempelhof               | https://www.thf-berlin.de/aktuelles/veranstaltungen                                       | Open Air     | TYPO3 `sf_event_mgt`; theme sliders + event page; concerts and talks only           |
| Frachtkante                       | https://frachtkante.de/de/                                                                | Open Air     | ProcessWire one-pager; no event pages; typed by title                               |
| Frannz Club                       | https://frannz.eu/                                                                        | Club         |                                                                                     |
| freiheit fünfzehn                 | https://freiheit15.com/kulturwelt                                                         | Club         | Kirby; list + event pages; market, beer pong, tree burning out                      |
| freiLand Potsdam                  | https://www.freiland-potsdam.de/de/events                                                 | Club         | Inertia payload; one page per series; counselling, bar nights out                   |
| Friedrichstadt-Palast             | https://www.palast.berlin/gastspiele/                                                     | Theater      | WordPress; a row per ticket button, a run per Grand Show                            |
| Galiläakirche                     | https://galilaea-kirche.de/programm/                                                      | Other        | Very Simple Event List + event pages; prices as prose                               |
| gART.n                            | https://www.gartn.xyz/                                                                    | Techno Club  | Carrd one-pager; year from weekday; no prices                                       |
| Gärten der Welt                   | https://www.gaertenderwelt.de/events/veranstaltungen/                                     | Open Air     | TYPO3 events2; paged; park activities excluded                                      |
| Giri                              | https://giri.berlin/programme/                                                            | Bar          | WordPress month pages; date from the calendar                                       |
| Golden Gate                       | https://goldengate-berlin.de/                                                             | Techno Club  | Elementor; current Thu–Sat block only; door-only                                    |
| Gretchen                          | https://www.gretchen-club.de/                                                             | Club         |                                                                                     |
| Gutenberg100                      | https://www.gutenberg100.de/                                                              | Bar          | IONOS home page; flyer captions; date is the ID; Tockify API disallowed             |
| Hafenbar                          | https://www.hafenbar-berlin.de/                                                           | Bar          | WordPress; two weekly pages, next night of each                                     |
| Hans Otto Theater                 | https://www.hansottotheater.de/spielplan/monatsplan/                                      | Theater      | Monatsplan + production pages; tours, guided tours dropped                          |
| HAU1 Hebbel am Ufer               | https://www.hebbel-am-ufer.de/en/programme/schedule-tickets/                              | Theater      | TYPO3 month pages; one page per production                                          |
| HAU2 Hebbel am Ufer               | https://www.hebbel-am-ufer.de/en/programme/schedule-tickets/                              | Theater      | HAU1 parser; stage filter, WAU as a room                                            |
| HAU3 Hebbel am Ufer               | https://www.hebbel-am-ufer.de/en/programme/schedule-tickets/                              | Theater      | HAU1 parser; stage filter, Houseclub as a room                                      |
| Haus der Berliner Festspiele      | https://www.berlinerfestspiele.de/                                                        | Theater      | Sitemap per festival; event pages read for this year and the next; Haus only        |
| Haus der Sinne                    | https://hausdersinne-berlin.de/events/                                                    | Other        | The Events Calendar API; classes and prácticas dropped                              |
| Haus der Statistik                | https://hausderstatistik.org/programm/                                                    | Other        | WordPress month pages; format tags drop workshops                                   |
| Havanna                           | https://www.havanna-berlin.de/                                                            | Club         | Undated weekly nights; occurrences derived                                          |
| Heideglühen                       | https://heidegluehen.berlin/monatsvorschau/                                               | Techno Club  | One month at a time; DJ lineup on /aktuell/                                         |
| Heimathafen Neukölln              | https://heimathafen-neukoelln.de/                                                         | Concert Hall | WP REST + ACF; one post, many dated performances                                    |
| Helleum II                        | https://www.planetarium.berlin/tickets                                                    | Other        | Stiftung feed; workshops only, so quiet                                             |
| Hole 44                           | https://hole-berlin.de/                                                                   | Concert Hall | Events-Manager; "Abgesagt!" / "VERLEGT!" labels                                     |
| House of Music Berlin             | https://www.houseofmusic.berlin/                                                          | Concert Hall | Wix Events warmup JSON; acts from title shapes                                      |
| Humboldt Forum                    | https://www.humboldtforum.org/de/programm/                                                | Other        | Theme REST API; one row per date, exhibitions as runs                               |
| Humboldthain Club                 | https://www.humbikult.com/                                                                | Techno Club  | Elfsight widget API; weekly night expanded                                          |
| Huxleys Neue Welt                 | https://huxleysneuewelt.de/events                                                         | Concert Hall | Events-Manager; ISO slug date; genre/promoter tags                                  |
| Incognito Showpalast              | https://incognito-berlin.com/?incognito_ansicht=programm                                  | Theater      | WordPress plugin; JSON in a programme-page script; typed by format label            |
| Interkosmos                       | https://www.interkosmos.cc/                                                               | Bar          | WP REST `events`: dated range + monthly comedy rules                                |
| Jonny Knüppel                     | https://jonnyknueppel.de/                                                                 | Club         | Astro one-pager; year from end stamp                                                |
| Jugendclub Café Köpenick          | https://hdjk.de/veranstaltungen-events/                                                   | Club         | kalender.digital iCal feed; programme by title                                      |
| Junction Bar                      | https://www.junction-bar.de/                                                              | Bar          | Static monthly pages; show times vary by weekday                                    |
| Kabarett-Theater DISTEL           | https://distel-berlin.de/spielplan/kalender/                                              | Theater      | Contao month calendar; ~7 MB pages of inline SVG                                    |
| Kabarett Obelisk                  | https://www.reservix.de/potsdam/venue/kabarett-obelisk-potsdam/v16677                     | Comedy Club  | Reservix venue page, paged; robots bars the shop's list; Potsdam                    |
| Kaiser-Wilhelm-Gedächtnis-Kirche  | https://www.gedaechtniskirche-berlin.de/programm/veranstaltungsueberblick/online-kalender | Other        | TYPO3 render of ChurchDesk + event pages; services, organ, choir, classical dropped |
| Kallasch&                         | https://kallasch.berlin/programm/                                                         | Bar          | MEC iCal feed; RRULE/RDATE series expanded                                          |
| Kantine am Berghain               | https://www.berghain.berlin/de/program/kantine-am-berghain/                               | Concert Hall | Shares BERGHAIN importer                                                            |
| KAOS Berlin                       | https://kaosberlin.de/veranstaltungen/                                                    | Techno Club  | TEC REST API; title markers type concerts                                           |
| Karakas                           | https://karakasbar.com/                                                                   | Bar          | GoDaddy; calendar JSON in the page script; quiz page                                |
| Kater                             | https://www.katerclub.de/                                                                 | Techno Club  | Homepage programme; ___ floor rules mark lineups                                    |
| Kesselhaus                        | https://www.kesselhaus.net/de/calendar                                                    | Concert Hall | Angular transfer state; ?part= month windows                                        |
| KitKatClub                        | https://kitkatclub.org/Community/Eventkalender/api/events.php                             | Techno Club  | Calendar JSON API; 26 weeks; rooms in line-up                                       |
| Klubhaus Ludwigsfelde             | https://www.klubhaus-ludwigsfelde.de/programmuebersicht                                   | Other        | Ludwigsfelde; Wix CMS records in the warmup JSON; book fair, Klassik, Kino out      |
| Klunkerkranich                    | https://klunkerkranich.org/events/                                                        | Bar          | WordPress; ISO date in slug; ~10-day horizon                                        |
| Komödie am Kurfürstendamm         | https://www.komoedie-berlin.de/spielplan/index.html                                       | Theater      | Month pages by next link; production pages                                          |
| Komödie im Ernst-Reuter-Saal      | https://www.komoedie-berlin.de/spielplan/index.html                                       | Theater      | The Komödie's guest season to 2027-01-10; its month pages, the hall's rows only     |
| Konrad Tönz Bar                   | http://www.konradtoenzbar.de/                                                             | Bar          | Site builder; date line per night; date is the ID                                   |
| KØPI                              | https://koepi137.net/                                                                     | Club         | radar group API; bill read from the description                                     |
| Kreuzwerk                         | https://kreuzwerk.club/events                                                             | Techno Club  | Ritter Butzke parsers; title, blurb on event page                                   |
| Kühlspot Social Club              | https://kuehlspot.com/                                                                    | Other        | Elementor one-pager; line-up as Name – instrument                                   |
| Kugelbar                          | https://kugelbar.berlin/neues/                                                            | Bar          | WordPress; all events in hidden `data-event-*` cards                                |
| Kulturgießerei                    | https://kulturgiesserei.de/veranstaltungen                                                | Other        | Schöneiche; PHP list + event page; Treffen, Aktion out                              |
| Kulturhaus Alte Schule            | https://www.alte-schule-woltersdorf.de/events/category/veranstaltungen/                   | Other        | Woltersdorf; Event Organiser category iCal feed                                     |
| Kulturhaus Babelsberg             | https://kulturhausbabelsberg.de/de/veranstaltungen/                                       | Other        | Potsdam; Contao list, 2 pages + event page                                          |
| Kulturhaus Insel Berlin           | https://www.inselberlin.de/                                                               | Concert Hall | Gatsby static-query JSON, then each night's page-data for its blurb                 |
| Kulturhaus Peter Edel             | https://www.peteredel.de/events/                                                          | Concert Hall | Card grid with categories; each event page adds doors and the ticket shop           |
| Kulturhaus Spandau                | https://kulturhaus-spandau.de/programm/                                                   | Other        | Theme REST API; house rooms only, not the Zitadelle                                 |
| KW Institute for Contemporary Art | https://www.kw-berlin.de/en/events                                                        | Other        | Server-rendered list + event page; tours and workshops out                          |
| LabSaal                           | https://labsaal.de/events/                                                                | Other        | MEC iCal + event pages; no groups, courses or workshops                             |
| LARK                              | https://larkberlin.com/events/                                                            | Club         | WP REST + ACF; post date is the event date                                          |
| Leopold Bloom                     | https://leopoldbloom.berlin/                                                              | Club         | Hand-written `<p>` lines in a one-pager; dates only, Eventim Light ticket links     |
| Lido                              | https://www.lido-berlin.de/                                                               | Concert Hall | Clean slugs; doors + start; "Ausverkauft" badge                                     |
| Lindenpark Potsdam                | https://lindenpark.de/veranstaltungen/                                                    | Concert Hall | MEC list + event pages; markets, starter-fee battles dropped                        |
| Liquidrom                         | https://www.liquidrom-berlin.de/de/events.php                                             | Other        | DJ Sound Sessions + DOME 36 specials; one per show                                  |
| Loge                              | https://www.loge-berlin.org/                                                              | Club         | Wix; tickets on-site; support via "+" in title                                      |
| L.U.X                             | https://www.lux-berlin.net/                                                               | Bar          | Static home page; printed year or from weekday; date is the ID                      |
| MAAYA                             | https://maaya.de/                                                                         | Club         | TEC REST API; categories type the night                                             |
| Madame Claude                     | https://madameclaude.de/                                                                  | Bar          | WordPress `event` REST API (ACF)                                                    |
| Mad Monkey Room                   | https://t.rausgegangen.de/tickets/shop/mad-monkey-2                                       | Comedy Club  | rausgegangen shop list; start and price, no text                                    |
| Marmorbar                         | https://www.marmorbar.com/en/event-list                                                   | Bar          | Wix warmup JSON; fee-free price from event page                                     |
| Maschinenhaus                     | https://www.kesselhaus.net/de/calendar                                                    | Concert Hall | Shares the Kesselhaus calendar; room filter                                         |
| Matrix Club Berlin                | https://www.matrix-berlin.de/                                                             | Club         | Next.js; one page per night format; next date only                                  |
| Max-Schmeling-Halle               | https://www.velomax.de/events                                                             | Arena        | Shared VELOMAX listing; no sport imported                                           |
| Maxim Gorki Theater               | https://www.gorki.de/de/spielplan                                                         | Theater      | Next.js Spielplan + production pages; gallery exhibition as one run                 |
| Maxxim Club                       | https://www.maxxim-berlin.de/partys                                                       | Club         | Wix Events warmup JSON, then its month endpoint; prices inline                      |
| M-BIA                             | https://www.m-bia.de/                                                                     | Techno Club  | Wix; the `Events` collection in the warmup JSON                                     |
| Mehringhof-Theater                | https://www.mehringhoftheater.de/programm/                                                | Theater      | IONOS month tables; tickettoaster JSON-LD                                           |
| Mein Freund Harvey                | https://www.meinfreundharvey.com/programm/                                                | Bar          | Undated weekly shows; occurrences derived                                           |
| Metropol                          | https://metropol-berlin.de/events                                                         | Concert Hall | Events-Manager list + detail; few prices; "Verlegt"                                 |
| migas                             | https://migas.berlin/program/                                                             | Bar          | WordPress; per-event modal; lazy imgs; POSTs page 2+                                |
| Mikropol                          | https://mikropol-berlin.de/                                                               | Club         | Events-Manager list + detail; "verlegt in den …"                                    |
| Minimal Bar                       | https://minimal.berlin/dates/                                                             | Bar          | Next.js; acts and set times in the flight payload                                   |
| Modus Berlin                      | https://modus-berlin.de/events                                                            | Club         | List + detail; rendered date wins over stale slug                                   |
| Monarch                           | https://www.kottimonarch.de/                                                              | Bar          | PHP /programm.php; type + status inline in title                                    |
| Monster Ronson's Ichiban Karaoke  | https://www.karaokemonster.de/                                                            | Bar          | Webflow; paged listing; banded prices; closure cards                                |
| Morphine Raum                     | http://www.morphinerecords.com/events                                                     | Club         | Hand-coded Kirby; ARCHIVE row skipped; price ranges                                 |
| MS Hoppetosse                     | https://hoppetosse.berlin/                                                                | Techno Club  | Shares the CdV listing; winter location only                                        |
| Neue Kammerspiele                 | https://neuekammerspiele.de/                                                              | Theater      | TEC REST API; films out by genre category; broadcasts out                           |
| Neue Zukunft                      | https://neue-zukunft.org/                                                                 | Club         | Elfsight Event Calendar widget API                                                  |
| Neuköllner Oper                   | https://www.neukoellneroper.de/spielplan/                                                 | Theater      | WordPress month pages; production pages, EN twin                                    |
| Ofenhaus am Gaswerk               | https://www.bigfeeling-events.de/de/veranstaltungen                                       | Concert Hall | BigFeeling Drupal list, its own cards + event pages                                 |
| OHM                               | https://ohmberlin.com/                                                                    | Techno Club  | Year-less dd/MM; only 1–3 nights listed at a time                                   |
| Olympiastadion Berlin             | https://olympiastadion.berlin/termine-und-tickets/                                        | Arena        | WordPress; list + detail; sport dropped on the event page                           |
| Orangerie Neukölln                | https://www.orangerie-nk.de/                                                              | Bar          | Static one-pager; JSON-LD ItemList plus cards                                       |
| Orangerie Oranienburg             | https://www.oranienburg-erleben.de/orangerie/                                             | Other        | WP REST location + event pages; no classical                                        |
| Orania.Berlin                     | https://orania.berlin/concerts                                                            | Bar          | TYPO3 Calendarize; three pages of ten; always free                                  |
| ORWOhaus                          | https://www.orwohaus.de/veranstaltungen/                                                  | Concert Hall | Events-Manager iCal; fixed UTC+1; skips workshops                                   |
| Paloma                            | https://www.palomabar.de/programm.php                                                     | Bar          | Hand-coded PHP; year from weekday; date is the ID                                   |
| PANDA platforma                   | https://panda-platforma.berlin/veranstaltungen-in-berlin/                                 | Other        | TEC REST API; series type the night; credits, else title                            |
| Panke Culture                     | https://www.pankeculture.com/programme/                                                   | Club         | WordPress/Divi; upcoming list only; no event pages                                  |
| Parkbühne Wuhlheide               | https://www.wuhlheide.de/programm                                                         | Open Air     | October CMS; ISO date in URL; seasonal, sold-out                                    |
| Parkdeck Eventlocation            | https://www.parkdeck-potsdam.de/api/events/                                               | Club         | Astro; JSON feed, no id or page per event; DJs from the subtitle                    |
| PAS                               | https://pas-berlin.org/programme/                                                         | Other        | TEC REST API; skips nights held elsewhere                                           |
| Passionskirche                    | https://www.halle-luja.berlin/kommende-events                                             | Concert Hall | IONOS gallery captions; event page owns the date                                    |
| Pastiche                          | https://pasticheinternational.com/                                                        | Bar          | Cargo; homepage links the month; no year; drops workshops, fairs                    |
| Pfefferberg Haus 13               | https://haus13.pfefferwerk.de/                                                            | Concert Hall | Event Organiser; 2 listing pages + event pages                                      |
| Pfefferberg Theater               | https://pfefferberg-theater.de/spielplan/kalender/                                        | Theater      | ProcessWire calendar + Märchen page via menu; not Haus 13                           |
| Pirates Berlin                    | https://piratesberlin.com/pirates-for-you/                                                | Club         | Avada page; dated specials, weekly Fri/Sat nights derived                           |
| Pirschheide                       | https://www.pirschheide.com/pages/events                                                  | Club         | Shopify cards + products.json; outside-shop nights take that link                   |
| Planetarium am Insulaner          | https://www.planetarium.berlin/tickets                                                    | Other        | Stiftung feed; closed for rebuilding since 2023                                     |
| PKH Warehouse                     | https://www.pkh.events/                                                                   | Club         | Hand-written HTML; month headings; year by weekday                                  |
| Privatclub                        | https://privatclub-berlin.de/                                                             | Club         | Rich detail pages; genre, presale + AK prices                                       |
| PUNCH L!NE Club                   | https://punchlineberlin.com/de/tickets                                                    | Comedy Club  | Next.js flight payload; all dates on one page                                       |
| Quasimodo                         | https://quasimodo.club/events                                                             | Club         | Events-Manager; .club domain; genre tags + prices                                   |
| Quatsch Comedy Club               | https://quatsch-comedy-club.de/tickets/                                                   | Comedy Club  | Eventim calendar plugin; one admin-ajax POST per day                                |
| Radialsystem                      | https://www.radialsystem.de/de/programm/programm/                                         | Theater      | ProcessWire calendar, one row per date; production pages for prices                 |
| RambaZamba Theater                | https://www.rambazamba-theater.de/de/spielplan                                            | Theater      | Kirby Spielplan, year from weekday; EN play pages                                   |
| Ratibortheater                    | https://www.ratibortheater.de/spielplan                                                   | Theater      | Kirby Spielplan, `time[datetime]`; show pages for the photo; school shows dropped   |
| Renaissance-Theater               | https://renaissance-theater.de/spielplan/                                                 | Theater      | WordPress theme; year from weekday; play pages                                      |
| Renate                            | https://www.renate.cc/                                                                    | Techno Club  | Homepage programme; per-floor lineups and opening times                             |
| Richten25                         | https://richten25.de/events                                                               | Other        | Hostinger; HTML embed in Astro props; lineups only                                  |
| Ritter Butzke                     | https://club.ritterbutzke.com/events                                                      | Techno Club  | Modus codebase, own template; stale slug dates                                      |
| Roadrunner's Paradise             | http://www.roadrunners-paradise.de/                                                       | Bar          | Retro HTML; rich data; year missing on some dates                                   |
| ROSA                              | https://www.rosaclub.de/dates                                                             | Club         | Next.js; age-gate cookie; events in the flight payload                              |
| S Arena Bernau                    | https://www.bigfeeling-events.de/de/veranstaltungen                                       | Concert Hall | BigFeeling Drupal list, its own cards + event pages; Sport out                      |
| Säälchen                          | https://www.holzmarkt.com/kalender                                                        | Concert Hall | Drupal; shared calendar filtered by location                                        |
| Scala Kulturpalast                | https://www.scala-werder.de/de/programm                                                   | Other        | Werder (Havel); Cineamo REST API; films out by `movieId`                            |
| Schaubühne am Lehniner Platz      | https://www.schaubuehne.de/de/spielplan/programm.html                                     | Theater      | POST month fragments; production pages DE + EN                                      |
| Scheinbar Varieté                 | https://www.scheinbar.de/programm/                                                        | Theater      | ProcessWire list by month; one show a night                                         |
| Schlosspark Theater               | https://www.schlossparktheater.de/spielplan/kalender.html                                 | Theater      | PHP month pages; type from billing words                                            |
| Schokoladen                       | https://www.schokoladen-mitte.de/                                                         | Club         | Laravel; anchor-based events; genre inside title                                    |
| Showfenster Theater               | https://www.showfenster-show.de/%C3%BCbersichtskalender                                   | Theater      | Wix warmup JSON, then its month endpoint; Eventfrog type; concert pages             |
| silent green                      | https://www.silent-green.net/programm                                                     | Concert Hall | TYPO3 news; month walk; a run listed per open day                                   |
| Sisyphos                          | https://www.sisyphos-berlin.net/                                                          | Techno Club  | Calendar JSON + shop + sisy.fan line-ups (ADR-038)                                  |
| Slap'd                            | https://slapd.de/                                                                         | Bar          | Canva Code month calendar in an iframe; home names it                               |
| Slaughterhouse                    | https://slaughterhouse-berlin.de/konzerte/                                                | Club         | Block-editor post; entries between hr rules                                         |
| SO36                              | https://www.so36.com/tickets                                                              | Club         | Cookie wall bypassed via Ticket-Toaster shop                                        |
| Soda Club                         | https://www.soda-berlin.de/events                                                         | Club         | disco2app CMS; `MusicEvent` JSON-LD on details                                      |
| Sonnenraum                        | https://clubdervisionaere.com/programm                                                    | Club         | Shares the CdV listing; Monday live residency                                       |
| Sophiensæle                       | https://sophiensaele.com/de                                                               | Theater      | Livewire home list; JSON-LD production pages                                        |
| Soulcat                           | https://soulcat-berlin.com/                                                               | Bar          | TEC REST API; title-only DJ nights, no Fussball                                     |
| Speakeazy                         | https://www.speakeazyberlin.de/events                                                     | Bar          | Squarespace HTML, robots bars `?format=json`; door prices                           |
| Speiches Rock- und Blueskneipe    | http://www.rockradio.de/rr_termine_speiche_werbung_termine_raumerstr.php                  | Bar          | rockradio.de table; weekday picks the year; 01.01. rows read their page             |
| Spindler & Klatt                  | https://www.spindlerklatt.com/club                                                        | Club         | Static HTML cards; year from weekday; date is the ID; reads a ditix ticket page     |
| Stadthalle am Steintor            | https://www.bigfeeling-events.de/de/veranstaltungen                                       | Concert Hall | BigFeeling Drupal list, its own cards + event pages                                 |
| Stadthalle Falkensee              | https://stadthalle-falkensee.de/veranstaltungen/                                          | Concert Hall | Falkensee; TYPO3 cards, text inline; text types it                                  |
| Stadtklubhaus Hennigsdorf         | https://www.hennigsdorf.de/Stadtleben/Veranstaltungen/                                    | Other        | Hennigsdorf; iKISS calendar + pages, FID-keyed                                      |
| Studio IIII                       | https://studioiiii.de/                                                                    | Club         | Tilda cover blocks; year from weekday; no pages                                     |
| Supamolly                         | https://www.supamolly.de/?p=programm                                                      | Club         | Retro PHP; row id is the date stamp; no prices                                      |
| Surprise Club                     | https://surprise-berlin.de/events-programs.php                                            | Club         | Hand-built PHP; coming nights, a page each; date is the ID                          |
| T-Werk                            | https://www.t-werk.de/                                                                    | Theater      | Front page + production pages; year from the weekday; WOW (Waschhaus Arena) out     |
| TD Berlin                         | https://td.berlin/spielplan.ics                                                           | Theater      | iCal feed in UTC; play pages, JSON-LD per date                                      |
| Tempodrom                         | https://www.tempodrom.de/programm-und-tickets/                                            | Concert Hall | JSON-LD listing; promoter per event page                                            |
| The Cloud                         | https://thecloud.berlin/events/                                                           | Bar          | TEC REST API; live act from the title; no prices                                    |
| The Door                          | https://thedoor.club/events/                                                              | Club         | Oxygen grid; date is the ID; skips placeholders                                     |
| The Playce                        | https://www.potsdamerplatz.de/de/events/                                                  | Bar          | Astro island props; weekly nights derived; markets out                              |
| The Wall Comedy Club              | https://thewallcomedy.com/                                                                | Comedy Club  | Spotagig JSON-LD; HTMX "Show more" partials                                         |
| Theater an der Parkaue            | https://www.parkaue.de/spielplan/                                                         | Theater      | Month pages + production pages; under 10 for children                               |
| Theater der kleinen Form          | https://www.theater-der-kleinen-form.de/                                                  | Theater      | Hand-written home page list; play pages for text and photo; group shows dropped     |
| Theater im Delphi                 | https://theater-im-delphi.de/programm/                                                    | Concert Hall | One row per performance; prices only in a leak                                      |
| Theater JARO                      | https://www.theater-jaro.de/spielplan/                                                    | Theater      | ProcessWire Spielplan; play pages for text, photo, running time; children only      |
| Theaterschiff Potsdam             | https://www.theaterschiff-potsdam.de/spielplan/                                           | Theater      | Elementor list, one page + a page per showing; year in a class                      |
| Tiffany Club                      | https://tiffany-berlin.de/upcoming-events/                                                | Club         | Elementor; year from the weekday; blurb per event page                              |
| TIPI am Kanzleramt                | https://www.tipi-am-kanzleramt.de/de/programm/kalender.html                               | Theater      | Bar jeder Vernunft parser; per-date JSON-LD                                         |
| Torhaus Berlin                    | https://torhausberlin.de/de                                                               | Other        | Next.js; cards paired with flight keys; no Küfa                                     |
| Tresor                            | https://tresorberlin.com/club/events/                                                     | Techno Club  | WordPress; floor-grouped lineup; detail pages                                       |
| Uber Arena                        | https://www.uber-arena.de/events/all                                                      | Arena        | AEG CMS; one list page per month + detail; no sport imported                        |
| Uber Eats Music Hall              | https://www.uber-eats-music-hall.de/events/all                                            | Concert Hall | Shares the Uber Arena parsers; month names, no cats                                 |
| ufaFabrik                         | https://ufafabrik.de/spielplan.html                                                       | Theater      | Drupal month pages; this month + next two; no kids' shows                           |
| UFO im Velodrom                   | https://www.velomax.de/events                                                             | Concert Hall | Shares the VELOMAX listing                                                          |
| Urania                            | https://www.urania.de/kalender/                                                           | Concert Hall | One house; no source attributes an event to a hall                                  |
| Urban Spree                       | https://www.urbanspree.com/program/                                                       | Club         | MODX; listing descending + paginated; walks pages                                   |
| Velodrom                          | https://www.velomax.de/events                                                             | Arena        | Shares the VELOMAX listing; Microdata details                                       |
| VOID Club                         | https://www.void-club.de/                                                                 | Techno Club  | Hand-coded Bootstrap; year from weekday; 2 rooms                                    |
| Volksbühne Berlin                 | https://www.volksbuehne-berlin.de/                                                        | Theater      | Wagtail Spielplan; one page per performance                                         |
| Volksbühne Prater                 | https://www.volksbuehne-berlin.de/                                                        | Theater      | Volksbühne parser; Prater stages only                                               |
| WABE                              | https://www.wabe-berlin.info/                                                             | Concert Hall | Jimdo month pages + event pages; dates in a grid                                    |
| Waldbühne                         | https://www.waldbuehne-berlin.de/programm-und-tickets/                                    | Open Air     | JSON-LD listing; support, times, promoter per event page                            |
| Waschhaus Potsdam                 | https://www.waschhaus.de/veranstaltungen                                                  | Other        | Odoo JSON-RPC, paged by POST + event pages; T-Werk rows dropped                     |
| Weekend                           | https://www.weekendclub.berlin/upcoming                                                   | Club         | Squarespace list; Xceed tickets; DJs from blurb                                     |
| Weltwirtschaft                    | https://weltwirtschaft.berlin/                                                            | Bar          | TEC REST API; closure notices dropped                                               |
| Wiener Blut                       | https://www.wienerblut.org/event-list                                                     | Bar          | Wix Events warmup JSON; gigs only, not the DJ nights                                |
| Wilhelm-Foerster-Sternwarte       | https://www.planetarium.berlin/tickets                                                    | Other        | Stiftung feed; observing nights out, so quiet                                       |
| Wintergarten Varieté              | https://wintergarten-berlin.de/spielplan/                                                 | Theater      | WordPress Spielplan; long runs folded; show pages read once                         |
| Wild at Heart                     | https://www.wildatheartberlin.de/                                                         | Bar          | Retro frameset; concerts.php; year from weekday                                     |
| YAAM                              | https://yaam.de/programm/                                                                 | Open Air     | TEC REST API; text in `excerpt`, flyer in `description`                             |
| Yorckschlösschen                  | https://www.yorckschloesschen.de/livemusik/                                               | Bar          | Jimdo HTML; year-less dates, the weekday picks the year; no page per night          |
| Z Bar                             | https://zbarberlin.com/kulturprogramm/                                                    | Bar          | WordPress.com page typed by hand; date line per night                               |
| Zebrano-Theater                   | https://www.zebrano-theater.de/programm.html                                              | Theater      | Hand-written month tables + event pages                                             |
| Zeiss-Großplanetarium             | https://www.planetarium.berlin/tickets                                                    | Other        | Drupal JSON views + production pages; dome shows, films out                         |
| Zenner                            | https://zenner.berlin/programm                                                            | Club         | Gatsby/Sanity page-data JSON; UTC dates; archive                                    |
| Zig Zag Hall                      | https://www.zigzag-jazzclub.berlin/programmneu                                            | Concert Hall | Shares the list; prefixed items, or the page's address                              |
| Zig Zag Jazz Club                 | https://www.zigzag-jazzclub.berlin/programmneu                                            | Club         | Squarespace list + event pages; Hall items dropped                                  |
| ZIMMER 16                         | https://zimmer16.com/                                                                     | Other        | YesTicket cards + event pages; next 20 only                                         |
| Zirkus Mond                       | https://zirkusmond.de/api/shows/                                                          | Theater      | Own JSON API: show list + one call per show                                         |
| Zita Club & Bar                   | https://zita-club.de/                                                                     | Club         | Events-Manager iCal + event pages for tags, price                                   |
| Zitadelle                         | https://citadel-music-festival.de/events                                                  | Open Air     | Festival site; WordPress/EM; summer season only                                     |
| ZK/U                              | https://www.zku-berlin.org/                                                               | Other        | TYPO3 homepage calendar; markets, workshops dropped                                 |
| Zosch                             | https://www.zosch-berlin.de/                                                              | Bar          | Laravel start page; year from the body id                                           |
| Zur Klappe                        | https://zurklappe.org/events                                                              | Techno Club  | Next.js flight payload; no genre or prices                                          |

272 importer classes cover 272 sources. `scripts/sources-parity.sh` checks both numbers: the classes against the
`EventSource` entries, the sources against the rows above. The two numbers are equal by chance. Kantine am Berghain is the
only source without a class of its own. It shares the Berghain importer, and its rows have their own `sourceId` prefix,
`kantine_am_berghain:`. Ballhaus Berlin is the opposite case. Its class exists, but it has no source, because its
`robots.txt` answers HTTP 500 ([Blocked](#-blocked--deferred)).

Eleven groups share a _listing and parser_, or a parser, but keep one thin `@Component` per venue. So they do not reduce the
count:

- Club der Visionäre, Sonnenraum and MS Hoppetosse
- the three Velomax halls
- the three HAU Hebbel am Ufer houses
- Kesselhaus and Maschinenhaus
- Uber Arena and the Uber Eats Music Hall
- Bar jeder Vernunft and TIPI am Kanzleramt
- Ritter Butzke and Kreuzwerk
- Volksbühne Berlin and Volksbühne Prater
- Lark and Fitzroy
- Zig Zag Jazz Club and Zig Zag Hall
- the houses of the Stiftung Planetarium Berlin

## 🌐 Second language

This table records which imported sources publish a second language, and how they do it (#330). The decision in
ADR-026 uses these counts.

The audit read each listing page one time on 2026-10-04, with the importer's User-Agent. Where a second-language page
exists, the audit also read that page one time. The scraper
test fixtures supply most of the "one field" rows, because a listing page usually does not show the full description.

- **Second language** is _Yes_ when the site links to a second language or one description holds two languages. _No_
  means that the page showed neither. _Unknown_ means that the site did not send the page.
- **Event text** compares the two listing pages. _Translated_ means that the event text changes language. _Not on the
  listing_ means that only the site text changes. The detail pages possibly show translated text. _One field_ means
  that one description holds both languages, with a marker between them.
- **Evidence** is the page that shows the second language. A _captured page_ is a fixture that the scraper tests read.

99 sources have a second language, 170 have none, and 3 are unknown. Thirty-eight translate the event text on a second page.
Fourteen put both languages in one field.

The importer cuts the description of every source at its marker (`withBilingualDescriptionSplit`). It does this before
it stores the row, and only when the scraper gave no second language. The second half becomes the publisher's second
language. Each half must read as German or English, so a Russian half stays in the whole text. The SO36 and Zig Zag
scrapers cut their own text first. Their cut reads line breaks or a pointer line that the stored text does not keep.

Twenty-six importers also read the page in the other language. They store its event text as the publisher's second language:

- Bar Tausend, Columbiahalle and Radialsystem read the English listing. This adds one request to each run.
- Eleven theatres read the English page of each production. They are Bar jeder Vernunft, TIPI am Kanzleramt, Theater im Delphi, the Maxim Gorki Theater and the
  Chamäleon. The others are the Berliner Ensemble, the Schaubühne, the Sophiensæle, the Ballhaus Ost, the Neuköllner Oper and the RambaZamba Theater. This adds one request for each production.
- silent green reads the English page of each programme entry. This adds one request for each entry.
- Olympiastadion Berlin reads the English page of each event it keeps. This adds one request for each such event.
- freiheit fünfzehn reads the English page of each event that has one. This adds one request for each such event. The importer
  drops an English text that names another date, because the house keeps the text of an earlier year.
- Orania.Berlin reads the German page of each concert. This adds one request for each concert.
- ausland reads the German page of each event. This adds one request for each event.
- KW Institute for Contemporary Art reads the German page of each event it keeps. This adds one request for each such event.
- HAU1, HAU2 and HAU3 read the German page of each production. This adds one request for each production.
- The houses of the Stiftung Planetarium Berlin read the English page of each production they keep. This adds one
  request for each production.

The importer finds the other page through the `hreflang` link of the page that it reads. Radialsystem links no
`hreflang` page, so its importer changes `/de/` to `/en/` in the URL. When that page does not load,
the run keeps the first language and stores no second language. The upsert stores a second text only when the two
texts read as German and English. Matrix
Club Berlin is not on this list. Its English pages exist, but their text matches the German closely enough that
the upsert stores none.

| Name                              | Second language | How                                                  | Event text         | Evidence                                                                                                                           |
| --------------------------------- | --------------- | ---------------------------------------------------- | ------------------ | ---------------------------------------------------------------------------------------------------------------------------------- |
| [119]                             | Yes             | Script toggles the site text, not the programme      | Not on the listing | https://119berlin.de/                                                                                                              |
| 800A Bar & Cabaret                | Yes             | English first; `/de/` path, `hreflang`               | Translated         | https://www.800aberlin.com/de/                                                                                                     |
| 808 Nachtklub Berlin              | Yes             | `/en/` path, `hreflang`                              | Not on the listing | https://808.berlin/en/                                                                                                             |
| 8MM Bar                           | No              | —                                                    | —                  |                                                                                                                                    |
| A-Trane                           | Yes             | One field: German, then `English`                    | One field          | https://a-trane.de/                                                                                                                |
| Abstand                           | Unknown         | radar.squat.net sent a bot challenge                 | —                  |                                                                                                                                    |
| ACUD MACHT NEU                    | No              | —                                                    | —                  |                                                                                                                                    |
| ÆDEN                              | No              | —                                                    | —                  |                                                                                                                                    |
| Admiralspalast                    | No              | —                                                    | —                  |                                                                                                                                    |
| Alte Kantine Kulturbrauerei       | No              | —                                                    | —                  |                                                                                                                                    |
| Alte Münze                        | No              | —                                                    | —                  |                                                                                                                                    |
| AMT                               | No              | —                                                    | —                  |                                                                                                                                    |
| Apostel-Paulus-Kirche             | No              | —                                                    | —                  |                                                                                                                                    |
| Arcanoa                           | No              | —                                                    | —                  |                                                                                                                                    |
| Archenhold-Sternwarte             | Yes             | `/en/` path, `hreflang`                              | Translated         | https://www.planetarium.berlin/en/tickets                                                                                          |
| ART Stalker                       | Yes             | `?_locale=en` on the Reservix pages                  | Not translated     | https://www.reservix.de/berlin/venue/art-stalker/v41370?_locale=en                                                                 |
| Astra Kulturhaus                  | No              | —                                                    | —                  |                                                                                                                                    |
| ausland                           | Yes             | English first; `/de/` path, `hreflang`               | Not on the listing | https://ausland.berlin/de/program/all                                                                                              |
| B-Flat                            | Yes             | One field: German, links, English                    | One field          | [captured page](../events-importer/src/test/resources/scraper/bflat/bflat-event-emily-intsiful.html)                               |
| Backsteinboot                     | No              | —                                                    | —                  |                                                                                                                                    |
| Badehaus                          | Yes             | `/en/` path, `hreflang`                              | Not on the listing | https://badehaus-berlin.com/en/                                                                                                    |
| Baiz                              | No              | —                                                    | —                  |                                                                                                                                    |
| Ballhaus Ost                      | Yes             | WPML `?lang=en` linked by `hreflang`                 | Translated         | https://www.ballhausost.de/produktion/elektrik/?lang=en                                                                            |
| Ballhaus Spandau                  | No              | —                                                    | —                  |                                                                                                                                    |
| Ballhaus Wedding                  | No              | —                                                    | —                  |                                                                                                                                    |
| Bar jeder Vernunft                | Yes             | `/en/` path, `hreflang`                              | Translated         | https://www.bar-jeder-vernunft.de/en/whats-on/calendar.html                                                                        |
| Bar Tausend                       | Yes             | Separate page, `hreflang` on the link                | Translated         | https://tausendberlin.com/en/lineup/                                                                                               |
| Beate Uwe                         | No              | —                                                    | —                  |                                                                                                                                    |
| Berghain / Panorama Bar           | Yes             | `/en/` path, `hreflang`                              | Not on the listing | https://www.berghain.berlin/en/program/                                                                                            |
| Bergwerk-Club                     | No              | —                                                    | —                  |                                                                                                                                    |
| Berliner Ensemble                 | Yes             | `/en/` path, `hreflang`                              | Translated         | https://www.berliner-ensemble.de/en/production/three-sisters-drei-schwestern                                                       |
| Berliner Kriminal Theater         | No              | —                                                    | —                  |                                                                                                                                    |
| Bi Nuu                            | Yes             | `/en` path, `hreflang`                               | Not on the listing | https://binuu.de/en                                                                                                                |
| BKA Theater                       | No              | —                                                    | —                  |                                                                                                                                    |
| B.L.O. Kantine                    | No              | —                                                    | —                  |                                                                                                                                    |
| BlueMax Theater                   | Yes             | `/en/` path                                          | Translated         | https://showslot.com/en/cities/berlin/bluemax-theater/                                                                             |
| Bricks                            | No              | —                                                    | —                  |                                                                                                                                    |
| Brotfabrik                        | No              | —                                                    | —                  |                                                                                                                                    |
| Bürgerhaus Neuenhagen             | No              | —                                                    | —                  |                                                                                                                                    |
| CAPITOL Königs Wusterhausen       | No              | —                                                    | —                  |                                                                                                                                    |
| Cassiopeia                        | No              | —                                                    | —                  |                                                                                                                                    |
| Chamäleon                         | Yes             | `/en/` path, `hreflang`                              | Translated         | https://chamaeleonberlin.com/en/shows/kintsugi-berlin/                                                                             |
| Clärchens Ballhaus                | Yes             | `/en/` path, `hreflang`                              | Not translated     | https://claerchensball.haus/en/programm/                                                                                           |
| Clash Club                        | No              | —                                                    | —                  |                                                                                                                                    |
| Club der Visionäre                | No              | —                                                    | —                  |                                                                                                                                    |
| Club OST                          | No              | —                                                    | —                  |                                                                                                                                    |
| Colosseum                         | No              | —                                                    | —                  |                                                                                                                                    |
| Columbia Theater                  | No              | —                                                    | —                  |                                                                                                                                    |
| Columbiahalle                     | Yes             | Separate page, `hreflang` on the link                | Translated         | https://www.columbiahalle.berlin/events.html                                                                                       |
| Comedy Café Berlin                | No              | —                                                    | —                  |                                                                                                                                    |
| Cosmic Comedy Club                | No              | —                                                    | —                  |                                                                                                                                    |
| Crack Bellmer                     | No              | —                                                    | —                  |                                                                                                                                    |
| DARK MATTER                       | Yes             | `en.` subdomain, `hreflang`                          | Translated         | https://en.darkmatter.berlin/programm                                                                                              |
| Der Weiße Hase                    | Yes             | Separate page `/events-2`, `hreflang`                | Not on the listing | https://derweissehase.club/events-2                                                                                                |
| Deutsche Oper Berlin              | Yes             | `/en_EN/` path                                       | Translated         | https://deutscheoperberlin.de/en_EN/calendar                                                                                       |
| Deutsches Theater                 | Yes             | `/en/` path, `hreflang`                              | Translated         | https://www.deutschestheater.de/en/program/productions/spirit-and-the-dust                                                         |
| Die Stachelschweine               | No              | —                                                    | —                  |                                                                                                                                    |
| Die Wühlmäuse                     | No              | —                                                    | —                  |                                                                                                                                    |
| Donau115                          | No              | —                                                    | —                  |                                                                                                                                    |
| Downstairs Comedy Club            | No              | —                                                    | —                  |                                                                                                                                    |
| Drugstore                         | No              | —                                                    | —                  |                                                                                                                                    |
| DSTRKT                            | No              | —                                                    | —                  |                                                                                                                                    |
| Duncker Club                      | No              | —                                                    | —                  |                                                                                                                                    |
| Erreichbar                        | Unknown         | radar.squat.net sent a bot challenge                 | —                  |                                                                                                                                    |
| Eschschloraque Rümschrümp         | No              | —                                                    | —                  |                                                                                                                                    |
| fabrik Potsdam                    | Yes             | Session, set by `/language/de`                       | Unknown            | https://www.fabrikpotsdam.de/language/de                                                                                           |
| Festsaal Kreuzberg                | Yes             | `/en` path                                           | Not on the listing | https://festsaal-kreuzberg.de/en                                                                                                   |
| FEZ-Berlin                        | No              | —                                                    | —                  |                                                                                                                                    |
| Fitzroy                           | No              | —                                                    | —                  |                                                                                                                                    |
| Flughafen Tempelhof               | No              | The language switch offers no English event page     | —                  |                                                                                                                                    |
| Frachtkante                       | No              | —                                                    | —                  |                                                                                                                                    |
| Frannz Club                       | No              | —                                                    | —                  |                                                                                                                                    |
| freiheit fünfzehn                 | Yes             | `/en/` path, `hreflang`                              | Not on the listing | https://freiheit15.com/en/cultural-world                                                                                           |
| freiLand Potsdam                  | Yes             | `/en/` path                                          | Not translated     | https://www.freiland-potsdam.de/en/events                                                                                          |
| Friedrichstadt-Palast             | No              | —                                                    | —                  |                                                                                                                                    |
| Galiläakirche                     | No              | TranslatePress `/en/` path, machine translation only | —                  |                                                                                                                                    |
| gART.n                            | No              | —                                                    | —                  |                                                                                                                                    |
| Gärten der Welt                   | Yes             | `/en/` path, `hreflang`                              | Not on the listing | https://www.gaertenderwelt.de/en/events/events/                                                                                    |
| Giri                              | Yes             | `?lang=de` on the link                               | Not on the listing | https://giri.berlin/programme/?lang=de                                                                                             |
| Golden Gate                       | No              | —                                                    | —                  |                                                                                                                                    |
| Gretchen                          | Yes             | `/en/` path                                          | Not on the listing | https://www.gretchen-club.de/en/                                                                                                   |
| Gutenberg100                      | No              | —                                                    | —                  |                                                                                                                                    |
| Hafenbar                          | No              | —                                                    | —                  |                                                                                                                                    |
| Hans Otto Theater                 | No              | —                                                    | —                  |                                                                                                                                    |
| HAU1 Hebbel am Ufer               | Yes             | `hreflang`, German page at `/programm/`              | Translated         | https://www.hebbel-am-ufer.de/programm/spielplan-tickets/                                                                          |
| HAU2 Hebbel am Ufer               | Yes             | `hreflang`, German page at `/programm/`              | Translated         | https://www.hebbel-am-ufer.de/programm/spielplan-tickets/                                                                          |
| HAU3 Hebbel am Ufer               | Yes             | `hreflang`, German page at `/programm/`              | Translated         | https://www.hebbel-am-ufer.de/programm/spielplan-tickets/                                                                          |
| Haus der Berliner Festspiele      | Yes             | `/en/` path, no `hreflang`                           | Translated         | https://www.berlinerfestspiele.de/en/jazzfest-berlin/programm/2026/kalender/otomo-yoshihide-new-jazz-quintet                       |
| Haus der Sinne                    | No              | —                                                    | —                  |                                                                                                                                    |
| Haus der Statistik                | No              | —                                                    | —                  |                                                                                                                                    |
| Havanna                           | No              | —                                                    | —                  |                                                                                                                                    |
| Heideglühen                       | No              | —                                                    | —                  |                                                                                                                                    |
| Heimathafen Neukölln              | No              | —                                                    | —                  |                                                                                                                                    |
| Helleum II                        | Yes             | `/en/` path, `hreflang`                              | Translated         | https://www.planetarium.berlin/en/tickets                                                                                          |
| Hole 44                           | Yes             | `/en/` path, `hreflang`                              | Not on the listing | https://hole-berlin.de/en/                                                                                                         |
| House of Music Berlin             | No              | —                                                    | —                  |                                                                                                                                    |
| Humboldt Forum                    | Yes             | `/de/` path, API `lang=` parameter                   | Unknown            | https://www.humboldtforum.org/de/programm/                                                                                         |
| Humboldthain Club                 | Yes             | One field: `English version above`                   | One field          | [captured page](../events-importer/src/test/resources/scraper/humboldthain/humboldthain-api.json)                                  |
| Huxleys Neue Welt                 | Yes             | `/en/` path, `hreflang`                              | Not on the listing | https://huxleysneuewelt.de/en/events/                                                                                              |
| Incognito Showpalast              | No              | —                                                    | —                  |                                                                                                                                    |
| Interkosmos                       | No              | —                                                    | —                  |                                                                                                                                    |
| Jonny Knüppel                     | Yes             | One field: English, then `DE`                        | One field          | [captured page](../events-importer/src/test/resources/scraper/jonnyknuppel/jonnyknuppel-overview.html)                             |
| Jugendclub Café Köpenick          | No              | —                                                    | —                  |                                                                                                                                    |
| Junction Bar                      | No              | —                                                    | —                  |                                                                                                                                    |
| Kabarett-Theater DISTEL           | No              | —                                                    | —                  |                                                                                                                                    |
| Kabarett Obelisk                  | Yes             | `?_locale=en` on the Reservix pages                  | Not translated     | https://www.reservix.de/potsdam/venue/kabarett-obelisk-potsdam/v16677?_locale=en                                                   |
| Kaiser-Wilhelm-Gedächtnis-Kirche  | No              | —                                                    | —                  |                                                                                                                                    |
| Kallasch&                         | No              | —                                                    | —                  |                                                                                                                                    |
| Kantine am Berghain               | Yes             | `/en/` path, `hreflang`                              | Not on the listing | https://www.berghain.berlin/en/program/kantine-am-berghain/                                                                        |
| KAOS Berlin                       | No              | —                                                    | —                  |                                                                                                                                    |
| Karakas                           | No              | —                                                    | —                  |                                                                                                                                    |
| Kater                             | No              | —                                                    | —                  |                                                                                                                                    |
| Kesselhaus                        | Yes             | `/en/` path                                          | Not on the listing | https://www.kesselhaus.net/en/calendar                                                                                             |
| KitKatClub                        | No              | —                                                    | —                  |                                                                                                                                    |
| Klubhaus Ludwigsfelde             | No              | —                                                    | —                  |                                                                                                                                    |
| Klunkerkranich                    | Yes             | One field: German, `[EN]`, English                   | One field          | https://klunkerkranich.org/events/2026-10-09-trauma-mia-presents-bass-island-w-clavd-frau-kaufmann-confred-trauma-mia-resi-regelt/ |
| Komödie am Kurfürstendamm         | No              | —                                                    | —                  |                                                                                                                                    |
| Komödie im Ernst-Reuter-Saal      | No              | —                                                    | —                  |                                                                                                                                    |
| Konrad Tönz Bar                   | No              | —                                                    | —                  |                                                                                                                                    |
| KØPI                              | No              | —                                                    | —                  |                                                                                                                                    |
| Kreuzwerk                         | No              | —                                                    | —                  |                                                                                                                                    |
| Kühlspot Social Club              | No              | —                                                    | —                  |                                                                                                                                    |
| Kugelbar                          | No              | —                                                    | —                  |                                                                                                                                    |
| Kulturgießerei                    | No              | —                                                    | —                  |                                                                                                                                    |
| Kulturhaus Alte Schule            | No              | —                                                    | —                  |                                                                                                                                    |
| Kulturhaus Babelsberg             | No              | —                                                    | —                  |                                                                                                                                    |
| Kulturhaus Insel Berlin           | Yes             | One field: `[English below]`                         | One field          | [captured page](../events-importer/src/test/resources/scraper/insel/insel-events.json)                                             |
| Kulturhaus Peter Edel             | No              | —                                                    | —                  |                                                                                                                                    |
| Kulturhaus Spandau                | No              | —                                                    | —                  |                                                                                                                                    |
| KW Institute for Contemporary Art | Yes             | English first; `/de/` path, language menu link       | Translated         | https://www.kw-berlin.de/de/veranstaltungen                                                                                        |
| LabSaal                           | No              | —                                                    | —                  |                                                                                                                                    |
| LARK                              | No              | —                                                    | —                  |                                                                                                                                    |
| Leopold Bloom                     | No              | —                                                    | —                  |                                                                                                                                    |
| Lido                              | No              | —                                                    | —                  |                                                                                                                                    |
| Lindenpark Potsdam                | No              | —                                                    | —                  |                                                                                                                                    |
| Liquidrom                         | Yes             | `/en/` path                                          | Translated         | https://www.liquidrom-berlin.de/en/events.php                                                                                      |
| Loge                              | Yes             | `/en` path, `hreflang`                               | Unknown            | https://www.loge-berlin.org/en                                                                                                     |
| L.U.X                             | No              | —                                                    | —                  |                                                                                                                                    |
| MAAYA                             | No              | —                                                    | —                  |                                                                                                                                    |
| Madame Claude                     | No              | —                                                    | —                  |                                                                                                                                    |
| Mad Monkey Room                   | No              | —                                                    | —                  |                                                                                                                                    |
| Marmorbar                         | Yes             | `/en/` path, `hreflang`                              | Not on the listing | https://www.marmorbar.com/en/event-list                                                                                            |
| Maschinenhaus                     | Yes             | `/en/` path                                          | Not on the listing | https://www.kesselhaus.net/en/calendar                                                                                             |
| Matrix Club Berlin                | Yes             | `/en/` path, language buttons                        | Translated         | https://www.matrix-berlin.de/en/night/social                                                                                       |
| Max-Schmeling-Halle               | Yes             | `/en/` path, `hreflang`                              | Not on the listing | https://www.velomax.de/en/events                                                                                                   |
| Maxim Gorki Theater               | Yes             | `/en/` path, `hreflang`                              | Translated         | https://www.gorki.de/en/the-hearing-trumpet                                                                                        |
| Maxxim Club                       | No              | —                                                    | —                  |                                                                                                                                    |
| M-BIA                             | No              | —                                                    | —                  |                                                                                                                                    |
| Mehringhof-Theater                | No              | —                                                    | —                  |                                                                                                                                    |
| Mein Freund Harvey                | No              | —                                                    | —                  |                                                                                                                                    |
| Metropol                          | No              | —                                                    | —                  |                                                                                                                                    |
| migas                             | No              | —                                                    | —                  |                                                                                                                                    |
| Mikropol                          | Yes             | `/en/` path, `hreflang`                              | Not on the listing | https://mikropol-berlin.de/en/                                                                                                     |
| Minimal Bar                       | No              | —                                                    | —                  |                                                                                                                                    |
| Modus Berlin                      | No              | —                                                    | —                  |                                                                                                                                    |
| Monarch                           | No              | —                                                    | —                  |                                                                                                                                    |
| Monster Ronson's Ichiban Karaoke  | No              | —                                                    | —                  |                                                                                                                                    |
| Morphine Raum                     | No              | —                                                    | —                  |                                                                                                                                    |
| MS Hoppetosse                     | No              | —                                                    | —                  |                                                                                                                                    |
| Neue Kammerspiele                 | No              | —                                                    | —                  |                                                                                                                                    |
| Neue Zukunft                      | No              | —                                                    | —                  |                                                                                                                                    |
| Neuköllner Oper                   | Yes             | `/en/performance/<slug>/` linked by `hreflang`       | Translated         | https://www.neukoellneroper.de/en/performance/blue-hour/                                                                           |
| Ofenhaus am Gaswerk               | No              | —                                                    | —                  |                                                                                                                                    |
| OHM                               | No              | —                                                    | —                  |                                                                                                                                    |
| Olympiastadion Berlin             | Yes             | `/en/` path, `hreflang`                              | Translated         | https://olympiastadion.berlin/en/dates-and-tickets/                                                                                |
| Orangerie Neukölln                | Yes             | `?lang=en` on the link                               | Not on the listing | https://www.orangerie-nk.de/?lang=en                                                                                               |
| Orangerie Oranienburg             | No              | —                                                    | —                  |                                                                                                                                    |
| Orania.Berlin                     | Yes             | English first; `/de/` path, `hreflang`               | Translated         | https://orania.berlin/de/konzerte                                                                                                  |
| ORWOhaus                          | No              | —                                                    | —                  |                                                                                                                                    |
| Paloma                            | No              | —                                                    | —                  |                                                                                                                                    |
| PANDA platforma                   | Yes             | One field: Russian, `[EN]`, English                  | One field          | [captured page](../events-importer/src/test/resources/scraper/pandaplatforma/pandaplatforma-events.json)                           |
| Panke Culture                     | No              | —                                                    | —                  |                                                                                                                                    |
| Parkbühne Wuhlheide               | No              | —                                                    | —                  |                                                                                                                                    |
| Parkdeck Eventlocation            | No              | —                                                    | —                  |                                                                                                                                    |
| PAS                               | Yes             | German About page, `/pas-de/`                        | Not on the listing | https://pas-berlin.org/pas-de/                                                                                                     |
| Passionskirche                    | No              | IONOS website translator, machine translation only   | —                  |                                                                                                                                    |
| Pastiche                          | No              | —                                                    | —                  |                                                                                                                                    |
| Pfefferberg Haus 13               | No              | —                                                    | —                  |                                                                                                                                    |
| Pfefferberg Theater               | Yes             | One field: `ENGLISH VERSION`                         | One field          | https://pfefferberg-theater.de/spielplan/kalender/barbaren-barbies/                                                                |
| Pirates Berlin                    | No              | —                                                    | —                  |                                                                                                                                    |
| Pirschheide                       | No              | —                                                    | —                  |                                                                                                                                    |
| Planetarium am Insulaner          | Yes             | `/en/` path, `hreflang`                              | Translated         | https://www.planetarium.berlin/en/tickets                                                                                          |
| PKH Warehouse                     | No              | —                                                    | —                  |                                                                                                                                    |
| Privatclub                        | Yes             | One field: `— english version —`                     | One field          | https://privatclub-berlin.de/                                                                                                      |
| PUNCH L!NE Club                   | Yes             | `/en/` path                                          | Not on the listing | https://punchlineberlin.com/en/tickets                                                                                             |
| Quasimodo                         | Yes             | `/en/` path, `hreflang`                              | Not on the listing | https://quasimodo.club/en/events                                                                                                   |
| Quatsch Comedy Club               | No              | —                                                    | —                  |                                                                                                                                    |
| Radialsystem                      | Yes             | `/en/` path, no `hreflang`                           | Translated         | https://www.radialsystem.de/en/programm/programm/                                                                                  |
| RambaZamba Theater                | Yes             | `/en/spielplan/<slug>` linked by `hreflang`          | Translated         | https://www.rambazamba-theater.de/en/spielplan/the-rocky-horror-drag-show-22-12-2026                                               |
| Ratibortheater                    | Yes             | `/en/` path                                          | Not translated     | https://www.ratibortheater.de/en/spielplan                                                                                         |
| Renaissance-Theater               | No              | —                                                    | —                  |                                                                                                                                    |
| Renate                            | No              | —                                                    | —                  |                                                                                                                                    |
| Richten25                         | No              | —                                                    | —                  |                                                                                                                                    |
| Ritter Butzke                     | No              | —                                                    | —                  |                                                                                                                                    |
| Roadrunner's Paradise             | No              | —                                                    | —                  |                                                                                                                                    |
| ROSA                              | No              | —                                                    | —                  |                                                                                                                                    |
| S Arena Bernau                    | No              | —                                                    | —                  |                                                                                                                                    |
| Säälchen                          | No              | —                                                    | —                  |                                                                                                                                    |
| Scala Kulturpalast                | No              | —                                                    | —                  |                                                                                                                                    |
| Schaubühne am Lehniner Platz      | Yes             | `/en/` path, language switch without `hreflang`      | Translated         | https://www.schaubuehne.de/en/productions/stereophonic.html                                                                        |
| Scheinbar Varieté                 | No              | —                                                    | —                  |                                                                                                                                    |
| Schlosspark Theater               | No              | —                                                    | —                  |                                                                                                                                    |
| Schokoladen                       | No              | —                                                    | —                  |                                                                                                                                    |
| Showfenster Theater               | No              | —                                                    | —                  |                                                                                                                                    |
| silent green                      | Yes             | `/en/` path, `hreflang`                              | Translated         | https://www.silent-green.net/en/programme                                                                                          |
| Sisyphos                          | No              | —                                                    | —                  |                                                                                                                                    |
| Slap'd                            | No              | —                                                    | —                  |                                                                                                                                    |
| Slaughterhouse                    | No              | —                                                    | —                  |                                                                                                                                    |
| SO36                              | Yes             | One field: `(Deutsche Version unten)`                | One field          | [captured page](../events-importer/src/test/resources/scraper/so36/so36-detail-tiers.html)                                         |
| Soda Club                         | No              | `hreflang` `en` redirects to the German page         | —                  |                                                                                                                                    |
| Sonnenraum                        | No              | —                                                    | —                  |                                                                                                                                    |
| Sophiensæle                       | Yes             | `hreflang` `en` on each production page              | Translated         | https://sophiensaele.com/en/stueck/clowns-in-flames                                                                                |
| Soulcat                           | No              | —                                                    | —                  |                                                                                                                                    |
| Speakeazy                         | Yes             | One field: German, `EN`, English                     | One field          | https://www.speakeazyberlin.de/events                                                                                              |
| Speiches Rock- und Blueskneipe    | No              | —                                                    | —                  |                                                                                                                                    |
| Spindler & Klatt                  | Yes             | `/en/` path, `hreflang`                              | Not on the listing | https://www.spindlerklatt.com/en/club                                                                                              |
| Stadthalle am Steintor            | No              | —                                                    | —                  |                                                                                                                                    |
| Stadthalle Falkensee              | No              | —                                                    | —                  |                                                                                                                                    |
| Stadtklubhaus Hennigsdorf         | No              | —                                                    | —                  |                                                                                                                                    |
| Studio IIII                       | No              | —                                                    | —                  |                                                                                                                                    |
| Supamolly                         | No              | —                                                    | —                  |                                                                                                                                    |
| Surprise Club                     | No              | —                                                    | —                  |                                                                                                                                    |
| T-Werk                            | Yes             | `/en/` path                                          | Not translated     | https://www.t-werk.de/en/                                                                                                          |
| TD Berlin                         | No              | —                                                    | —                  |                                                                                                                                    |
| Tempodrom                         | Yes             | `/en/` path, `hreflang`                              | Not on the listing | https://www.tempodrom.de/en/events-and-tickets/                                                                                    |
| The Cloud                         | No              | GTranslate widget, machine translation only          | —                  |                                                                                                                                    |
| The Door                          | No              | —                                                    | —                  |                                                                                                                                    |
| The Playce                        | Yes             | `/en/` path, `hreflang`                              | Translated         | https://www.potsdamerplatz.de/en/events/                                                                                           |
| The Wall Comedy Club              | No              | —                                                    | —                  |                                                                                                                                    |
| Theater an der Parkaue            | No              | —                                                    | —                  |                                                                                                                                    |
| Theater der kleinen Form          | No              | —                                                    | —                  |                                                                                                                                    |
| Theater im Delphi                 | Yes             | `/en/` path                                          | Translated         | https://theater-im-delphi.de/en/programm/                                                                                          |
| Theater JARO                      | Yes             | `/en/` path; `robots.txt` disallows it               | —                  | https://www.theater-jaro.de/en/programme/                                                                                          |
| Theaterschiff Potsdam             | No              | —                                                    | —                  |                                                                                                                                    |
| Tiffany Club                      | No              | —                                                    | —                  |                                                                                                                                    |
| TIPI am Kanzleramt                | Yes             | `/en/` path, `hreflang`                              | Translated         | https://www.tipi-am-kanzleramt.de/en/whats-on/calendar.html                                                                        |
| Torhaus Berlin                    | Yes             | `/en` path, `hreflang`                               | Not on the listing | https://torhausberlin.de/en                                                                                                        |
| Tresor                            | No              | —                                                    | —                  |                                                                                                                                    |
| Uber Arena                        | Unknown         | The page refused the request (406)                   | —                  |                                                                                                                                    |
| Uber Eats Music Hall              | Yes             | `/en/` path                                          | Unknown            | https://www.uber-eats-music-hall.de/en/events/all/                                                                                 |
| ufaFabrik                         | Yes             | `/en/` path                                          | Not on the listing | https://ufafabrik.de/en/program.html                                                                                               |
| UFO im Velodrom                   | Yes             | `/en/` path, `hreflang`                              | Not on the listing | https://www.velomax.de/en/events                                                                                                   |
| Urania                            | No              | —                                                    | —                  |                                                                                                                                    |
| Urban Spree                       | Yes             | English first; `/de/` and `/fr/` paths               | Not on the listing | https://www.urbanspree.com/de/program/                                                                                             |
| Velodrom                          | Yes             | `/en/` path, `hreflang`                              | Not on the listing | https://www.velomax.de/en/events                                                                                                   |
| VOID Club                         | Yes             | One field, in the club text only                     | Not on the listing | https://www.void-club.de/                                                                                                          |
| Volksbühne Berlin                 | Yes             | `/en/` path, `hreflang`                              | Translated         | https://www.volksbuehne-berlin.de/en/                                                                                              |
| Volksbühne Prater                 | Yes             | `/en/` path, `hreflang`                              | Translated         | https://www.volksbuehne-berlin.de/en/                                                                                              |
| WABE                              | No              | —                                                    | —                  |                                                                                                                                    |
| Waldbühne                         | Yes             | `/en/` path, `hreflang`                              | Not on the listing | https://www.waldbuehne-berlin.de/en/events-and-tickets/                                                                            |
| Waschhaus Potsdam                 | No              | —                                                    | —                  |                                                                                                                                    |
| Weekend                           | No              | —                                                    | —                  |                                                                                                                                    |
| Weltwirtschaft                    | Yes             | `/en/` site pages; events in German only             | Not on the listing | https://weltwirtschaft.berlin/en/restaurant-2/                                                                                     |
| Wiener Blut                       | No              | —                                                    | —                  |                                                                                                                                    |
| Wilhelm-Foerster-Sternwarte       | Yes             | `/en/` path, `hreflang`                              | Translated         | https://www.planetarium.berlin/en/tickets                                                                                          |
| Wintergarten Varieté              | No              | —                                                    | —                  |                                                                                                                                    |
| Wild at Heart                     | No              | —                                                    | —                  |                                                                                                                                    |
| YAAM                              | No              | GTranslate widget, machine translation only          | —                  |                                                                                                                                    |
| Yorckschlösschen                  | No              | English pages, but none for the programme            | —                  |                                                                                                                                    |
| Z Bar                             | No              | —                                                    | —                  |                                                                                                                                    |
| Zebrano-Theater                   | No              | —                                                    | —                  |                                                                                                                                    |
| Zeiss-Großplanetarium             | Yes             | `/en/` path, `hreflang`                              | Translated         | https://www.planetarium.berlin/en/tickets                                                                                          |
| Zenner                            | Yes             | Script switch, no URL                                | Unknown            | https://zenner.berlin/programm                                                                                                     |
| Zig Zag Hall                      | Yes             | One field: `(for English please scroll down)`        | One field          | [captured page](../events-importer/src/test/resources/scraper/zigzag/zigzag-hall-detail.html)                                      |
| Zig Zag Jazz Club                 | Yes             | One field: `(for English please scroll down)`        | One field          | [captured page](../events-importer/src/test/resources/scraper/zigzag/zigzag-detail.html)                                           |
| ZIMMER 16                         | No              | —                                                    | —                  |                                                                                                                                    |
| Zirkus Mond                       | Yes             | One field: `DE` and `EN` labels                      | One field          | [captured page](../events-importer/src/test/resources/scraper/zirkusmond/zirkusmond-show-381.json)                                 |
| Zita Club & Bar                   | No              | TranslatePress `/en/` path, event text untranslated  | —                  |                                                                                                                                    |
| Zitadelle                         | Yes             | `/en/` path, `hreflang`                              | Not on the listing | https://citadel-music-festival.de/en/events/                                                                                       |
| ZK/U                              | Yes             | `/de/` path, `hreflang`; many pages untranslated     | Translated         | https://www.zku-berlin.org/de/                                                                                                     |
| Zosch                             | No              | —                                                    | —                  |                                                                                                                                    |
| Zur Klappe                        | No              | —                                                    | —                  |                                                                                                                                    |

## 🔨 Ready to implement

Analyzed and scrapable — the candidates for the next `/scaffold-importer` runs. **Priority** reflects data richness and effort, not venue importance.

**Most rows here already have a venue page without events** (#2766). The page links to the venue's programme, and
`/add-venue` creates it. An importer for such a venue reuses the existing row, as `/scaffold-importer` § 6 says.

**A row reaches this table only by being read.** Every entry was confirmed by fetching the raw HTML or JSON and
reading the events out of it, with no headless browser, per [ADR-007](adr/ADR-007_WEB_SCRAPING_STRATEGY.md). The
[Unanalyzed](#-not-analyzed-yet) table holds the next candidates to open.

**The RA event count is a poor priority signal, and a promoter listing is a good one.** Insel der Jugend was recorded
with 2 RA events and publishes 39 upcoming on its own site. Der Weiße Hase's 17 understate a listing that runs two
months out with full DJ lineups. Three of the richest finds carried no RA count at all: Kulturhaus Peter Edel,
Colosseum and Gärten der Welt. They reached this document only through Loft, Puschen and Landstreicher Konzerte. In
the other direction, DNA. CLUB's 23 RA events appear nowhere in the venue's own calendar. Weight a promoter mention at
least as heavily as an RA count when the next batch is prioritised.

| Name           | URL                                            | Type  | Priority | Comment                                                |
| -------------- | ---------------------------------------------- | ----- | -------- | ------------------------------------------------------ |
| KuBiZ          | https://www.kubiz-wallenberg.de/               | Other | Low      | WordPress posts; date in the title; jazz about monthly |
| Villa Kuriosum | https://www.villakuriosum.net/veranstaltungen/ | Other | Low      | TEC REST API; 37 events in 2026, mostly workshops      |

**The [Clubcommission member list](https://www.clubcommission.de/members/) was read on 2026-10-03.** Its 187 members gave
seven rows here, which are all imported now, and 26 rows in [Blocked](#-blocked--deferred). The rest are party collectives,
festivals, agencies and associations, or are recorded already.

**The KuBiZ row was opened on 2026-10-04.** It came from the [Unanalyzed](#-not-analyzed-yet) table.

**The theatre rows were opened on 2026-12-22** (#7120). Each programme was read with one plain request, and each `robots.txt`
allows it.

**Gärten der Welt** set the precedent for the next park- or campus-like source when it was
[imported](#-imported). The row's category decides whether it is programme at all. Its guided tours, workshops, yoga
sessions and handicraft afternoons — 28 of the 41 upcoming rows — are park activities rather than a stage programme.
They are excluded, and the remaining 13 are imported. The rule lives in one predicate, `isProgrammeCategory`, which is
where to revisit it.

_A theater, comedy or arena-scale room is in scope, not only a live-music club. Bar jeder Vernunft set that
precedent. Its programme is imported, and the venue's own genre decides whether a night is a concert or a staged show.
**Comedy clubs and theatres are in scope** ([EVENT_SCOPE.md §5](EVENT_SCOPE.md)). A venue of either kind sitting in
[Blocked](#-blocked--deferred) on that question can be moved here and scaffolded like any other source. That precedent
does **not** extend to classical concerts and orchestras. Those are **deferred, not rejected**. The data shape
differs: an orchestra plus a conductor plus soloists, rather than a headliner with support. `ArtistRole` and the genre
vocabulary must be extended first._

## ⛔ Blocked / deferred

Analyzed, but there is nothing worth importing today. Revisit when the blocker changes. That means a redesigned
website, a headless browser (deferred per [ADR-007](adr/ADR-007_WEB_SCRAPING_STRATEGY.md)), or the Havanna-style
derived-occurrence approach applied to undated recurring nights.

**Resident Advisor is not a source, and it does not become one without RA's written permission (#356).** RA's
[terms of use](https://ra.co/terms) forbid access by any means that RA did not authorise in writing. They name scripts,
bots, crawlers and scrapers (§4.4(f)). §4.4(a) also forbids automated extraction of content or data for commercial
purposes. English law governs the terms. The database right may also protect RA's event listings as a whole. RA has no
public API. The GraphQL endpoint behind the site is internal, and `robots.txt` disallows `/api/`. The terms decide
the question, not `robots.txt`. The rule covers candidate sweeps too. Read RA by hand in a browser, never by script.

**DICE is not a source either, for the same reason (#5902).** The German
[terms of use](https://dicefm.zendesk.com/hc/en-gb/articles/4420213578769-Germany-Terms-of-Use) forbid access to any
part of the services by a manual or automated process. They name scripts and web crawlers (§6.4). German law governs
the terms (§9.3). `robots.txt` allows `/` and disallows `/api/`, and a script gets a venue page today. The terms still
decide. No importer reads `dice.fm/venue/<slug>`. A DICE ticket link that a venue's own page carries is not affected,
because the importer stores the link and does not fetch it.

A venue that publishes only on RA or DICE still has four routes:

1. Ask the venue for a feed of its own, for example an iCal link or a shared calendar.
2. Enter its events by hand, as #334 plans.
3. Link to the venue's RA or DICE page. A plain link copies no data.
4. Ask RA or DICE for written permission or a data partnership. That is the only route to their own data. DICE takes
   requests at <https://dice.fm/partners/contact>.

The **Unblocked by** column reads `Site change / manual entry` for these venues.

**The RBB Sendesaal is blocked on scope, not on scraping**, and it is the one entry worth explaining. Its concerts sit
in a ROC calendar that is server-rendered and venue-attributed, so the scraping works. It is an orchestral house.
Classical is **wanted but deferred** until `ArtistRole` and the genre vocabulary can represent an orchestra with a
conductor and soloists ([EVENT_SCOPE.md §5](EVENT_SCOPE.md)). Importing it before then would flatten its programme
into headliner-plus-support, which is wrong in a way that is expensive to unpick later. It stays here on purpose, not
through neglect. Answer that question and the importer is a short job. The ROC calendar attributes each concert to a
venue, so `.ConcertListItem-location` is the only filter needed.

Four entries had their blocker _change_ without unblocking, which is worth knowing before anyone spends effort on
them:

- **The Pearl** is no longer JS-only. Its Tribe REST API answers, so a headless browser would not help. The API
  lists no upcoming events. It is a thin-programme problem, not a rendering one.
- **Arena Berlin** moved to The Events Calendar, so scraping it would be trivial. But all 5 entries are trade fairs —
  deGUT, BUCHBERLIN, Einstieg Berlin. The blocker was never the markup.
- **Prachtwerk** gained a Programm page that is empty (Squarespace reports `itemCount: 0`). Its gigs are real, and
  they reach the web only through Loft's listing, which names Prachtwerk more often than any other house.
- **Loft** was blocked on thin, year-less dates. Its redesign turned it into a full cross-venue promoter listing, so
  it is now in [Promoters](#-promoters).

**Artliners Berlin**'s domain stopped resolving altogether. Bohnengold, OXI and Zuckerzauber still redirect to Facebook
or Instagram. Their HTTPS is broken, so they answer only over `http://`.

**Alte Feuerwache THF** is a seasonal interim use at Tempelhof airport. Its 2026 season ends on 17 October. The
calendar is server-rendered, with dates, categories and line-ups, so it is easy to parse. Look at it again when the
next season is announced.

**Ballhaus Berlin** is easy to parse but cannot be fetched. Its `robots.txt` answers HTTP 500, and so does every missing
path, because the server's error page is broken too. RFC 9309 reads a 5xx as a complete disallow, and `RobotsTxtFilter`
enforces that (#887). The importer is built (`BallhausBerlinWebsiteImporter`), but the seed file has no source for the
venue. When `robots.txt` answers 200 or 404, add the source to `ballhaus-berlin.json` and a `RESULTS.tsv` licence row.

**Kunstfabrik Schlot** is easy to parse but may not be fetched. Its `robots.txt` reads `User-agent: *` and
`Disallow: *`, which disallows every path, and `RobotsTxtFilter` refuses every request. The WordPress list at
`/programm/` links one page per event, and the year, the time and the price are only on those pages. `schlot.de` shows
only a placeholder. The Events Calendar REST API and iCal are switched off, and the `Product` JSON-LD on an event page
carries a price of `0` USD. Scaffold it once `robots.txt` allows `/programm/` and `/event/`.

**Ankerklause** was opened on 2026-12-30. It came from the club guide clubguideberlin.de. Ankerklause is a pub at Kottbusser Damm 104. It announces about one DJ night a month in a news post, and the date is only in the prose.

**A handful of tickets is not a programme.** The bar for a candidate is whether the source reflects what the venue is
doing, not whether it yields a non-zero count. A shop that sells one series a month presents that series as if it were
the whole programme. Sisyphos looked like that case. Its shop sells `generationS`, one night a month, beside the
T-shirts. The real programme is on the homepage, in iframes that a script fills from
`dashboard.sisyphos-berlin.net/kalender-media/events.json`. A plain fetch of the homepage shows none of it. So look
inside the iframes before you call a venue's programme missing. The importer reads that calendar first (ADR-038). The
shop adds prices, and the fan-run sisy.fan adds each weekend's line-up and set times, with its developer's permission
(ADR-036). The importer reads sisy.fan only from Friday 22:00 to Sunday 04:00.

**The blockers repeat, and not one of them is "the venue is too small".** They are worth reading as a group, because
each is cheap to recognise before spending time on a candidate:

- **Squarespace accounts for two of them.** Bar Neun and Unkompress both serve a large page whose event
  content is client-side only. Bar Neun's 1.1 MB of HTML yields no event text at all. Prachtwerk above is the same
  story.
- **Two sites hand the programme back to RA.** Bulbul Berlin's "Program" button links to `ra.co/clubs/175191`, and its
  own page carries opening hours plus "Special dates (Check: RA)". VOID Club links to RA _for tickets_ while still
  listing the events itself, which is why it is now [imported](#-imported).
- **Neue Nationalgalerie repeats the Hamburger Bahnhof result exactly.** The shared SMB TYPO3 calendar renders cleanly
  and is richly dated, and every entry is a Workshop, Gespräch or Öffentliche Führung. Its 11 RA events are concert
  bookings that never reach the museum's own calendar.

- **Eight venues have no website at all**, only Instagram, Facebook or an RA club page. They are Haus der Visionäre,
  Atemporal, Prisma, Mena Berlin, Phantom Bar, Containerhafen, Rosie's Bar and Süss war gestern. ROSA and RAW-Gelände
  now have their own sites.
- **A second RA sweep on 2026-09-13 found the same shapes again.** The eight-week window held 1123 events at
  234 venues. Every venue with two or more events and no row here was opened, seventeen in all, and not one was
  importable then. Six have no site of their own: 90mil, West Germany, Torte Bar, Ipse, Lauschangriff and Studiodb.
  PKH Warehouse had none then. Its site pkh.events lists its nights, and it is now imported. YAAM ran EventON with no upcoming events. It now runs The Events Calendar and is imported. Musikbrauerei is the only one with dated HTML, a
  hand-edited page that keeps its 2025 entries and holds two upcoming concerts. RA's `Void Hall` is VOID Club, already
  imported.
  Searching for an own domain is still worth it everywhere else. It turned up twelve venue sites this document did not
  have, and exactly one of them — Der Weiße Hase — carries a live programme.
- **arkaoda closed on 2026-08-30.** The Neukölln outpost of the Istanbul bar announced it in the last event it
  published. The programme page still answers 200. It serves the bare template, because there is no programme.
  `V051` removes the venue, its source row and its one past event from both clusters (#1788). It is not listed
  above. Do not add it back.
- **The 2026-10-04 sweep left four rows on a scope decision.** Begine is a women's centre, and Sama32 opens its nights
  to association members only. Whether an event with a closed audience is in scope is a product decision.
  Blackmore's plays classical recitals, which the RBB Sendesaal paragraph above covers. Kunstquartier Bethanien is an
  art centre, and its preview page holds one performance.
- **Two recorded domains are dead.** `kulturbrauerei-berlin.de` answers 523 from Cloudflare. Wendel's `nstp.de` serves
  plain HTTP only, and its TLS handshake fails outright. Bredouille and Tausend moved to new domains, and their rows
  carry them.
- **A site is not a listing.** YSY, FOUND, Golden Flamingo, Coco Boule, Atelier Rooftop, Emma Pea, Beach
  Neukölln and Komplex Berlin all render fine and publish no events. Funkhaus Berlin's EVENTS page is an archive that stops in 2019.
- **Three calendars describe something other than a programme.** KINDL renders tours and exhibition openings,
  Genezarethkirche a parish calendar of services and choir rehearsals, and Spielbank Berlin casino promotions. That is
  the Hamburger Bahnhof result, three times over. **DNA. CLUB** is the same shape with an extra twist. Its events do
  live in a machine-readable Elfsight calendar, the format already imported for Neue Zukunft and Humboldthain. But
  that calendar spans 28 locations, including hotels and other clubs. It holds dance classes and workshops rather than
  the club nights RA lists for the venue.
- **Birgit & Bier and Œlgarten publish only undated weekly series.** "Every Thursday Morgan's Dragshow", and a Sangria
  Friday with an empty occurrence list. A Havanna-style derived occurrence would fix it.

**Rough Trade Berlin** loads its events from `POST /api/algolia/search`, index `prod.events.EN.eu`, facet
`venueHandle.label`. The hits are clean JSON, and each one links to DICE. Cloudflare answers 403 to the scraper
`User-Agent` on that endpoint, and `robots.txt` allows it. Only a browser disguise gets through, so the source stays blocked.
Its DICE venue page is not a way around this, because DICE is not a source (#5902). The route that is open is to ask
Rough Trade to let the scraper `User-Agent` through Cloudflare.

| Name                              | URL                                                              | Type         | Blocker                                                                                                                                                    | Unblocked by               |
| --------------------------------- | ---------------------------------------------------------------- | ------------ | ---------------------------------------------------------------------------------------------------------------------------------------------------------- | -------------------------- |
| DNA. CLUB — urban Space           | https://www.dna-artclub.com/events                               | Club         | Elfsight calendar is cross-location classes and workshops                                                                                                  | Site change / manual entry |
| Birgit (Birgit & Bier)            | https://www.birgit.club/                                         | Techno Club  | Wix one-pager; only undated weekly series                                                                                                                  | Havanna-style occurrences  |
| Prisma                            | —                                                                | Club         | No own site; Instagram and RA only                                                                                                                         | Site change / manual entry |
| Spielbank Berlin                  | https://www.spielbank-berlin.de                                  | Other        | Casino promotions; `/events` 404s                                                                                                                          | Site change                |
| Haus der Visionäre                | —                                                                | Bar          | No own site; not in the CdV listing either                                                                                                                 | Site change / manual entry |
| Ikii                              | https://ikiiberlin.com/                                          | Bar          | GoDaddy splash page; no programme                                                                                                                          | Site change                |
| Bar Neiro                         | https://barneiro.com/                                            | Bar          | Listening bar; no programme page; sessions on Instagram, ADR-048                                                                                           | Site change / manual entry |
| Rhinoçéros                        | https://rhinoceros-berlin.com/                                   | Bar          | Jazz kissa; the site points to Instagram, read by ADR-048                                                                                                  | Site change / manual entry |
| Rollberg26                        | https://rollberg26.de/                                           | Club         | Ex-SchwuZ hire hall; no programme; nights on Instagram, ADR-048                                                                                            | Site change / manual entry |
| Atemporal                         | —                                                                | Club         | No own site; RA and DICE only                                                                                                                              | Site change / manual entry |
| Süss war gestern                  | —                                                                | Bar          | No own site; events and DJ line-ups on Instagram                                                                                                           | Site change / manual entry |
| Wendel                            | http://www.nstp.de/nstp/frameset-wendel.htm                      | Bar          | Café one-pager, no programme; HTTPS handshake fails                                                                                                        | Site change                |
| Funkhaus Berlin                   | https://www.funkhaus-berlin.net/                                 | Concert Hall | Blogger site; the events archive ends in 2019                                                                                                              | Site change / promoter     |
| Kraftwerk Berlin                  | https://kraftwerkberlin.de/de/programm                           | Concert Hall | Programme page empty between festivals (Atonal, CONTRA)                                                                                                    | Site change / promoter     |
| Œlgarten                          | https://www.oelgarten.com/en                                     | Open Air     | Wix Events; two open-ended weekly series, no occurrences                                                                                                   | Havanna-style occurrences  |
| Rough Trade Berlin                | https://www.roughtrade.com/en-de/events/berlin                   | Other        | Cloudflare 403 on its Algolia events API; events are DICE's                                                                                                | Site change / manual entry |
| Rosie's Bar                       | —                                                                | Bar          | Bar of The Circus Hostel; no listing of its own                                                                                                            | Site change / manual entry |
| Kulturbrauerei Open Air           | https://www.kulturbrauerei.de/                                   | Open Air     | Grounds site links out to each house; no own programme                                                                                                     | Covered by the houses      |
| Emma Pea                          | https://emmapea.com/                                             | Bar          | Restaurant site; no programme                                                                                                                              | Site change                |
| HÖR Berlin                        | https://hoer.berlin/                                             | Other        | Shopify merch shop; its "events" are broadcasts                                                                                                            | Scope decision             |
| Bredouille                        | https://bredouille-bar.de/upcomingevents-bredouille              | Bar          | Free-text Squarespace page; nothing after 14 Sep                                                                                                           | Site change                |
| Mena Berlin                       | —                                                                | Club         | No own site; Facebook and RA only                                                                                                                          | Site change / manual entry |
| Atelier Rooftop                   | https://atelierrooftop.de/                                       | Club         | Rental one-pager; no programme                                                                                                                             | Site change / promoter     |
| Coco Boule                        | https://cocoboule.com/                                           | Bar          | One-pager; no dated content                                                                                                                                | Site change                |
| Georgia Bar                       | https://georgiabar.de/                                           | Bar          | Squarespace site; no programme or dates                                                                                                                    | Site change / manual entry |
| YSY                               | https://www.ysyberlin.de/calendar                                | Club         | `/calendar` says to follow Instagram instead                                                                                                               | Site change                |
| Phantom Bar Berlin                | —                                                                | Bar          | No own site; RA only                                                                                                                                       | Site change / manual entry |
| Ziegrastraße 11                   | —                                                                | Club         | No own site; RA only, named only by its address                                                                                                            | Site change / manual entry |
| KINDL                             | https://www.kindl-berlin.com/news                                | Concert Hall | Art centre calendar is tours and openings, not concerts                                                                                                    | Promoter feed              |
| Containerhafen                    | —                                                                | Open Air     | No own site; RA only                                                                                                                                       | Site change / manual entry |
| Golden Flamingo                   | http://goldenflamingo.de/                                        | Open Air     | Restaurant page; "Website befindet sich im Aufbau"                                                                                                         | Site change                |
| FOUND                             | https://foundberlin.com/                                         | Club         | Splash page; address and e-mail only                                                                                                                       | Site change                |
| Beach Neukölln                    | https://www.beach-neukoelln.de/                                  | Open Air     | Rental and public-viewing marketing, not a programme                                                                                                       | Promoter feed              |
| RAW-Gelände                       | https://raw-gelaende.de/                                         | Open Air     | Compound, not a venue; its site lists a selection of the houses' events                                                                                    | Covered by the houses      |
| Genezarethkirche                  | https://www.mlg-neukoelln.de/events                              | Concert Hall | Parish calendar: services, rehearsals, courses                                                                                                             | Promoter feed              |
| Sensorium                         | http://www.sensorium-club.com                                    | Techno Club  | Opened in March 2026 in the former AVA; nights on Instagram                                                                                                | Site change / manual entry |
| Silencio Berlin                   | —                                                                | Club         | Pop-up in the former Watergate until May 2027; Instagram only: `@silencio.berlin`, which Business Discovery cannot read. `@silencioclub` is the Paris club | Site change / manual entry |
| Insomnia                          | http://www.insomnia-berlin.de                                    | Club         | Browser UA gets 200 now; 6 dated parties, JSON-LD; swinger club                                                                                            | Scope decision             |
| Bulbul Berlin                     | https://www.bulbulberlin.de                                      | Club         | Own site links out to RA for the programme                                                                                                                 | Site change / manual entry |
| Bar Neun                          | http://barneun.de                                                | Bar          | Squarespace; 1.1 MB of HTML, no event text                                                                                                                 | Headless browser           |
| Unkompress                        | https://www.unkompress.berlin/                                   | Club         | Squarespace; no event content, only an Instagram feed                                                                                                      | Site change                |
| Neue Nationalgalerie              | https://www.smb.museum/                                          | Concert Hall | SMB calendar is tours and workshops, not concerts                                                                                                          | Promoter feed              |
| Gestrandet a. d. Jannowitzbrücke  | https://strandhaus-berlin.de/gestrandet/events                   | Open Air     | Season over; last event 5 Sep 2026                                                                                                                         | 2027 season / re-check     |
| Fluxbau                           | https://www.fluxfm.de/fluxbau                                    | Club         | Own site lists no dated events; concerts only on DICE and Eventim                                                                                          | Site change / manual entry |
| Sage Club                         | https://www.sage-club.de/                                        | Club         | Closed; the last party was on 28 Dec 2023                                                                                                                  | Not importable (closed)    |
| The Pearl                         | https://thepearl-berlin.de/                                      | Club         | Tribe REST API live, but 0 upcoming events                                                                                                                 | More events                |
| Prince Charles                    | https://princecharlesberlin.com/                                 | Club         | No own listings; links out to Resident Advisor                                                                                                             | Site change / manual entry |
| Artliners Berlin                  | —                                                                | Club         | Domain no longer resolves; site gone                                                                                                                       | New site                   |
| Prachtwerk                        | https://www.prachtwerkberlin.com/                                | Bar          | Programm page embeds Facebook events by script; no dates                                                                                                   | Site change                |
| Arena Berlin                      | https://www.arena.berlin/veranstaltungen/                        | Concert Hall | Tribe calendar now, but trade fairs only                                                                                                                   | Site change / promoter     |
| Frannz Salon                      | https://frannz.eu/                                               | Club         | Not a separate listing; a floor of Frannz nights                                                                                                           | Covered by FRANNZ          |
| Theater am Potsdamer Platz        | —                                                                | Theater      | Live Nation house, no own site; ALIZÉ residency entered by hand                                                                                            | Site change / manual entry |
| Theater des Westens               | https://www.stage-entertainment.de/                              | Theater      | Stage musical house; dates in ticket shop; runs entered by hand                                                                                            | Site change / manual entry |
| RBB Sendesaal                     | https://www.roc-berlin.de/kalender/                              | Concert Hall | Scrapable; deferred pending the classical scope decision                                                                                                   | Scope decision             |
| Zentraler Festplatz               | https://berliner-festplatz.de/                                   | Open Air     | Rental ground; "Events" page is social embeds                                                                                                              | Site change                |
| Fahrradkeller                     | http://www.im-fahrradkeller.de/                                  | Other        | Private house concerts, by invitation only                                                                                                                 | Not importable             |
| Anita Berber                      | —                                                                | Bar          | Private hire only since December 2021                                                                                                                      | Not importable (closed)    |
| Clubliebe                         | —                                                                | Club         | An association, not a venue                                                                                                                                | Not importable (no venue)  |
| Fraktion Nimmersatt               | —                                                                | Bar          | A collective, not a venue                                                                                                                                  | Not importable (no venue)  |
| Funkloch                          | —                                                                | Bar          | `funkloch.berlin` does not resolve; Facebook only                                                                                                          | Site change / manual entry |
| Villa Neukölln                    | http://www.villaneukoelln.de/                                    | Bar          | Contact one-pager; no programme                                                                                                                            | Site change                |
| Ficken 3000                       | https://www.ficken3000.com/                                      | Bar          | Vite app shell; the bundle holds no event data                                                                                                             | Site change                |
| All Club                          | https://allberlin.de/all-club                                    | Club         | Youth club (14–27); Contao event list is empty                                                                                                             | More events / re-check     |
| Böse Buben                        | https://www.boese-buben-berlin.de/events.html                    | Club         | Fetish sex parties only; no music programme                                                                                                                | Not importable             |
| Golgatha                          | https://golgatha-berlin.de/                                      | Open Air     | Beer garden; no programme page; winter break                                                                                                               | Not importable             |
| Guesstimate                       | https://guesstimate.de/                                          | Other        | Music agency and studio, not a venue                                                                                                                       | Not importable             |
| Kumpelnest 3000                   | http://www.kumpelnest3000.com/                                   | Bar          | Static site; last event 2017; news on Facebook                                                                                                             | Site change                |
| Nuke Club                         | http://nukeclub.berlin/                                          | Club         | Lost its venue in 2021; no Berlin site since                                                                                                               | Not importable (closed)    |
| AM Club                           | —                                                                | Club         | Closed; the operator confirmed it on 2026-12-30                                                                                                            | Not importable (closed)    |
| Busche Club                       | —                                                                | Club         | Closed; the operator confirmed it on 2026-12-30                                                                                                            | Not importable (closed)    |
| Per Aspera                        | https://per-aspera.net/                                          | Theater      | Production company, not a venue; last event 2013                                                                                                           | Not importable             |
| PlaceOne                          | https://www.placeone.eu/                                         | Other        | Rooftop rental; public dates are dance-school parties                                                                                                      | Not importable             |
| Plötze                            | https://ploetze.berlin/                                          | Open Air     | WordPress frozen since 2021; programme is stale                                                                                                            | More events / re-check     |
| Roberta Bar                       | http://www.roberta-bar.de/                                       | Bar          | Site offline: hosting provider error page                                                                                                                  | Site change / manual entry |
| Silverwings                       | https://silverwings.de/program.html                              | Club         | Contao list empty; programme only on Facebook                                                                                                              | Site change                |
| solar                             | https://solar-berlin.de/                                         | Bar          | 4 dated on `/events/`, 2 of them DJ nights                                                                                                                 | More events                |
| Taff Club                         | https://www.taff-club.de/                                        | Club         | Relaunched as a bar site; opening hours and rental only                                                                                                    | Site change                |
| Trompete                          | https://www.trompete-berlin.de/                                  | Club         | Squarespace; weekly Thu/Sat hours, no dates                                                                                                                | Site change / manual entry |
| Village Berlin                    | https://wearevillage.org/kalender                                | Other        | Queer community centre; workshops, no music                                                                                                                | Not importable             |
| Zu mir oder zu dir                | https://www.zumiroderzudir.com/                                  | Bar          | Archive.org restore; no programme; the Instagram pass reads it (ADR-048)                                                                                   | Site change / manual entry |
| ://about blank                    | https://aboutblank.li/                                           | Techno Club  | `/next` carries no events in the HTML                                                                                                                      | Site change                |
| Bohnengold                        | https://bohnengold.de/                                           | Bar          | Domain redirects to Facebook                                                                                                                               | Site change                |
| C115                              | https://www.c115.club/                                           | Techno Club  | Mailing-list splash page; no programme                                                                                                                     | Site change                |
| ELSE                              | https://www.else.tv/events-tickets                               | Techno Club  | Own Wix site, but no dated events in the HTML                                                                                                              | Site change                |
| Hamburger Bahnhof                 | https://www.smb.museum/                                          | Open Air     | Museum programme is guided tours, not concerts                                                                                                             | Promoter feed              |
| Lokschuppen                       | https://lokschuppen-berlin.com/                                  | Techno Club  | Readymag, JS-only, and `robots.txt` says `Disallow: /`                                                                                                     | Site change                |
| OXI & OXI Garten                  | https://oxi-club.de/                                             | Techno Club  | Domain redirects to Instagram                                                                                                                              | Site change                |
| RSO                               | https://rso.berlin/                                              | Techno Club  | Domain returns 404; no own site found                                                                                                                      | Site change                |
| SchwuZ                            | https://www.schwuz.de/                                           | Techno Club  | Insolvent; parties as guest at other venues                                                                                                                | New venue                  |
| Sisyfass                          | —                                                                | Bar          | No website; Instagram and RA only                                                                                                                          | Site change                |
| Strandbad Grünau                  | https://strandbadgruenau.de/                                     | Open Air     | `/events/` is rental marketing, not a programme                                                                                                            | Promoter feed              |
| Straßenbräu Ausschank 2           | https://strassenbraeu.de/collections/upcoming-events             | Bar          | Shopify shop answers the importer 429 (curl 200); Elfsight calendar stale since 2026-08-31; Instagram pass reads it                                        |
| Straßenbräu Taproom               | https://strassenbraeu.de/collections/upcoming-events             | Bar          | Same shop as Ausschank 2 (429); its nights arrive through Ausschank 2's Instagram pass                                                                     |
| Zuckerzauber                      | https://zuckerzauber.info/                                       | Bar          | Domain redirects to Facebook                                                                                                                               | Site change                |
| Sameheads                         | http://www.sameheads.com                                         | Bar          | Headless WordPress; label and art pages, no programme                                                                                                      | Site change / manual entry |
| 90mil                             | —                                                                | Open Air     | Farewell festival in May 2026; site demolished                                                                                                             | Not importable (closed)    |
| Taborkirche                       | https://www.taborkirche.de                                       | Concert Hall | Our URL is a Leipzig parish; no Berlin site found                                                                                                          | New site                   |
| West Germany                      | —                                                                | Club         | No own site; RA only                                                                                                                                       | Site change / manual entry |
| Torte Bar                         | https://www.torte-bar.de/                                        | Bar          | No programme on its site; the Instagram pass reads it (ADR-048)                                                                                            | Site change / manual entry |
| August Fengler                    | https://www.augustfengler.de/                                    | Bar          | Jimdo; the monthly DJ programme is a flyer image only; the Instagram pass reads it (ADR-048)                                                               | Site change / manual entry |
| Ipse                              | —                                                                | Open Air     | Back as IPSE.UFER; no own site, RA only                                                                                                                    | Site change / manual entry |
| Musikbrauerei                     | https://musikbrauerei.com/events/                                | Concert Hall | Hand-edited Kadence page; 17 past entries, 1 upcoming                                                                                                      | More events / re-check     |
| P61 Gallery                       | https://www.p61gallery.com/programm                              | Other        | Digital-art museum; programme is exhibitions                                                                                                               | Scope decision             |
| Chausseestrasse 131               | https://www.chausseestrasse131.com/                              | Club         | Wix; "WEBSITE UNDER CONSTRUCTION"                                                                                                                          | Site change                |
| SaltyAcid Space                   | http://saltyacid.space/                                          | Open Air     | `/program` exists now, but is an empty shell                                                                                                               | Site change                |
| Lauschangriff                     | —                                                                | Bar          | No own site; Facebook and RA only                                                                                                                          | Site change / manual entry |
| Studiodb                          | —                                                                | Other        | No own site; Instagram and RA only                                                                                                                         | Site change / manual entry |
| Badenscher Hof Jazzclub           | https://www.badenscher-hof.de/                                   | Club         | Duda one-pager; programme only as monthly PNG images                                                                                                       | Site change                |
| Mokum                             | —                                                                | Bar          | No own site; Facebook only                                                                                                                                 | Site change                |
| Komplex Berlin                    | https://komplex.berlin/                                          | Other        | Adobe Portfolio rental site; no programme                                                                                                                  | Site change / manual entry |
| Zielona Góra                      | —                                                                | Bar          | radar only; anniversary nights, no running programme                                                                                                       | More events                |
| ciao ciao Bar                     | —                                                                | Bar          | No own site; Instagram and RA only                                                                                                                         | Site change / manual entry |
| JIWAR                             | —                                                                | Other        | No own site; Instagram only                                                                                                                                | Site change / manual entry |
| Ashawo Cafe                       | —                                                                | Other        | No own site; events on Eventbrite                                                                                                                          | Site change / manual entry |
| GöRE Comedy                       | https://www.eventbrite.com/cc/gore-shows-4785723/                | Comedy Club  | Eventbrite only; its terms likely forbid scraping                                                                                                          | Eventbrite API token       |
| SaliGari Bar                      | —                                                                | Bar          | No own site; Facebook only; mostly comedy nights                                                                                                           | Site change / manual entry |
| Tipsy Bear                        | https://www.tipsybearberlin.com/events                           | Bar          | One highlight; the list is a SociableKit Eventbrite embed                                                                                                  | Eventbrite API token       |
| The Floating Lounge               | https://www.shipotel.com/floatinglounge                          | Other        | Venue row only: hire page; comedy on Eventbrite; Instagram pass reads Laughing Spree                                                                       | Eventbrite API token       |
| Tati goes Underground             | https://tatigoesunderground.de/                                  | Comedy Club  | WordPress `event` posts end on 2026-12-01; dates in an Eventim shop                                                                                        | Site change / manual entry |
| Oblomov                           | https://eastwestcomedy.com/                                      | Bar          | No own site; East-West Comedy lists a SociableKit Eventbrite embed                                                                                         | Eventbrite API token       |
| SOLID                             | https://solid.stadtlandladen.org/events                          | Bar          | Wix Events; talks, films and food nights, no music                                                                                                         | Scope decision             |
| Zemin                             | https://www.zeminberlin.de/                                      | Other        | Art space; JSON-LD has five events, last on 2026-09-11                                                                                                     | More events                |
| Baketown                          | https://baketown.berlin/                                         | Other        | No programme page; concerts announced on Instagram                                                                                                         | Site change / manual entry |
| Berndhain                         | https://berndhain.com/                                           | Bar          | No programme page; concerts announced on Instagram                                                                                                         | Site change / manual entry |
| Alte Feuerwache THF               | https://alte-feuerwache-thf.de/calendar                          | Other        | Clean Next.js list; the last date is 2026-10-16                                                                                                            | Next season                |
| Ballhaus Berlin                   | https://ballhaus-berlin.de/de/termine/                           | Club         | Importer built, not seeded; `robots.txt` answers 500                                                                                                       | Site change                |
| Kunstfabrik Schlot                | https://kunstfabrik-schlot.de/programm/                          | Club         | `robots.txt` disallows every path; ~66 dated, mostly jazz                                                                                                  | Site change                |
| Kunstquartier Bethanien           | https://kunstquartier-bethanien.de/vorschau                      | Other        | Art centre; the preview page holds one performance                                                                                                         | Scope decision             |
| Begine                            | https://www.begine.de/programm/aktueller-monat.html              | Other        | Women's centre; groups and courses, a few parties                                                                                                          | Scope decision             |
| Blackmore's – Berlins Musikzimmer | https://www.blackmores-musikzimmer.de/de/programm                | Concert Hall | Scrapable Contao list, but classical recitals                                                                                                              | Scope decision             |
| Sama32                            | https://radar.squat.net/en/node/1614                             | Bar          | radar group; nights for association members only                                                                                                           | Scope decision             |
| Revier Südost                     | https://www.reviersuedost.de/programm                            | Open Air     | Wix Events; 2 upcoming, the open-air season is over                                                                                                        | Next season                |
| Block1                            | https://block1berlin.com/                                        | Other        | SPA; events hard-coded in the bundle, last 2026-10-15                                                                                                      | More events / re-check     |
| Salon Wellenmaschine              | https://www.diewellenmaschine.com/                               | Other        | Event-agency site; a music series, no dated programme                                                                                                      | Site change                |
| diskoBabel                        | https://diskobabel.de/                                           | Club         | Association site; lists its collectives, no programme                                                                                                      | Site change / manual entry |
| Mom's Limousine Service           | —                                                                | Bar          | No own site; Instagram and RA only                                                                                                                         | Site change / manual entry |
| M01                               | —                                                                | Techno Club  | No own site; RA only                                                                                                                                       | Site change / manual entry |
| Loft 6                            | —                                                                | Other        | No own site; RA only                                                                                                                                       | Site change / manual entry |
| 60 Hz                             | —                                                                | Bar          | No own site; `60hz.berlin` does not resolve                                                                                                                | Site change / manual entry |
| Kiezkapelle                       | https://www.kiezkapelle.de/programm/                             | Other        | Venue row only: about 2 Instagram posts a year, few music                                                                                                  | A regular programme        |
| Promenaden Eck                    | https://promenaden-eck-berlin.de/                                | Bar          | Supabase backend behind a key; ADR-007 refuses it                                                                                                          | Site change / manual entry |
| Moda                              | https://moda.gmbh/                                               | Bar          | No programme page; events announced on Instagram                                                                                                           | Site change / manual entry |
| Valentin Stüberl                  | https://lagari-berlin.de/                                        | Bar          | Events page lists one undated weekly show; Instagram only                                                                                                  | Site change / manual entry |
| Mysliwska                         | —                                                                | Bar          | Venue row only: few Instagram posts, comedy on Eventbrite                                                                                                  | Site change / manual entry |
| Göttin der Weisheit               | https://goettinderweisheit.com/                                  | Bar          | Shopify site with reservations only; events on Instagram                                                                                                   | Site change / manual entry |
| Kollektiv Bar Kleinod             | —                                                                | Bar          | No own site; monthly programme on Instagram                                                                                                                | Site change / manual entry |
| Nikolaisaal Potsdam               | https://www.nikolaisaal.de/programm/gesamtprogramm.html          | Concert Hall | Mostly classical; robots `/*.html?` hides every later month                                                                                                | Scope decision             |
| Club Charlotte                    | https://www.kabarett-potsdam.de/clubcharlotte                    | Club         | Potsdam; Obelisk's 2nd stage; nights on Instagram, read by ADR-048                                                                                         | Site change / manual entry |
| Jatz Bar                          | https://www.jatz-bar.de/events                                   | Bar          | Wix; the events page is one poster image; nights on Instagram, read by ADR-048                                                                             |
| Kitty Cheng Bar                   | http://kittycheng.de/                                            | Bar          | WordPress site frozen since about 2021, no programme; nights on Instagram, read by ADR-048                                                                 |
| Dorf                              | —                                                                | Bar          | No own site; formerly Zum Böhmischen Dorf; nights on Instagram, read by ADR-048                                                                            | Site change / manual entry |
| Pik As                            | —                                                                | Bar          | No own site (`pikas.dzlm.de` in directories is a maths teaching site); few dated nights, on Instagram, read by ADR-048                                     | Site change / manual entry |
| Tante Lisbeth                     | https://www.pyonen.de/tantelisbeth/                              | Bar          | No programme page; a few DJ nights a year, on Instagram, read by ADR-048                                                                                   | Site change / manual entry |
| Zur Fetten Ecke                   | https://www.pyonen.de/zur-fetten-ecke/                           | Bar          | No programme page, its site points to Facebook; rare nights on Instagram, read by ADR-048                                                                  | Site change / manual entry |
| Archiv Potsdam                    | https://archiv-potsdam.de/event-kalendar/                        | Club         | 3 events; robots blocks `/wp-json/`                                                                                                                        | More events                |
| Rechenzentrum Potsdam             | https://rz-potsdam.de/termine/                                   | Other        | 82 dates, nearly all courses and exhibitions                                                                                                               | More events                |
| KuZe Potsdam                      | https://www.kuze-potsdam.de/                                     | Other        | Jimdo; no programme page                                                                                                                                   | Site change                |
| Nil StudentInnenkeller            | https://nilklub.net/                                             | Club         | Potsdam; no programme page; nights on Instagram, read by ADR-048                                                                                           | Site change / manual entry |
| Pub à la Pub                      | —                                                                | Bar          | Potsdam; no own site; nights on Instagram, read by ADR-048                                                                                                 | Site change / manual entry |
| Metropolis Halle                  | https://www.filmpark-babelsberg.de/events/metropolis-halle/      | Arena        | Filmpark Babelsberg; rentals and attractions only                                                                                                          | More events                |
| Kulturhaus J. R. Becher           | http://www.fv-kulturhaus-jrbecher.de/veranstaltungen/index.php   | Other        | Falkensee; about 2 stage events a quarter; Neuenhagen's CMS                                                                                                | More events                |
| Volkshaus Dallgow                 | —                                                                | Other        | Dallgow-Döberitz; no own site, ticket portals only                                                                                                         | Site change / manual entry |
| Alte Feuerwache Eichwalde         | https://www.eichwalde.de/freizeit_und_tourismus/alte-feuerwache/ | Other        | No own programme page                                                                                                                                      | Site change / manual entry |
| Kulturhaus Rüdersdorf             | https://www.ruedersdorf.de/                                      | Other        | Closed for refurbishment until late 2030                                                                                                                   | Reopening                  |
| DOSTO Bernau                      | https://www.jugendtreff-dosto.de/                                | Other        | Youth centre; no published programme                                                                                                                       | Site change                |
| Little Stage Bar                  | https://littlestageclubneukoelln.wordpress.com/                  | Bar          | WordPress.com posts; none since a 2026-09-26 gig                                                                                                           | More events / re-check     |
| Galli Theater                     | https://www.galli-theater.de/                                    | Theater      | `robots.txt` disallows every path; children's theatre                                                                                                      | Site change                |
| Ankerklause                       | https://www.ankerklause.de/news.php                              | Bar          | News posts in prose; one DJ night a month                                                                                                                  | Site change / manual entry |

## Reading RA in the operator's Chrome

[Blocked](#-blocked--deferred) says why Resident Advisor is not a source. No script reads RA. This section gives the one
case in which an agent may read an RA page: by hand, in the operator's Chrome. The operator decided it on 2026-12-28
(#7562).

**When.** Only in an interactive session, with the operator present and `claude-in-chrome` connected. Never in an
`/afk` run, a cron or `/loop` run, a cloud task or a GitHub workflow. Never in a subagent that runs while the operator
is away.
Then nobody is at the browser, and that is the automated access that RA's terms forbid.

**What.** One view of a named RA page, to check a fact. The page is an event, a club or an artist page. The fact is
the date, the time, the line-up, the status, or an artist's own links.

1. Open the page with `navigate`.
2. Wait about 3 seconds. RA routes on the client, and an early read returns the previous page.
3. Read the page once.
4. Close the tab.

What the page shows is a lead for a hand fix or a check. It is never rows to import.

**Limits.** No loop over pages. No search and no crawl of a listing. No GraphQL and no script. At most 10 RA pages
for each task. For more than 10, ask the operator.

**Report.** The task's report names every RA page that the agent read.

**The operator's word in advance.** This section is that word. A prompt does not ask again for a read inside this
rule.

## 📣 Promoters

A promoter is a different kind of source from a venue. It lists events at many houses and has no house of its own.
[ADR-043](adr/ADR-043_ONE_MAIN_SOURCE_PER_VENUE_AND_ENRICHMENT_SOURCES.md) gives a promoter two roles.

**At a venue with its own importer, a promoter is an enrichment source.** It fills empty fields, such as the support
act or the set times, on events that the venue's page lists. It never adds an event. An event matches on venue, date
and a start time within one hour. Most promoter shows are at such venues: about 30 of Puschen's 35.

**At a venue with no own publication, a promoter can be the main source**, with permission. One thin source per venue
keeps only that venue's shows and has its own `sourceId` prefix (#2557). Zig Zag and the Velomax halls use the same
pattern.

The importer has both roles, `MAIN` and `ENRICHMENT` (#2593). A promoter still needs a licence review and its permission
before it runs (ADR-043 rule 6). Puschen is the first (#3002). The rows below stay here until their source runs.

**Tag der Clubkultur** runs only once a year. The Clubcommission festival week in October 2026 listed 130 events at
about 80 places. About half of these places are already imported. Many events are panels, workshops, exhibitions or
screenings, which are out of scope. Use the programme to find new venues.

**Lachkater** runs stand-up shows at three Berlin places. The Saturday mixed show is at Tiffany Club, which is
imported. The Tuesday show is at Al Hamra in Prenzlauer Berg, which has no row yet. The open-air show at Luftschloss
Tempelhofer Feld ended its season on 2026-09-30. The site is a React SPA. Its show dates are hard-coded in the
JavaScript bundle, and tickets sell through Universe.

**Säälchen** rents its room to touring promoters, and the Holzmarkt calendar does not list those shows. On 2026-12-07,
Eventim sold 11 Säälchen shows and the importer stored 4 of them. Trinity Music promotes 6 of the 7 missing shows, and
its page `/locations/saeaelchen` lists all 6. TingelTangel promotes the seventh. A Greyzone Concerts show at Säälchen is
cancelled. Säälchen has its own importer, so ADR-043 makes Trinity Music an enrichment source there. It adds no event,
and these shows stay missing (#5908, #6138).

**Radio stations are promoters too** (#354). A station lists the shows it presents, at many venues. All stations were
read on 2026-12-18. Every Berlin venue that they named is imported, so a station can only fill empty fields. The rows
below say what each one adds:

- **Star FM** is the only station that adds facts. Its JSON feed `/api/events` lists door time, price and ticket link.
  On 2026-12-18 it had 55 Berlin concerts. 50 matched our events, and Star FM had a price for 23 of them that we lack.
  It also had the door time for 12 of them. Its imprint is the standard boilerplate, so the licence is `UNCLEAR`. Its importer is #6933.
- **radioeins, Fritz, rbb 88.8 and radio3** run on one rbb site. Their pages give date, start time, venue and an rbb
  text. The only field they can fill is the description. The rbb imprint needs written permission for any
  reproduction. radio3 lists mostly classical concerts, which are deferred.
- **FluxFM** has no calendar. Its concert pages are guest-list competitions, about 20 at a time.
- **Refuge Worldwide** lists only its own parties and workshops. **Radio Bob, 104.6 RTL and JAM FM** publish no Berlin
  listing. None of them has a row.

| Name                   | URL                                            | Blocker                                                                                                                                   | Unblocked by       |
| ---------------------- | ---------------------------------------------- | ----------------------------------------------------------------------------------------------------------------------------------------- | ------------------ |
| Loft                   | https://loft.de/                               | Cross-venue (see note)                                                                                                                    | Enrichment sources |
| Greyzone Tickets       | https://www.greyzone-tickets.de/               | Contact info only; ticket service, not a listing                                                                                          | —                  |
| Greyzone Concerts      | https://www.greyzone-concerts.de/              | Cross-venue; 91 shows at 24 venues, venue per row                                                                                         | Enrichment sources |
| TingelTangel           | https://tingeltangel.berlin/                   | Cross-venue, cross-city; venue only in free text                                                                                          | Enrichment sources |
| Landstreicher Booking  | https://landstreicher-booking.de/              | Cross-venue (see note)                                                                                                                    | Enrichment sources |
| Landstreicher Konzerte | https://landstreicher-konzerte.de/             | Cross-venue, cross-city; a date page has doors, start, price, sold-out and the tour's other dates in plain HTML; also has `/venue/` pages | Enrichment sources |
| Puschen                | https://puschen.net/berlin/                    | Cross-venue (see note)                                                                                                                    | Enrichment sources |
| Trinity Music          | https://trinitymusic.de/                       | Cross-venue (see note)                                                                                                                    | Enrichment sources |
| Sofar Sounds           | https://www.sofarsounds.com/cities/berlin      | Secret venues; only the district is published                                                                                             | Not importable     |
| Tag der Clubkultur     | https://tagderclubkultur.berlin/programm/      | Cross-venue; one festival week a year (see note)                                                                                          | Not importable     |
| Jazz am Helmholtzplatz | http://www.jazzamhelmholtzplatz.com/           | Cross-venue; venue only in free text                                                                                                      | Enrichment sources |
| Tränenpalast           | https://traenenpalast.tickettoaster.de/tickets | Talk-show agency; all dates at other venues                                                                                               | Not importable     |
| Lachkater              | https://www.lachkater.com/                     | Cross-venue; dates only in the SPA's JS bundle                                                                                            | Enrichment sources |
| Star FM                | https://www.starfm.de/events                   | Cross-venue; JSON feed with price, door time and ticket link                                                                              | Enrichment sources |
| radioeins              | https://www.radioeins.de/musik/konzerte/       | Cross-venue; adds only an rbb text, which needs written permission                                                                        | Not importable     |
| Fritz                  | https://www.fritz.de/events/                   | Cross-venue; adds only an rbb text, which needs written permission                                                                        | Not importable     |
| rbb 88.8               | https://www.rbb888.de/veranstaltungen/         | Cross-venue; adds only an rbb text, which needs written permission                                                                        | Not importable     |
| radio3                 | https://www.radiodrei.de/events/               | Cross-venue; mostly classical; adds only an rbb text                                                                                      | Not importable     |
| FluxFM                 | https://www.fluxfm.de/musik                    | No calendar; guest-list competitions only                                                                                                 | Not importable     |

## ❓ Not analyzed yet

New candidates land here first. Check for a server-rendered programme, then move the row into
[Ready](#-ready-to-implement) or [Blocked](#-blocked--deferred). A row belongs here only until someone opens it — the
URL is recorded, nothing more. A venue's type is a first guess. Correct it against the venue's own site when the row
is opened.

**Found via** names where the venue came up. That is a promoter site from the promoter sweep of 2026-10-04 (see the
list below), or the club guide clubguideberlin.de, read on 2026-12-30. A URL comes from a web search. Nobody opened it
yet. A dash means that the search found no site of the venue's own.

| Name               | URL | Type | Found via                      |
| ------------------ | --- | ---- | ------------------------------ |
| K19                | —   | Club | Patchanka Booking              |
| Paradox Music Hall | —   | Club | Diffus, Landstreicher Konzerte |
| Trixxter           | —   | Bar  | Metal Hammer                   |
| Wowsville          | —   | Bar  | Crunch Tapes                   |

Check these points when a row is opened:

- Two venues from the club guide clubguideberlin.de have no row. **c-base** is a hackerspace, and most of its events are talks and
  meetups. **Lovelite** lists its dates only on ticket aggregators.
- **Trixxter** is the former Trickster under a new spelling. Old listings show Trickster as closed. Trixxter has
  shows on 2026-11-05 and 2026-11-26 (Rolling Stone, Musikexpress), so it is open. One Metal Hammer event spells it
  "Trixxxstar".
- **Paradox Music Hall** is at Ganghoferstraße 10 in Neukölln (berlin.de). Diffus lists yola there on 2026-10-16,
  moved up from the Prachtwerk. Landstreicher Konzerte has a venue page for it. The search found no site of its own.
- **Zita Café & Weingarten** (<https://zita-cafe.de/>) has the same address as Zita Club & Bar, which is imported.
  Channel Music lists both. The café has no row.

Three venues the sweep found are deliberately left out. **Narva Lounge** is the lounge room of Matrix Club Berlin, and the
Matrix importer covers it. **arkaoda** closed (see above). Crunch Tapes still lists shows there, but the listing is
stale. **Die Spirale**, a youth and culture centre in Wilmersdorf, is out of scope. Its own domain is dead, and its
concerts appear only in promoter and aggregator listings.

Where candidates come from, and what is deliberately left out:

- **Resident Advisor** (<https://de.ra.co/events/de/berlin>). One eight-week window carried 1142 events at 201
  distinct venues, **66 of them new to this document**. RA's busiest Berlin room, Minimal Bar with 58 events, is
  [imported](#-imported) from its own site. That sweep read
  RA's `eventListings` GraphQL query by script, and RA's terms forbid that. A later sweep reads RA by hand, in a
  browser.
- **The promoter listings** — Loft, Puschen, Landstreicher Booking and Trinity Music. They add venues RA does not
  surface, and they are seated or open-air houses rather than clubs. Chasing down the Gärten der Welt URL surfaced
  **Landstreicher Konzerte**, a separate outfit from Landstreicher Booking, now filed under
  [Promoters](#-promoters) on the same per-event-venue limitation.
- **tipBerlin** (<https://www.tip-berlin.de/ausgehen/konzerteclubs/>), the city magazine's calendar. It is a
  WordPress site, and `/wp-json/wp/v2/event` returns every event with a `location-<slug>` class. Cloudflare Turnstile
  answers curl with 403, so the sweep ran in a browser. It held 6209 events at 363 locations with a music category.
  Classical halls and churches were left out, and so was Potsdam. The ABC fare zone sweep below covers Potsdam.
  tipBerlin itself is not a source, because its texts are editorial.
- **The ABC fare zone** (#6468), on 2026-12-13. The VBB list of stops gives each town its fare zone. Berlin zone C
  has the code `B-C` (<https://www.vbb.de/fileadmin/user_upload/VBB/Dokumente/Tickets-Abonnements/vbb-tarif-alle-zielorte.pdf>).
  Eventim's list of 57 Potsdam venues was read in a browser, because Eventim refuses curl. The sweep gave 20 Ready rows
  and 12 Blocked rows. The churches, the Brandenburgische Philharmonie and the Sanssouci palaces are classical, so they
  were left out. Schinkelhalle is a rental hall, and Thalia shows only films. Krongut Bornstedt holds markets, the
  Biosphäre is an attraction, and Stadion Luftschiffhafen is sport. These were left out too. The sweep found no website
  for BLAUHAUS, Freie Kammerspiele Babelsberg, Waldschloss, Parkbühne im BUGA-Park, Variete Walhalla and Caligari-Halle.
  A second pass on 2026-12-18 searched Hohen Neuendorf, Velten, Glienicke, Panketal, Wandlitz, Werder (Havel),
  Blankenfelde-Mahlow, Rangsdorf, Zeuthen, Schönefeld, Teltow, Strausberg and Erkner. Only the Scala Kulturpalast in Werder
  publishes a programme of its own. The other halls sell through ticket portals only.
- **XCEED** (<https://xceed.me/de/berlin/events>), a nightlife ticket marketplace. Its open API
  `event-b2c.xceed.me/v2/events?cities[0]=berlin` held 31 events at 11 venues on 2026-09-30. Every venue with a
  programme was already recorded, so XCEED added nothing.
- **Stressfaktor** (<https://stressfaktor.squat.net/termine>), the calendar of Berlin's left subculture. It shows
  the events of radar.squat.net, and an Anubis proof-of-work wall protects its HTML. Do not scrape it. The radar JSON
  API `radar.squat.net/api/1.2/search/events.json` is outside the wall, and radar invites reuse. The `music-concert`
  and `party` categories held 220 Berlin events at about 50 locations. 159 of them came from the venue's own radar
  group, and those groups gave the eight new rows. KØPI, Abstand and Drugstore import through the radar reader
  (#2166). The other 61 came only through the Stressfaktor group, at one-off locations. Schokoladen, Loge, Supamolly, SO36, Clash, Neue Zukunft, ausland and ://about blank were already
  recorded.
- **Tag der Clubkultur** (<https://tagderclubkultur.berlin/programm/>), the Clubcommission festival week. The 2026
  programme on 2026-10-01 held 130 events at about 80 places. It gave one imported venue and twelve Blocked rows.
  These places were left out as out of scope: two cinemas, a museum and a youth dance theatre. Also two galleries, a
  healing space, a hammam, a radio station and a headphone shop. A comedy club was also left out, but comedy is in
  scope (`docs/EVENT_SCOPE.md` §5). See #352. Two more places have no fixed address, and no search identified one
  more.
- **theclubmap.com** (<https://www.theclubmap.com/music-style/>), a club guide for Berlin and eight other cities. It is a
  WordPress site with an EventON calendar. On 2026-10-04, `/wp-json/wp/v2/event_location` held 632 locations and
  `/wp-json/wp/v2/ajde_events` held 183 events. The sweep opened every Berlin location with two or more events and no
  row here. It also opened the venues on the guide's techno district pages. That gave four Ready rows and eight Blocked
  rows. Valley and the Baergarten are part of Revier Südost, and Napoleon Komplex is the Komplex Berlin row. Two
  museums were left out, Dark Matter and Hamburger Bahnhof. Dark Matter now has a row under Imported. Two rental spaces were also left out, Freischwimmer and Villa K. So
  were two event grounds, Teufelsberg and Malzfabrik. The sweep also left out Frachtkante at Tegel airport, which now has
  a row under Imported. The guide's black-music page names Auster Club, Cheshire Cat, St. Georg, Bohannon and
  Hangar 49. That page dates from January 2024, and no event in the calendar names those places. They were not checked.
- **The promoter websites** in `docs/promoters/REVIEWED.tsv`. On 2026-10-04, 132 rows had a website, and 127 distinct
  sites were fetched once each, plus one events page. Four rows have only an Instagram or Facebook page, and those
  were not opened. Most Berlin venues on these pages are already recorded. The sweep gave the eleven rows above. Many
  sites render their dates in JavaScript or give only a city, so they named no venue. These places were left out as
  out of scope: a cinema (Kino International) and the classical halls (Philharmonie, Kammermusiksaal, UdK
  Konzertsaal). The UdK Konzertsaal has a venue row without a source, for a guest night that is entered by hand. Also a hotel, two radio studios and the event grounds at the Olympiapark. Some Philharmonie guest nights are not classical. Its calendar sends a bot challenge, and its data endpoint needs a search key from the page script. A media
  calendar with one event was not enough for a row: OGH. The sweep also named two venues
  for young audiences, FEZ and Theater an der Parkaue. They are in scope (`docs/EVENT_SCOPE.md` §3.5), and
  #5077 and #5078 import them.
  Milchsalon's "Audimax" date is one children's show, which is not enough for a row.

**Excluded on purpose, so a later sweep does not re-litigate them.** An RA venue with a single event in the window,
unless a promoter listed it too. A one-off booking is not evidence of a programme, and the
[Sisyphos rule](#-blocked--deferred) applies. Also every `TBA …` pseudo-venue — about 60 events at secret locations,
Telegram-only addresses and boat terminals. Also bare addresses and landmarks used as festival grounds:
`Straße des 17. Juni`, `Brandenburger Tor`, `Tempelhof Airport`. Also hotels and hostels. Also venues outside the VBB Berlin ABC fare zone that RA files under Berlin, such as Völklingen
Ironworks in Saarland. A venue in
zone C, such as Waschhaus in Potsdam, is in scope ([EVENT_SCOPE.md §1](EVENT_SCOPE.md#1-the-rule)).

Two source lists were worked through completely and are no longer reproduced here:

- The 48 venues of the **Trinity Music location directory** (<https://trinitymusic.de/locations>). 17 were already
  imported, and the other 31 are filed above. The venue-level rows carry this list now. The **Trinity Music** promoter
  source itself is deferred (see [Promoters](#-promoters)), and a venue site usually yields richer data than a
  promoter listing anyway.
- The **techno-club cluster** — 26 clubs and bars, of which 13 turned out to be scrapable. The other 13 publish only
  through Instagram, Facebook or Resident Advisor. RA is not a source (see [Blocked](#-blocked--deferred)), so those 13
  wait for a site of their own or for manual entry. RA names three [Blocked](#-blocked--deferred) venues whose blocker
  is precisely "no own site": ://about blank, OXI and RSO. ELSE has a site now, with no dated events in it. Beside them it carries 66 venues that
  this document does not record at all.

---

## TODO

New-importer tasks are the [Ready](#-ready-to-implement) rows.
