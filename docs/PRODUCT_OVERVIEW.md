# Event Junkie — Product Overview

> _"Can't get enough of Berlin."_

**A feature inventory: what Event Junkie does today, in present tense.**

## The short version

```sh
scripts/features-parity.sh   # fails when a route, a public API path, a public file or an e2e spec is not in § Surfaces
```

- A `feat` that adds a page, an endpoint or an e2e spec adds a row to [§ Surfaces](#surfaces) in the same pull request.
- A `feat` without a new surface still updates [§ What a visitor can do](#what-a-visitor-can-do). The check cannot see it.
- Do not copy counts into this file. Link to the document that owns the number.

This document does **not** argue the _why_. The [README](../README.md#background) and the site's About page do that.
The README's _What it does_ is the short form of the section below.

Elsewhere:

- which _kinds_ of event are in scope — [EVENT_SCOPE.md](EVENT_SCOPE.md)
- where the product goes next — [VISION_ROADMAP_IDEAS.md](VISION_ROADMAP_IDEAS.md)
- the backlog — [GitHub Issues](https://github.com/enorm-labs/event-junkie/issues)
- voice and visual direction — [BRANDING.md](BRANDING.md)

---

## In one line

Event Junkie is an **event discovery site for Berlin and its surroundings**, live at <https://event-junkie.de> as a public beta. It collects
events automatically from venue and promoter websites into one filterable feed. Each event links back to its source for
tickets and details.

Scope rule: **if a venue in Berlin or its surroundings puts it on a stage in the evening, it is in scope.** The surroundings are the VBB Berlin ABC fare zone. [EVENT_SCOPE.md](EVENT_SCOPE.md)
lists what that includes and what it excludes.

## What a visitor can do

**Find events**

- See **Today** and **Upcoming** on the home page. A run longer than 7 days moves into a "Running for weeks" block.
- See Berlin's **Christmas markets** on their own page, as a list and on a map, with dates, hours and entry. From 10 November
  to 6 January the home page links to it.
- See up to 3 **festivals** on the home page while they run, and in the 14 days before they start. Each notice links to the festival's own programme.
- Filter the events list, the calendar and the map with one filter bar. The filters are date range, time of night, event type,
  venue, venue type, room size, the venue's access, district, genre, price range, free-only and exclude-sold-out.
- Use the **Today**, **This weekend** and **Next 7 days** shortcuts, or **On now** for what runs at this moment.
  An event that states no end leaves On now after the usual length of its type, and stays in the day's list.
  A night that starts at 22:00 or later stays on now until 06:00.
- Search from the header with `/` or Ctrl/Cmd+K. The search finds events, venues, artists and promoters as you type.
- The full results page also lists past events, latest first, in a last group.
- Every search ignores accents, umlaut spellings and spaces, and tolerates typos. `berghian` finds Berghain.
- Sort the events list by date, or by **newest added** to see the events we found most recently.
- Plan a month ahead in the **calendar**.
- Share or bookmark **a week** at `/week/2026-41`: each day's first 12 events, then a link to the rest.
  **This week in Berlin** on the home page and **This week** in the footer open the current week.
- Open a **topic page**, such as `/berlin/techno` or `/berlin/this-weekend`, from the footer. Each one lists the upcoming
  events of one topic, and links to the events list with the same filter.
- Find what is **near you** on the map. Pick a position, a 1, 2 or 5 km radius, and get the venues inside it,
  nearest first. The position stays in the browser.

**Read an event**

- See the date, doors, start and end in one **When** block, with prices and the source link.
- See the **running order and set times** of a club night, where the venue publishes them. While the night is on, a dot marks the set that
  plays now.
- Compare the floors of a night in a **timetable** with one time axis, if two floors or more show set times. A phone shows one floor at a time.
- **Save the timetable as an image**, drawn on the device, with the source credit where the line-up has one. A QR code on
  the image opens the event page.
- Open an act on **Bandcamp, YouTube, Spotify, Deezer or SoundCloud** from the line-up, where the artist has a link. An act shows two links at most, in that order, and a DJ shows SoundCloud first. The artist page shows every link in the same order. Nothing loads from these sites before a click.
- **Pick your sets** in the running order or the timetable, and save the timetable image with a light block behind each. The other sets stay in the image, muted.
  The picks are not stored. Signed in, one button adds the acts the account follows.
- See the **spoken language** of comedy, readings and screenings, where the venue states it.
- See **upcoming events like this one**.
- **Share** the event, copy its link, or **add it to a calendar** as an `.ics` file or a Google Calendar link.
- Report wrong data by email, without a GitHub account.

**Read a venue, artist or promoter**

- Every venue, artist and promoter has its own page with everything coming up there. The pages link to each other.
- A venue shows its type, capacity, district, a map link and the genres and event types it programmes.
- A venue shows **character tags** that its own page states, for example _awareness team_ or _no-photo policy_.
- A venue shows its **access** as a row of its own. The row gives the wheelchair level of the main room. It also names
  a lift, an accessible toilet, wheelchair spaces, disabled parking, a hearing loop, assistance dogs or a free companion.
  Each fact comes from the venue's own page. A venue without any says that we have no information yet.
- Filter venues by name, district, type, genre, event type, character tag and access. Each tag option shows how many
  venues it leaves. The access filter chooses one wheelchair level: step-free, or at least partly accessible.
- Sort venues and promoters by name or by **events in the next 30 days**.
- An artist page links to MusicBrainz or Discogs where a match exists.
- A promoter or venue page lists its **regulars**, the acts who played its nights in two or more months. An artist page lists the promoters it **often plays for** and the venues it **often plays at**.

**With an account**

- **Sign in** with a link by e-mail or with a passkey, without a password. The account is optional. Signed in, Following is a header link after Events, and the
  header icon opens a menu with Following, My calendar, the account page and sign-out.
- **Follow** artists, venues and promoters on their pages, and a recurring night, such as a weekly party, under its _More dates_ on an event page. The **Following** page shows today's events first, as the home page
  does, then what is coming up from all of them, by date. Behind a Filter button, the events list's filters and sort narrow the upcoming list, and
  the URL keeps them.
- See which acts of a line-up the account follows. A tick stands after the name, in the line-up, the running order and the timetable.
- **Save a search** on the events list, under a name the page suggests. One genre or one district saves with a single press. On the
  **Following** page, a chip above the upcoming list opens each saved search and shows how many events match. The _You follow_ tab lists them
  to rename or delete.
- **Wait for an act** with no Berlin date on the site yet. When a search finds no artist of that name, the search page offers it, and so does the _You follow_
  tab. The visitor picks the act from MusicBrainz, which the server asks, so the visitor's address never reaches it. Once the act gets a
  Berlin date, it becomes an ordinary follow, and the bell lists its dates.
- Mark an event **Interested** or **Going** on its page. Only the visitor sees it, on the cards and in the **Following** feed.
  **My calendar** shows these plans as a list or a calendar, and keeps the past ones as history. Signed in, the calendar page and the
  calendar view of My calendar link to each other. A private link subscribes a calendar
  app to them. The page shows the link on every visit, and a new link stops the old one.
- Turn on **notifications** in a browser, from the account page. A bell on each follow sends a push to those browsers when the artist,
  venue or promoter has a new date. The bell is on its page and on the **Following** page. Every bell starts off, and turning
  notifications on offers to ring them all. On iPhone and iPad this works from the Home Screen.
- Get a push when an event marked **Interested** or **Going** is cancelled, postponed, relocated, or gets a new date, start or
  venue. It is on by default, and **Changes to my plans** on the account page turns it off. At most one push per event a day.
- Get a push at 10:00 on the day of the events marked **Interested** or **Going**, one per day for all of them. It is on by
  default, and **Reminders on the day** on the account page turns it off.
- See what is new in the header. A bell beside the account menu counts the new dates of everything the account follows, bell
  on or off. It counts the changes to its marked events too, and the answers to its problem reports. An answer names the page, says
  whether it was fixed, and can carry the operator's reply. It lists the newest 20. **Show all** opens the notifications page, which lists
  every entry by day, 50 at a time, all or only the unread ones. An entry stays unread until it is opened. Each one goes after 30 days.
- See the open problem reports under **My reports** on the account page, each with a link to its page.
- Download everything stored about the account, or delete it.

**Everywhere**

- Read the site in **German or English**, in a light or dark theme, with posters or a compact list.
- An event with no flyer gets a drawn poster for its genre or type.
- Every filter lives in the URL, so a filtered view is a link you can share.
- Subscribe to the **RSS feed** of new events. A filtered feed URL is a saved search with no account.
- Subscribe a calendar app to the **next 90 days** of events, filtered the same way. New and cancelled events reach the calendar by themselves.
- **Install the site as an app** from the footer, with its own icon and window. The site never asks by itself.
- The site loads nothing from a third party and does not track you. The map tiles are self-hosted.
- A venue can opt out on the _For venues_ page.

## Surfaces

The table lists every surface the parity check knows about. `scripts/features-parity.sh` reads the code spans in
the first column. It fails in two cases:

1. A route, a public API path, a public file or an e2e spec exists and has no row.
2. A row names a surface that does not exist.

| Surface                                | What it is                                                                                                                                    |
| -------------------------------------- | --------------------------------------------------------------------------------------------------------------------------------------------- |
| `/`                                    | Home page: Today and Upcoming                                                                                                                 |
| `/events`                              | The events list and its filter bar                                                                                                            |
| `/events/:slug`                        | Event page: When block, line-up, set times, share, calendar, more dates of the same night, related events                                     |
| `/calendar`                            | Month calendar with the same filters                                                                                                          |
| `/week`                                | Redirects to this week's page; linked from the home page and the footer                                                                       |
| `/week/:isoWeek`                       | One week day by day, up to 12 events a day, to share or bookmark                                                                              |
| `/map`                                 | Events map, near me and On now                                                                                                                |
| `/venues`                              | Venues list and venues map, with character-tag filters                                                                                        |
| `/venues/:slug`                        | Venue page                                                                                                                                    |
| `/artists/:slug`                       | Artist page                                                                                                                                   |
| `/promoters`                           | Promoters list                                                                                                                                |
| `/christmas-markets`                   | The Christmas markets of the season, as a list and on a map (EVENT_SCOPE.md §3.7)                                                             |
| `/for-children`                        | Every upcoming children's event, linked from the footer (EVENT_SCOPE.md §3.5)                                                                 |
| `/berlin/concerts`                     | Every upcoming concert, as a page a search engine can index; linked from the footer                                                           |
| `/berlin/parties`                      | Every upcoming party, as a page a search engine can index; linked from the footer                                                             |
| `/berlin/comedy`                       | Every upcoming comedy show, as a page a search engine can index; linked from the footer                                                       |
| `/berlin/techno`                       | Every upcoming techno event, as a page a search engine can index; linked from the footer                                                      |
| `/berlin/house`                        | Every upcoming house event, as a page a search engine can index; linked from the footer                                                       |
| `/berlin/hip-hop`                      | Every upcoming hip-hop event, as a page a search engine can index; linked from the footer                                                     |
| `/berlin/indie`                        | Every upcoming indie event, as a page a search engine can index; linked from the footer                                                       |
| `/berlin/jazz`                         | Every upcoming jazz event, as a page a search engine can index; linked from the footer                                                        |
| `/berlin/free`                         | Every upcoming event with free entry, as a page a search engine can index; linked from the footer                                             |
| `/berlin/open-stages`                  | Every upcoming open stage, open mic, jam session or open decks night, as a page a search engine can index; linked from the footer             |
| `/berlin/this-weekend`                 | What is on this weekend, as a page a search engine can index; linked from the footer                                                          |
| `/promoters/:slug`                     | Promoter page                                                                                                                                 |
| `/search`                              | All results for a header search, and the offer to wait for an act no artist name matches; not indexed                                         |
| `/about`                               | About page                                                                                                                                    |
| `/legal/imprint`                       | Imprint                                                                                                                                       |
| `/legal/privacy`                       | Privacy notice                                                                                                                                |
| `/legal/notices`                       | Open-source notices                                                                                                                           |
| `/legal/for-venues`                    | The opt-out route for venues                                                                                                                  |
| `/sign-in`                             | Sends a sign-in link by e-mail, or signs in with a passkey; not indexed                                                                       |
| `/sign-in/check-mail`                  | Says the link is on its way                                                                                                                   |
| `/sign-in/confirm`                     | The page the mail links to; signs in on a click                                                                                               |
| `/account`                             | The address, notifications, passkeys, data export, sign-out and account deletion                                                              |
| `/following`                           | Two tabs: the events of what the visitor follows, and that list by kind, with the acts it waits for                                           |
| `/my-calendar`                         | The events the visitor is interested in or going to, as a list or a calendar                                                                  |
| `/notifications`                       | Every notification by day, all or only the unread ones, 50 at a time                                                                          |
| `/feed.xml`                            | RSS feed of newly imported events, with every events-list filter                                                                              |
| `/calendar.ics`                        | iCalendar subscription to the next 90 days, with every events-list filter                                                                     |
| `/robots.txt`                          | Allows search and answer crawlers, refuses AI training crawlers                                                                               |
| `/sitemap-events.xml`                  | The events sitemap before it was split by month; redirects to `/sitemap.xml`                                                                  |
| `/manifest.webmanifest`                | Makes the site installable as an app; nothing stored                                                                                          |
| `/push-sw.js`                          | The push-only service worker, registered only when a visitor turns on notifications                                                           |
| `/api/events`                          | Event search with the full filter set, paged and sorted                                                                                       |
| `/api/events/{slug}`                   | One event                                                                                                                                     |
| `/api/events/{slug}/related`           | Upcoming events like this one                                                                                                                 |
| `/api/events/regulars`                 | The acts a promoter or venue keeps booking, or the promoters and venues an act keeps playing                                                  |
| `/api/counters/features`               | A share, calendar entry, calendar subscription or listen link, counted per day with no visitor in it (#6196)                                  |
| `/api/events/{slug}/outbound`          | A click on the ticket or source link, counted with no visitor in it (#482)                                                                    |
| `/api/events/today`                    | Today's events                                                                                                                                |
| `/api/events/calendar`                 | Events in a date range, for the calendar and the map                                                                                          |
| `/api/events/feed`                     | The RSS feed behind `/feed.xml`                                                                                                               |
| `/api/events/calendar.ics`             | The calendar subscription behind `/calendar.ics`                                                                                              |
| `/api/calendar/rsvps.ics`              | An account's RSVPs as a private iCalendar subscription, opened by the link's secret                                                           |
| `/api/venues`                          | Venue list with its filters                                                                                                                   |
| `/api/venues/{slug}`                   | One venue                                                                                                                                     |
| `/api/venues/feature-counts`           | How many venues each character tag leaves                                                                                                     |
| `/api/artists`                         | Artist list                                                                                                                                   |
| `/api/artists/{slug}`                  | One artist                                                                                                                                    |
| `/api/promoters`                       | Promoter list                                                                                                                                 |
| `/api/promoters/{slug}`                | One promoter                                                                                                                                  |
| `/api/genres`                          | Genre tags and their families                                                                                                                 |
| `/api/search`                          | The header search across all four kinds                                                                                                       |
| `/api/sitemaps/{kind}.xml`             | The venues, artists and promoters sitemaps                                                                                                    |
| `/api/sitemaps/events-{part}.xml`      | The events sitemap in parts by calendar month: `events-01.xml` to `events-12.xml`, and `events-later.xml`                                     |
| `/api/images/{contentHash}/{file}`     | Cached venue images                                                                                                                           |
| `/api/meta`                            | Version and commit of the running backend, for the footer                                                                                     |
| `/api/festivals/current`               | Up to 3 festivals the home page announces, running first; `[]` for none                                                                       |
| `/api/auth/csrf`                       | Sets the CSRF cookie the sign-in and account pages need                                                                                       |
| `/api/auth/session`                    | Who the browser is signed in as, or nobody                                                                                                    |
| `/api/auth/link`                       | Sends a sign-in link by e-mail                                                                                                                |
| `/api/auth/sign-in`                    | Uses a sign-in link and starts a session                                                                                                      |
| `/api/auth/passkey/options`            | A challenge for signing in with a passkey                                                                                                     |
| `/api/auth/passkey/sign-in`            | Signs in with a passkey and starts a session                                                                                                  |
| `/api/me`                              | The signed-in account                                                                                                                         |
| `/api/me/export`                       | Everything stored about the account, as a download                                                                                            |
| `/api/me/follows`                      | What the account follows: artists, venues, promoters                                                                                          |
| `/api/me/follows/{kind}/{slug}`        | Whether it follows one, and follow or unfollow it                                                                                             |
| `/api/me/follows/notify`               | Every bell at once, as the account page offers when notifications first go on                                                                 |
| `/api/me/follows/{kind}/{slug}/notify` | The bell of one follow: push its new dates, or not                                                                                            |
| `/api/me/push`                         | The key a browser subscribes with, and storing this browser's push subscription                                                               |
| `/api/me/push/unsubscribe`             | Forgetting this browser's push subscription                                                                                                   |
| `/api/me/push/changes`                 | "Changes to my plans": push about changes to marked events, or not                                                                            |
| `/api/me/push/reminders`               | "Reminders on the day": push on the day of marked events, or not                                                                              |
| `/api/me/notifications`                | The newest 20 notifications, read or not; `limit`, `before` and `unread` page the full list                                                   |
| `/api/me/notifications/unread-count`   | How many notifications are unread, for the bell's badge                                                                                       |
| `/api/me/notifications/{id}/read`      | Marking one notification read                                                                                                                 |
| `/api/me/notifications/read`           | Marking every notification read                                                                                                               |
| `/api/me/passkeys`                     | The account's passkeys, and storing a new one                                                                                                 |
| `/api/me/passkeys/accepted`            | The passkey ids the browser's password manager may keep for the account                                                                       |
| `/api/me/passkeys/options`             | A challenge for adding a passkey                                                                                                              |
| `/api/me/passkeys/{id}`                | Renaming or deleting a passkey                                                                                                                |
| `/api/me/following`                    | Upcoming events of everything the account follows, with the events list's filters and sort                                                    |
| `/api/me/following/today`              | Today's events of everything the account follows, a running night included                                                                    |
| `/api/me/searches`                     | The account's saved searches, and saving one                                                                                                  |
| `/api/me/searches/{id}`                | Renaming or deleting a saved search                                                                                                           |
| `/api/me/musicbrainz/artists`          | MusicBrainz candidates for an act's name, asked from the server, to watch one (#5214)                                                         |
| `/api/me/series`                       | The recurring nights the account follows, each with its next date                                                                             |
| `/api/me/series/{eventSlug}`           | Whether it follows the night of this date, and follow or unfollow it                                                                          |
| `/api/me/series/{eventSlug}/notify`    | The bell of a followed night, by one of its dates                                                                                             |
| `/api/me/series-follows/{id}`          | Unfollow a followed night by its id, which reaches a night with no upcoming date                                                              |
| `/api/me/series-follows/{id}/notify`   | The bell of a followed night, by its id                                                                                                       |
| `/api/me/watches`                      | The acts the account watches by MusicBrainz id that have no Berlin date yet                                                                   |
| `/api/me/watches/{mbid}`               | Watching or unwatching an act. It becomes an artist follow once an artist row carries the id                                                  |
| `/api/me/rsvps`                        | The account's RSVPs, event slug to status                                                                                                     |
| `/api/me/reports`                      | The account's open problem reports, at most 200 (#4399, #5604)                                                                                |
| `/api/me/reports/{kind}/{slug}`        | Reporting a problem with an event, act, promoter or venue, replacing the report, or withdrawing it                                            |
| `/api/me/post-picks`                   | The events the operator picked for the Instagram posts; a 403 for every other account                                                         |
| `/api/me/post-picks/{slug}`            | Picking an event for the Instagram posts, or taking it off; a 403 for every other account                                                     |
| `/api/me/featured-picks/{slug}`        | Reading "Our pick" on an event past the public cache, setting it until the end of its last day, or clearing it; a 403 for every other account |
| `/api/me/rsvps/{slug}`                 | Set, change or withdraw "interested" or "going" for an event                                                                                  |
| `/api/me/rsvps/upcoming`               | RSVPed events not over yet, by date                                                                                                           |
| `/api/me/rsvps/past`                   | RSVPed events that are over, latest first                                                                                                     |
| `/api/me/rsvps/calendar`               | RSVPed events within a date range, for the calendar view                                                                                      |
| `/api/me/calendar-token`               | Whether the account has a private calendar link; make a new one, or turn it off                                                               |
| `/api/me/sign-out`                     | Ends this browser's session                                                                                                                   |
| `/api/me/sign-out-everywhere`          | Ends every session of the account                                                                                                             |
| `home-feeds.spec.ts`                   | e2e: Today and Upcoming                                                                                                                       |
| `events-filters.spec.ts`               | e2e: the filter bar                                                                                                                           |
| `filter-sheet.spec.ts`                 | e2e: the filter bar's sheet on a phone                                                                                                        |
| `calendar.spec.ts`                     | e2e: the calendar                                                                                                                             |
| `map-near.spec.ts`                     | e2e: near me on the map                                                                                                                       |
| `venues.spec.ts`                       | e2e: venues list, filters and map                                                                                                             |
| `promoters.spec.ts`                    | e2e: promoters list                                                                                                                           |
| `detail-routes.spec.ts`                | e2e: the four detail pages                                                                                                                    |
| `search.spec.ts`                       | e2e: header search                                                                                                                            |
| `passkeys.spec.ts`                     | e2e: add a passkey and sign in with it, on Chromium's virtual authenticator                                                                   |
| `sign-in.spec.ts`                      | e2e: sign-in by link, the account page, deletion, CSRF header                                                                                 |
| `following.spec.ts`                    | e2e: the Follow button signed out and in, the header entry and link, the Following page and its filters                                       |
| `rsvp.spec.ts`                         | e2e: Interested and Going on an event page, the card mark, My calendar                                                                        |
| `notifications.spec.ts`                | e2e: the bell by keyboard, Mark all as read, a change entry, the phone header, the page                                                       |
| `share-calendar.spec.ts`               | e2e: share and add to calendar                                                                                                                |
| `card-poster.spec.ts`                  | e2e: drawn posters                                                                                                                            |
| `compact-view.spec.ts`                 | e2e: compact list                                                                                                                             |
| `dark-mode.spec.ts`                    | e2e: theme                                                                                                                                    |
| `i18n.spec.ts`                         | e2e: German and English                                                                                                                       |
| `footer.spec.ts`                       | e2e: footer, feed and feedback links                                                                                                          |
| `legal.spec.ts`                        | e2e: legal pages                                                                                                                              |
| `seo.spec.ts`                          | e2e: head tags, sitemaps, structured data                                                                                                     |
| `a11y.spec.ts`                         | e2e quality check: accessibility, not a feature                                                                                               |
| `keyboard-flows.spec.ts`               | e2e quality check: main flows by keyboard alone, not a feature                                                                                |
| `layout-shift.spec.ts`                 | e2e quality check: layout shift, not a feature                                                                                                |
| `screen-reader.spec.ts`                | e2e quality check: what a screen reader reads, not a feature                                                                                  |
| `page-title.spec.ts`                   | e2e quality check: page titles, not a feature                                                                                                 |
| `scroll-restoration.spec.ts`           | e2e quality check: scroll position, not a feature                                                                                             |
| `smoke.spec.ts`                        | e2e quality check: every page renders, not a feature                                                                                          |
| `visual.spec.ts`                       | e2e quality check: the layout as screenshots, not a feature                                                                                   |

## Behind the site

**Importer**

- Imports Berlin sources on a schedule. [EVENT_DATA_SOURCES.md](EVENT_DATA_SOURCES.md) has the per-venue inventory
  and the counts.
- Skips an unchanged page (ETag / Last-Modified), throttles per host and honours `Crawl-delay`.
- Removes duplicates and stale events.
- Detects free entry, sold out, cancelled and postponed, the spoken language and the room at a multi-room venue.
- Links artists with their role and billing order, promoters and genre tags. Artist lookups against MusicBrainz and
  Discogs run on their own schedule.
- Keeps a field that an operator edited by hand. The next import does not overwrite it.
- Records values it refuses in a data-quality worklist.
- An admin API creates, enables, triggers and retries sources. The local `events-admin` app is its UI.

**Search engines and crawlers**

- A sitemap lists every upcoming event, venue, artist and promoter.
- Each page has its own head tags, `hreflang` and canonical URL. Event and venue pages carry JSON-LD in the served
  HTML, so crawlers that run no JavaScript can read them.

**Engineering**

- A reactive **Kotlin + Spring Boot 4** backend (WebFlux, R2DBC, Flyway) in two services: the importer and the public
  read API. Both use **PostgreSQL**. The frontend is **Vue 3**.
- Production and staging run on Hetzner. Flux reconciles both clusters.
- Decisions are in [ADRs](adr/). Unit, integration and e2e tests cover the importer, the API and the frontend.

## Not there yet

Saved searches, notifications by mail or push, and calendar subscriptions that stay in sync. These are the roadmap — see
[VISION_ROADMAP_IDEAS.md](VISION_ROADMAP_IDEAS.md).
