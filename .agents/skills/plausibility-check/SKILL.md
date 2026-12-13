---
name: plausibility-check
description: "The next days' events on the public site against the venues' pages; `agent-plausibility.yml` runs it nightly"
---

# Plausibility Check

Read the events the public site publishes for the next days and the events it imported last, check each row for what cannot be right, compare a sample
against the venue's own page, and write a report. **Read-only, outside-in, and it files nothing**: the API is the input, the venue's page is the reference,
the report is the deliverable, and a person decides what becomes an issue. The sibling of [`/data-quality-audit`](../data-quality-audit/SKILL.md), which
reads the database from inside.

## Important

- **Two halves; the cheap one runs first.** Step 3 needs only the rows the API returns. Step 4 fetches venue pages, is rationed, and is pointed at what
  Step 3 flagged.
- **Step 4 scrapes venue websites.** ADR-007's politeness rules apply: the importer's User-Agent
  `Mozilla/5.0 (compatible; EventJunkie/1.0; +https://github.com/enorm-labs/event-junkie)`, one request per event, one second between requests to a host,
  no retries, a sample cap, and the host's `robots.txt` read before its first page (#4695). Fetch only a `sourceUrl` the site publishes; never crawl from it.
- **A finding that matches [`ACCEPTED_LIMITATIONS.md`](../../../docs/data-quality/ACCEPTED_LIMITATIONS.md) is KNOWN, not NEW.** The table is keyed by source slug
  and aspect (`LimitedAspect` in `AcceptedLimitation.kt`, the same names Step 3 uses); the API shows the venue, so match by venue name and say so when a venue
  has more than one source. Open importer defects are the second register: `gh issue list --label importer --search '<venue>'`.
- **Never write** — not the database, the tracker or the tree. Issue drafts go in the report in the 🔍 Importer / data defect form's shape.
- **A site that cannot be reached is a finding, not an empty report.** If `/api/meta` does not answer, say so and stop.
- `git --no-pager`, `gh` non-interactive.

## Arguments

```text
/plausibility-check [origin] [--days N] [--sample N] [--unattended]
```

- **`origin`** — scheme included; defaults to `$SITE_URL`, then `https://event-junkie.de`. Staging needs the WireGuard tunnel (`docs/ops/CLUSTER_ACCESS.md`).
- **`--days N`** — the window from today in `Europe/Berlin` (default `2`). A runner's clock is UTC: always `TZ=Europe/Berlin date +%F`.
- **`--sample N`** — source pages Step 4 may fetch (default `20`); the cost ceiling on the venues' side.
- **`--unattended`** — the runner mode; see below.

## Step 1 — Establish the origin and the window

```sh
ORIGIN="${1:-${SITE_URL:-https://event-junkie.de}}"
curl -fsS --max-time 20 "$ORIGIN/api/meta"                      # version and commit; a failure here ends the run
FROM="$(TZ=Europe/Berlin date +%F)"
TO="$(TZ=Europe/Berlin date -d "+$((DAYS-1)) day" +%F)"           # GNU date; on macOS: date -v+1d +%F
```

Record the version: a finding is reproducible only against the build that produced it.

## Step 2 — Pull the window

**Every list endpoint pages, `/api/venues` included, and every one is read over all of `totalPages`.** A page defaults to twenty rows and caps at 100, so
page 0 of `/api/venues` holds 100 of some 330 venues. A venue past the first page then looks absent. One loop serves every listing:

```sh
paged() {   # paged <path?query> <out.json>: every page of a listing, as one JSON array
  local page=0 pages=1
  : > "$2.jsonl"
  while [ "$page" -lt "$pages" ]; do
    curl -fsS "$ORIGIN$1&size=100&page=$page" > "$2.page" || return 1
    pages=$(jq .totalPages "$2.page")
    jq -c '.content[]' "$2.page" >> "$2.jsonl"
    page=$((page + 1))
  done
  jq -s . "$2.jsonl" > "$2"
  [ "$(jq length "$2")" -eq "$(jq .totalElements "$2.page")" ] || echo "short read: $1" >&2
}
paged "/api/events?from=$FROM&to=$TO" temp/pc-window.json    # the window
paged "/api/events?" temp/pc-default.json                     # the default listing, no dates
paged "/api/venues?" temp/pc-venues.json                      # every open venue
```

Then `GET /api/events/{slug}` per window row for `sourceUrl`, `ticketUrl`, `description`, `lineup`, `imageWithheld` and `descriptionWithheld`. Our own
API; sequential is throttling enough. From the default listing keep the rows dated before `$FROM` — the site's _Running since_ rows, which the last Step 3
check tests.

Report the shape first: rows in the window, rows per venue, and the venues in `temp/pc-venues.json` with none. **A venue that always has events and has none
tonight is itself a finding** — a source that failed silently looks exactly like a quiet night.

**A source with no upcoming rows at all is decided per source, never by a name match.** The venue slug is the name of the seed file that lists the source:

```sh
slug=$(basename "$(grep -l '"sourceType": "<SOURCE>"' http/importer/seed/venues/*.json)" .json)
jq -e --arg s "$slug" 'any(.[]; .slug == $s)' temp/pc-venues.json     # the slug is served
curl -fsS "$ORIGIN/api/events?venue=$slug&size=1" | jq .totalElements  # 0 is the only proof of zero rows
```

An unknown slug also answers `totalElements` 0. So a slug that is not in `temp/pc-venues.json` is "not served", never "zero rows".

### The second window — the new imports

Problem reports come from the events imported in the last day, and those are dated anywhere up to months ahead. So Step 2 also reads the newest imports,
newest first, up to 200 rows. `createdAt` is on the sort allowlist (`EventSearchRepository.kt`). The response has no `createdAt` field, but ids only grow,
so the id range is the window.

```sh
: > temp/pc-new.jsonl
for page in 0 1; do                                                   # 2 pages of 100: the cap, not every page
  curl -fsS "$ORIGIN/api/events?sort=createdAt,desc&from=$FROM&size=100&page=$page" | jq -c '.content[]' >> temp/pc-new.jsonl
done
jq -s . temp/pc-new.jsonl > temp/pc-new.json
```

**Leave out what the previous report checked.** Read the last comment on this month's rolling issue with an unauthenticated `curl` of the public API, and
take its `Newest id checked`:

```sh
MONTH="$(date -u +%Y-%m)"
ISSUE=$(curl -fsS 'https://api.github.com/repos/enorm-labs/event-junkie/issues?state=open&labels=area:agents&per_page=100' |
  jq -r --arg t "Plausibility check — nightly reports — $MONTH" '.[] | select(.title == $t) | .number')
LAST_ID=$(curl -fsS "https://api.github.com/repos/enorm-labs/event-junkie/issues/$ISSUE/comments?per_page=100" |
  jq -r 'last.body // ""' | grep -oE 'Newest id checked[^0-9]*[0-9]+' | grep -oE '[0-9]+$')
jq --argjson last "${LAST_ID:-0}" 'map(select(.id > $last))' temp/pc-new.json > temp/pc-new-unseen.json
```

When any step of that fails — no issue yet on the first of the month, a rate limit, no `Newest id checked` line — `LAST_ID` stays empty and all 200 rows
are checked. Say which case it was. Then `GET /api/events/{slug}` per row that is not already in the date window, and save the detail rows as one array in
`temp/pc-new-details.json`. **A row in both windows is checked once**, and its findings are reported under the date window.

The report prints `Newest id checked` and `Oldest id checked`: the highest and the lowest id of `temp/pc-new-unseen.json`. The next run reads the first.
When no row is new, print `LAST_ID` as the newest, so the next run keeps the mark.

## Step 3 — Plausibility checks on the rows alone

Run every check below over the saved JSON with `jq`, and for each one report the count, the command, and up to five slugs with their site URL
(`$ORIGIN/en/events/<slug>`). Break every count down by venue: a problem concentrated at one venue is that venue's scraper.

**Checks are keyed by `LimitedAspect`**, so KNOWN is a lookup: a hit is KNOWN when the table has a row for that venue's source and that aspect. `—` in the
aspect column has no limitation that can excuse it. The bracketed number is the [`/data-quality-audit`](../data-quality-audit/SKILL.md) category. Two exceptions:

- A `PRICE_NOTE` hit is KNOWN when the source declares `PRICE` with a reason that says the tariff lands in the note — a `PRICE_NOTE` row would claim the
  note is absent, which is the opposite of what those sources do (Monster Ronson's, Klunkerkranich).
- A `PRICE` hit is KNOWN when the source declares both `PRICE_PRESALE` and `PRICE_BOX_OFFICE` — no price at all is then the declared state (Sisyphos). The
  two rows stay apart, because their reasons differ.

| Aspect                               | Check                                                                                                                                                                                                                           | What it usually means                                                                                                            |
| ------------------------------------ | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | -------------------------------------------------------------------------------------------------------------------------------- |
| `START_TIME` / `DOORS_TIME`          | No `startTime` **and** no `doorsTime` [5]                                                                                                                                                                                       | The page publishes a time the parser did not read                                                                                |
| `DOORS_TIME`                         | `doorsTime` later than `startTime` [5]                                                                                                                                                                                          | The two fields swapped, or a time parsed from the wrong label                                                                    |
| `PRICE`                              | No price, `free` false, no `priceNote` [1]                                                                                                                                                                                      | A price the page shows in prose, or in an image                                                                                  |
| `PRICE_NOTE`                         | A `priceNote` holding an amount (`12 €`, `AK 15`) and no `pricePresale` or `priceBoxOffice` [5]                                                                                                                                 | The note caught what the price fields should                                                                                     |
| `PRICE_PRESALE` / `PRICE_BOX_OFFICE` | `pricePresale` higher than `priceBoxOffice`, or one of the two present where the page shows both [5]                                                                                                                            | The two labels swapped, or one price read into the wrong column                                                                  |
| `SUBTITLE`                           | `subtitle` equal to the title, or holding a date, a time, a price or a line-up [1]                                                                                                                                              | The subtitle selector caught a neighbouring element                                                                              |
| `ARTISTS`                            | `eventType` is `CONCERT` with an empty `lineup` [1]                                                                                                                                                                             | A title the artist parser could not split                                                                                        |
| `ARTISTS`                            | A `PARTY`, `COMEDY`, `SHOW` or `CONCERT` with an empty `lineup` whose subtitle or description has an act shape: `DJ`, `LIVE`, `Line up` / `Lineup`, `w/`, `feat.`, or a clock before a capitalised name (`20.30 Avishag …`) [1] | The acts are in the text or on the flyer, and the parser read only the title. The flyer step below says which                    |
| `ARTISTS`                            | A `lineup` name that is not a performer — a series, a campaign, a format word (`Quiz`, `Karaoke`, `Open Mic`), a whole title, the venue [3]                                                                                     | `headlinersFromTitle` minted the billing as an act; the name belongs in `NON_ARTIST_NAMES`. #1110 is the worked example          |
| `ARTISTS`                            | A `lineup` name equal to the event title, or the title equal to the name plus the subtitle, after lowercasing and stripping punctuation [3]                                                                                     | The whole billing minted as the act. Every series-as-artist case so far — #1110, #1135, SO36, Morphine Raum — had this signature |
| `ARTISTS`                            | A headliner with exactly one event in the whole catalogue whose title is its name: `GET /api/events?artist=<slug>&from=2020-01-01&to=<today + 1 year>` returns one row [3]                                                      | The name is the night, not the act. A touring act also has one gig here, so read it with the row above and the page, never alone |
| `ARTISTS`                            | A `lineup` name that still carries a join — `+`, `&`, `w/`, `vs`, `feat.`, `presents`, `b2b` [3]                                                                                                                                | One row where the page names two or more acts                                                                                    |
| `ARTISTS`                            | A `lineup` name in ALL CAPS, or with `&amp;`, `Ã¤`, `â€™` or doubled spaces [3]                                                                                                                                                 | De-shouting is casing-only and `ACRONYMS` is curated, so a new stylised name gets through until it is added                      |
| `PROMOTERS`                          | A promoter named after the venue, or a generic label (`Presents`, `Konzert`, `Live`) [3]                                                                                                                                        | The promoter selector caught a heading                                                                                           |
| `PROMOTERS`                          | A promoter whose page (`/promoters/<slug>`) names it differently from the venue's credit, or whose website link does not open [3]                                                                                               | A pin in `PromoterNormalizer` or a row in `docs/promoters/REVIEWED.tsv` went stale; open one promoter page per sample            |
| `EVENT_TYPE`                         | `OTHER` with a keyword title (`Quiz`, `Karaoke`, `Lesung`, `Kino`, `Party`), or a `READING` / `SCREENING` that reads as a gig [4]                                                                                               | The venue's parser runs no title classifier, or a keyword matched inside a name                                                  |
| `EVENT_TYPE`                         | A `PARTY` whose text says `Konzert`, `concert`, `live band` or `Tour`, or a `COMEDY` whose title starts `LIVE:` [4]                                                                                                             | The venue's category or the classifier chose the night, not the act on stage                                                     |
| `GENRE`                              | No `genre` and no `genreTags` on a `CONCERT` [1]                                                                                                                                                                                | A `GENRE` row, or `GenreNormalizer` dropped every token                                                                          |
| `TICKET_URL`                         | No `ticketUrl`, and `free` false [1]                                                                                                                                                                                            | A `TICKET_URL` row, or the ticket link moved                                                                                     |
| `IMAGE`                              | `imageUrl` null and `imageWithheld` false [1]                                                                                                                                                                                   | An `IMAGE` row, or the image selector drifted                                                                                    |
| `DESCRIPTION`                        | `description` that reads as boilerplate — cookie, newsletter, Impressum [1]                                                                                                                                                     | The description selector drifted to the page chrome                                                                              |
| `DESCRIPTION`                        | A `description` over 600 characters with no blank line [1]. Step 4 confirms it against the source page when the row is in the sample                                                                                            | The parser joined the page's paragraphs, or read the text from an element that has no breaks                                     |
| `DESCRIPTION`                        | A date run into a time (`31.12.202621:00`), or `&amp;`, `Ã¤`, `â€™` in the title, subtitle or description [1]                                                                                                                   | Two elements joined with no separator, an entity decoded twice or never, or a page read in the wrong charset                     |
| `DESCRIPTION`                        | A `descriptionLanguage` that differs from the language most of the text is in [1]                                                                                                                                               | The language detector read a short German or English opening, or the venue mixes the two                                         |
| `PER_EVENT_PAGE`                     | `sourceUrl` is the programme page rather than a page per event; **no `sourceUrl` at all is always a defect** [6]                                                                                                                | Declared for the listing-only venues; anywhere else the link selector broke                                                      |
| `EVENT_DATE`                         | `eventDate` outside `[FROM, TO]`, or a venue whose dates the table declares derived [5]                                                                                                                                         | An API defect, or a generated date that Step 4 must confirm against the page                                                     |
| `CANCELLATION`                       | `status` is `CANCELLED`, `POSTPONED`, or `RELOCATED` — an origin row, not a concert here (#1551) [5]                                                                                                                            | Not a defect — list them, because Step 4 confirms the page still says so                                                         |
| `SOLD_OUT`                           | `soldOut` true at a venue with a `SOLD_OUT` row [5]                                                                                                                                                                             | A flag no parser sets was set                                                                                                    |
| `PAGINATION`                         | A venue with rows today and none tomorrow, when its programme runs past [1]                                                                                                                                                     | First page only — confirm against the programme page in Step 4                                                                   |
| —                                    | Title empty, a placeholder (`TBA`, `TBC`, `-`), the venue's own name, or ALL CAPS while it is a billed act's name (the import title-cases those, #4425) [1]                                                                     | A listing scraped as an event, or a title taken from the wrong element                                                           |
| —                                    | Two rows at one venue with one date and near-identical titles [2]; a `RELOCATED` row is skipped — it is the show's trace at the house it left                                                                                   | Cross-source duplicates, or a listing and its detail page both imported                                                          |
| —                                    | Every row of one venue sharing one `startTime` [5]                                                                                                                                                                              | The parser collapsed to a default                                                                                                |
| —                                    | A default-listing row dated before today that is over: `endDate` past, or today with `endTime` behind the Berlin clock, or no end and outside the #299 grace                                                                    | The site says _Running since_ about a night that is over: the BFF window or `isPastEvent`, not a scraper                         |

**Every check runs on both windows**: the date window and the new-import rows of `temp/pc-new-unseen.json`. The five text checks above read
`description`, `subtitle` and `lineup`, which only `GET /api/events/{slug}` returns, so they run on the detail rows of each window, one JSON array per window.
These filters were tested against production on 2026-12-13. The language check is a word count, so read every hit before you report it:

```sh
cat > temp/pc-text.jq <<'EOF'
def text: [.title, .subtitle, .description] | map(. // "") | join("\n");
def act_shape: test("\\b(DJ|LIVE)\\b") or test("\\bline ?up\\b|\\bw/|\\bfeat\\."; "i")
  or test("\\b[0-2]?\\d[.:][0-5]\\d\\s+(?!(Doors|Einlass|Beginn|Start|Ende|End|Uhr)\\b)\\p{Lu}\\p{Ll}");
def words($re): [scan($re; "i")] | length;
{
  artists: [.[] | select((.eventType | IN("PARTY", "COMEDY", "SHOW", "CONCERT")) and ((.lineup // []) | length) == 0
                         and ([.subtitle, .description] | map(. // "") | join("\n") | act_shape))],
  event_type: [.[] | select((.eventType == "PARTY" and (text | test("\\bkonzert|\\bconcert|\\blive band|\\btour\\b"; "i")))
                            or (.eventType == "COMEDY" and (.title | test("^LIVE:"))))],
  no_breaks: [.[] | select((.description // "" | length) > 600 and (.description | test("\\n[ \\t]*\\n") | not))],
  mangled: [.[] | select(text | test("\\d{4}\\d{1,2}:\\d{2}|&amp;|Ã¤|â€™"))],
  language: [.[] | select(.description != null and .descriptionLanguage != null)
                 | (.description | words("\\b(der|die|das|und|ist|nicht|mit|für|auf|wir|eine?|sich|auch)\\b")) as $de
                 | (.description | words("\\b(the|and|is|with|for|of|to|we|this|you|are|our)\\b")) as $en
                 | select($de + $en >= 10 and ((.descriptionLanguage == "de" and $en > 2 * $de)
                                               or (.descriptionLanguage == "en" and $de > 2 * $en)))]
} | map_values(map({id, slug, venue: .venue.name}))
EOF
jq -f temp/pc-text.jq temp/pc-new-details.json    # and once more on the date window's detail rows
```

`\bkonzert` starts at a word, so _Wunschkonzert_ is no hit. A clock before `Doors` or `Einlass` is a door time, not an act.

### Read the flyer of a flagged new import

For a new-import row with an `ARTISTS` or `EVENT_TYPE` hit, read its `imageUrl` as an image, and say what the flyer names: the acts, the running order, the
kind of night. The image is on our own storage (`/api/images/…`), so it costs the venue nothing and does not count against `--sample`. **At most 20 images a
run**, the newest rows first.

```sh
curl -fsS -o "temp/flyer-<id>.jpg" "$ORIGIN<imageUrl>"     # then Read the file
```

A row with `imageUrl` null has no flyer to read. Say so in the finding.

Referential integrity (audit category 6) is invisible from the API. A row wrong in a way the table does not name is still a finding — show it.

**The line-up gets its own pass, because a wrong artist is public twice** — the event line and `$ORIGIN/en/artists/<slug>` (#1110, `Kein Bock auf Nazis`).
For every `lineup` name ask whether a person or band could be called that, and read it against `isNonArtistName` and `NON_ARTIST_NAMES` in
`NonArtistNames.kt` before calling it NEW. One gig at one venue whose title is the name is the #1110 shape; a `CONCERT` whose page says the acts are
unannounced must have an empty line-up. The importer counts that shape itself since #1145 — `titleDerivedSingletons` and `titleDerivedUnmatched` in the
data-quality report, per source, with the rows behind them on `/api/admin/data-quality/worklist` — so a hit here that the report already lists is KNOWN.

## Step 4 — Compare a sample against the source

**Choose the sample deliberately, and say how**: every Step 3 hit with a `sourceUrl` first, then round-robin across venues up to `--sample`. A programme-page
`sourceUrl` is one fetch per venue, reused.

**Read the host's `robots.txt` before its first page, and obey it the way `RobotsTxtFilter` does** ([SCRAPING_POSITION.md](../../../docs/SCRAPING_POSITION.md)
§3.3). Once per host, on the page's scheme and port, with the same User-Agent and the same client as the page (`jdk-fetch.sh` for a host listed below), then
`sleep 1`. The read costs nothing against `--sample`. The rules are the ones `RobotsRulesCache` applies:

```sh
curl -sS --max-time 20 -o "temp/robots-<host>.txt" -w '%{http_code}' \
     -A 'Mozilla/5.0 (compatible; EventJunkie/1.0; +https://github.com/enorm-labs/event-junkie)' "https://<host>/robots.txt"
```

- **`2xx`** — parse it. The group is `User-agent: eventjunkie` if one exists, otherwise `*`. The longest matching rule wins, `Allow` over `Disallow` on a
  tie; `*` matches any run of characters and `$` anchors the end, so `Disallow: *` forbids every path. A `Crawl-delay` replaces the one second when it is
  longer, and one above 300 seconds forbids the host.
- **`4xx`** — no rules; every path is allowed. A `403` or `429` still ends fetching from that host, by the rule below.
- **`5xx`** — a complete disallow (RFC 9309 §2.3.1.4, #887). The venue has forbidden nothing; its server could not answer.
- **No answer at all** (timeout, DNS, TLS) — allowed, as the importer treats it. Say so in the row.

**A disallowed page is not fetched**, not even once to look. It is a row in _Source comparison_ with the verdict `NOT COMPARABLE — robots.txt`, the rule or
the status as evidence, and it costs nothing against `--sample`, so the sample moves on to the next page. Every later page on that host is skipped the same
way without a second read.

**A row outside the `EventSource` register that carries a venue programme URL is usually hand-entered**: the manual venues (#3719), which are often the
venues whose `robots.txt` blocks the importer. Its provenance is no finding, and the public API cannot show it. Report such a row as OUTSIDE-REGISTER, never
as NEW.

```sh
curl -sS --max-time 20 -o "temp/source-<slug>.html" -w '%{http_code}' \
     -A 'Mozilla/5.0 (compatible; EventJunkie/1.0; +https://github.com/enorm-labs/event-junkie)' "$SOURCE_URL"
sleep 1                                                            # between requests to the same host
```

**A venue with no rows is the one most worth a fetch.** Take its listing URL from `events-importer/src/main/kotlin/de/norm/events/scraper/<venue>/` — one
fetch, counted against `--sample`, and say the URL came from the tree. The only fetch allowed that the site did not publish.

A `403` or `429` ends fetching from that host for the run; no other path or header. A `404` is a finding: often a cancellation the importer has not seen.

**Fetch a host that refuses curl the way the importer does.** Some hosts sit behind a bot rule that answers curl with `403` and serves the JVM, and the
scraper's KDoc says so. For those, from the first request, use the same User-Agent through the JVM client:

```sh
scripts/jdk-fetch.sh "$SOURCE_URL" "temp/source-<slug>.html"    # prints the status
```

A `403` from `jdk-fetch.sh` is a finding: the importer is refused too.

Reduce the page to text and read it in German and English: _Einlass_ / _Doors_, _Beginn_ / _Start_, _ausverkauft_ / _sold out_, _abgesagt_ / _cancelled_,
_verschoben_ / _postponed_, a `€` amount, the date, and the acts (heading billing, line-up section, _Support:_, _feat._, _w/_, _+_). Classify:

- **MATCH** — the page says what the row says.
- **DIFFERS** — quote the page and the row side by side, and name the aspect.
- **NOT COMPARABLE** — the page is rendered by JavaScript, answered with a consent wall, or the field is simply absent from the text. Say which.
  `NOT COMPARABLE — robots.txt` is the page that was never fetched.
- **SOURCE GONE** — `404` or a redirect to the programme.

**A tiered price is a MATCH when the row stores the lowest tier and the note names every tier** (#2083). A door priced by group or
time (`10,00 € Ladies / 12,00 € Gents`) has no single figure, and the lowest one is read as a "from" price, as a presale "ab" price is.

**A withheld field is a MATCH, whatever the page shows.** `imageWithheld` or `descriptionWithheld` true means the licence gate kept the field out on
purpose ([SCRAPING_POSITION.md](../../../docs/SCRAPING_POSITION.md) §3). A poster on the page and none in the row is that rule working (#2211).

**The page is the reference, and not always right** (last year's date on a recurring event is a known pattern). The finding is the disagreement; say when
the page looks wrong too.

### Re-check the oldest limitations

A declared limitation stays true only while the venue stays silent, and nothing else notices when a venue starts to publish (#4828). So up to **5** of the
`--sample` fetches go to the rows of [`ACCEPTED_LIMITATIONS.md`](../../../docs/data-quality/ACCEPTED_LIMITATIONS.md) with the oldest _Verified_ date:

1. Sort the table by _Verified_, oldest first, then by source. Skip the aspects that one event page cannot show: `SOLD_OUT`, `CANCELLATION`,
   `PAGINATION` and `PER_EVENT_PAGE`.
2. Take a row only when its source has an event in the window. Use a page this run already fetched for that source before you fetch a new one. A reused page
   costs nothing against `--sample`.
3. The robots.txt and politeness rules above apply unchanged.
4. Read the page for that one aspect, and give one verdict:
    - **STILL SILENT** — the page withholds the aspect, as the reason says.
    - **NOW PUBLISHED** — the page prints it. Quote the text. The row is now a defect, so it gets a draft in the 🔍 Importer / data defect form's shape.
    - **UNCHECKED** — robots.txt, a `403`/`429`, a JavaScript page, or a page that cannot decide the aspect. Say which.

When the reason says the parser derives a value anyway, judge the source, not the stored row. A row is never re-dated by this prompt. `/maintain` stage 13
moves `verified` on the STILL SILENT rows in one pull request a month (#4841).

## Step 5 — Write the report

Locally, `temp/plausibility-<YYYY-MM-DD>.md`, then `scripts/format-markdown.sh` on it by name. Unattended, the final message is the report and the
formatter is not run (no `node_modules` on the runner).

## Running unattended

[`agent-plausibility.yml`](../../../.github/workflows/agent-plausibility.yml) invokes this prompt as `/plausibility-check --unattended` nightly, and the report lands in the
job summary, the `agent-report` artifact, and as a comment on the month's `Plausibility check — nightly reports` issue, which a second job posts after
this one ends (#1499). Two things make this workload different from the rest of the family:

- **It has no `--dry-run`, because every run is one.** The prompt writes nothing anywhere, so there is no pull request to withhold and nothing irreversible to
  guard. The only cost it can incur is on the venues' side, and `--sample` is the ceiling on that.
- **It files nothing, and that is the point rather than a restriction.** A finding here is a comparison between two texts, and a comparison can be confidently
  wrong. The report is what a person checks before anything becomes an issue, and an agent filing plausibility findings on a schedule is how a tracker fills
  with events that were fine.

**Your final message is the report, and there is no second turn.** The run ends the moment you stop calling tools, so a closing line like _"I'll write the
report once the last page arrives"_ ends it with that sentence as the whole deliverable — and the job still reports success. Finish the fetches, then write
the Output section below as your last message.

**Every count carries the command that produced it.** A row reading `No start time: 0` with nothing behind it is an assertion. Show the `jq` filter and its
output, so a reviewer or the next run can re-run it and get the same number. A zero needs its evidence as much as any other number, and a number you did not
produce with a command is a guess.

**An unreachable origin is reported as unreachable**, with the `curl` output, and the run ends there. Never let it read as a clean night.

## Output

```markdown
# Plausibility check — <origin>, <FROM> to <TO>

Site version `<version>` (`<commitShort>`), checked <timestamp UTC>.

## Shape

| Rows | New imports | Venues with rows | Venues with none | Source pages fetched | MATCH | DIFFERS | NOT COMPARABLE | SOURCE GONE |

Venues with no rows in the window: <list, with whether that is usual for the weekday>.

## New imports

Newest id checked: `<id>`
Oldest id checked: `<id>`

<Rows read, rows left out as checked by the previous report (and how LAST_ID was found, or why it was not), rows flagged, flyers read.>
<Then each finding in the 🔴 / 🟠 / 🟢 shape below, with what the flyer names when it was read.>

## 🔴 Wrong on the site
<Per finding: event title, site URL, source URL, what the site says, what the page says (quoted), KNOWN/NEW with the issue or limitation row.>
<A non-performer stored as an artist belongs here, with the artist page URL: it is wrong on two pages.>

## 🟠 Missing where the source publishes it
<Same shape. A start time the page shows, a price in prose, a sold-out badge.>

## 🟢 Cosmetic and unusual
<Same shape. ALL-CAPS titles, boilerplate descriptions, a duplicate pair.>

## Plausibility checks — the numbers
<One row per check in Step 3, keyed by aspect: count, KNOWN/NEW split, the jq command, up to five slugs.>

## Source comparison — the sample
<One row per fetched page: venue, event, status code, verdict, one line of evidence.>

## Limitation re-check
<One row per re-checked limitation: source, aspect, Verified date, the page URL, STILL SILENT / NOW PUBLISHED / UNCHECKED, one line of evidence.
Then the STILL SILENT rows once more as `SOURCE/ASPECT`, one per line, for the monthly date bump.>

## Drafts for issues — not filed
<One draft per underlying defect, grouped by scraper rather than per event, in the 🔍 Importer / data defect form's shape: scraper, the source text, what we
store, the likely code path, whether the fix needs a --full re-seed. Only for NEW findings. Name the aspect. When the finding is a limitation to declare rather than
a defect to fix, say so instead: the AcceptedLimitation for that source — aspect and one-sentence reason — the way /data-quality-audit does.>>

## What this run could not check
<Hosts skipped for robots.txt, with the rule or the status; hosts that answered 403/429, JS-rendered pages, venues with more than one source, anything the
window did not cover.>
```

## Notes

- **#474** builds the same comparison inside the importer and is blocked on #473; what this produces over weeks is the measurement #474 asks for first.
- **A finding that recurs every night is a scraper defect**, whatever the limitations table says — a venue that started publishing start times after its row
  was declared. The limitation re-check in Step 4 looks for that case on purpose, oldest row first.
- **The sample is small on purpose**: twenty fetches across up to 180 hosts is a rounding error next to the importer's traffic; two hundred is the venues'
  bandwidth. Raise `--sample` for one run, not in the workflow.
