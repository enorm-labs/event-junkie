# Legal, compliance and site-chrome policy

> This is what the site _does_, and what future changes must keep true.
>
> Related: [ADR-012 (cloud platform)](adr/ADR-012_CLOUD_PLATFORM.md) · [ADR-013 (localisation)](adr/ADR-013_LOCALISATION.md) ·
> [ADR-014 (rendering)](adr/ADR-014_RENDERING_STRATEGY.md) · [the `v1.0 — Go-live` milestone](https://github.com/enorm-labs/event-junkie/milestones) · [BRANDING.md](BRANDING.md)

## The short version

**Four rules that catch almost every change:**

1. **Update the privacy notice in the same PR, in both languages**, for any change of three kinds. They are: adding a
   third-party request, storing anything on the visitor's device, or altering what is logged.
   [AGENTS.md §Privacy & GDPR](../AGENTS.md) is the trigger list.
2. **Legal pages are documents, not translated strings.** One component per language under `/{locale}/legal/*`. Edit both or neither.
3. **German is authoritative** where the two versions could be read differently (§6.1).
4. **The three flags in `events-frontend/src/lib/legal.ts` are the machine-readable record** of what is still provisional. Never clear one ahead of the thing it
   describes — that is what §14 exists to prevent.

## 1. Scope and how to use this

This covers the site's legal surface and the chrome around it: the footer, the imprint and privacy notice, and
third-party licence attribution. It also covers how the running version is exposed, the beta marker, and the
accessibility target.

**Section numbers are inherited deliberately.** Around fifty references across the codebase cite sections of the
document this replaces — `§9.2`, `§6.1`, `§4.4` and the rest. Keeping them valid was worth more than a tidy sequence.
§10 and §11 are absent because they described _work to do_ rather than policy. §2 is a description rather than the
proposal it was.

**Operational rules are not repeated here.** They live where the person changing the code will actually see them:

| Rule                                            | Where it lives                                                                                        |
| ----------------------------------------------- | ----------------------------------------------------------------------------------------------------- |
| Privacy/GDPR re-check triggers                  | [`AGENTS.md` §Privacy & GDPR](../AGENTS.md)                                                           |
| Version from the tags, placeholders in the tree | [`AGENTS.md` §Versioning](../AGENTS.md) · [`events-frontend/AGENTS.md`](../events-frontend/AGENTS.md) |
| Accessibility rules                             | [`events-frontend/AGENTS.md` §Accessibility](../events-frontend/AGENTS.md)                            |
| Localisation and SEO rules                      | [`events-frontend/AGENTS.md`](../events-frontend/AGENTS.md)                                           |
| Open-source notice generation                   | [`events-frontend/AGENTS.md` §Open-source notices](../events-frontend/AGENTS.md)                      |

## 2. The footer and the legal pages, as built

The footer appears on every route (`AppFooter.vue`). It carries:

- the brand line and tagline
- the data disclaimer (§7.6)
- the feed, the app and our Instagram account (§8.5)
- a **Project** column — source, issues, contributing, changelog, and the support link to About `#support` (§8.4)
- a **Legal** column — imprint, privacy, open-source notices, and the venue opt-out page
- the copyright and licence line (§3)
- the version (§4)

Legal content lives under `/{locale}/legal/*`: `imprint`, `privacy`, `notices` and `for-venues`. The nesting means
later additions, such as an accessibility statement, have an obvious home. `for-venues` is the first of those, and it
publishes the opt-out route that [SCRAPING_POSITION.md](SCRAPING_POSITION.md) §5 defines. Each of the five long-form
pages, including About, is a **separate component per language** rather than translated strings. A legal page is a
document, reviewed as a document, possibly by someone who does not read Vue. The reasoning is recorded in
`views/localisedView.ts`, and the rule that follows from it — _edit both language versions or neither_ — in
`events-frontend/AGENTS.md`.

German practice expects the imprint within a couple of clicks from any page, which the footer satisfies. An e2e test
holds that property.

**Deliberately not in the footer:**

- a language switcher duplicate — the header and footer each carry one, with distinct landmark names
- social icons for accounts that do not exist
- a newsletter signup, which would introduce user data the site does not otherwise process

## 3. Copyright and licence line

The footer states `© <year> Event Junkie` and that the code is under **BUSL-1.1**, linking the licence text in the repository.

The distinction that matters, and which the imprint repeats: **our code is BUSL-1.1, and the event data is not ours
to license.** Event descriptions, images and
other material originating from venues, promoters and artists remain their rights holders' property. Conflating the two would be a licensing claim over other
people's material.

## 4. Version and commit exposure

### 4.1 Never the GitHub API

**Never fetch the version from the GitHub API.** It sends every visitor's IP to GitHub. That makes GitHub a recipient
in the privacy notice, and adds a third-party request to a page that otherwise makes none. It also reports what was
_released_, not what is _running_. That is the question a version in the footer exists to answer.

### 4.2 One authoritative source

**The release tags and the commits since the last one are authoritative** ([ADR-032](adr/ADR-032_VERSION_FROM_TAGS.md)). `scripts/version.sh compute`
reads the number from them, and every CI build passes it to Gradle as `-Pversion=…`. `version` in the root `gradle.properties` is a `0.0.0` placeholder,
and nothing else may declare the number independently.

### 4.3 Stamped into the build

`springBoot { buildInfo }` writes it plus the commit into `META-INF/build-info.properties` at build time, which Spring
exposes as a `BuildProperties` bean.

### 4.4 Two consumers, one bean

`/actuator/info` is for operators and is **not** publicly routed. `GET /meta` is the public endpoint the frontend
calls. An actuator endpoint on the public ingress is a larger surface than one JSON route.

### 4.6 `package.json` carries a placeholder

**`package.json`'s `version` is `0.0.0`, and no release changes it.** The site reads its version from `GET /meta`, never
from this field.

### 4.7 Versioning scheme

**No file carries the version** ([ADR-032](adr/ADR-032_VERSION_FROM_TAGS.md)). `cut-release.yml` writes each release as a
`vX.Y.Z` tag. `X.Y.Z` is the number that the commits since the last tag deserve, by the rule of
[ADR-025](adr/ADR-025_RELEASE_VERSION_FROM_COMMITS.md). A build of a release tag reports `X.Y.Z`. A build of any other
commit reports `X.Y.Z-snapshot.<timestamp>.g<sha>`, a prerelease of the coming release. Reaching `1.0.0` and dropping
the beta badge (§5) are **one decision, not two**.

**The footer links a version to its release page only when it is a released `X.Y.Z` triple.** It shows every other
version as plain text: the number is always displayed, and only the link is withheld. That is stated positively on
purpose, matching the `semverFilter` production's `OCIRepository` uses to answer the same question. A snapshot is
published to GHCR but never tagged, so there is no release page for its link. A local build without `-Pversion`
reports the `0.0.0-SNAPSHOT` placeholder from `gradle.properties`, and the footer shows it without a link.

## 5. The beta marker

The header carries a `beta` badge linking to `/{locale}/about#beta`. That page explains what beta does and does not
mean. Incomplete coverage, possibly stale details, and explicitly _not_ "a trial you get charged for" or "we sell your
data". The anchor id stays `beta` in both languages.

It comes off with `1.0.0` (§4.7).

## 6. Language

### 6.1 Both languages, German authoritative

The site publishes English and German. **The German versions of the imprint, the privacy notice and the venue page are
authoritative.** That is stated on each page in both languages, through a `LegalPage` prop, so it cannot be forgotten
on one of the six.

The history is worth keeping, because it constrains future changes. The legal pages shipped English-only first, on the
explicit condition that German ship _in the same release as the German UI_. An English-only imprint on a site
presenting itself in German is the configuration where the Art. 12 GDPR "clear and plain language" argument turns
against us. That condition was met on 2026-08-08. It applies again to **any third locale**: publishing a locale means
publishing its legal pages in the same release.

### 6.2 Localisation

Delivered — see [ADR-013](adr/ADR-013_LOCALISATION.md). Locale-prefixed routes, per-locale legal pages, a switcher in
both header and footer, `hreflang`, `og:locale` and structured data.

## 7. GDPR / DSGVO

### 7.1 What actually applies

A German controller running a public site with optional accounts, and no analytics, no advertising and no third-party
embeds. The processing that exists is server logs (Art. 6 (1) (f)), aggregate counts with no visitor in them (§7.3a),
three `localStorage` keys for settings the visitor chose, and publicly announced event data (§7.3). A visitor who opens the sign-in page adds a cookie, and one who signs in adds an account
(Art. 6 (1) (b)) and a second cookie (§7.4). The account is optional, and nothing on the site needs one.

**The account's deletion route is the account page** (#3887). The visitor deletes the account there, and the deletion
takes the sessions with it. `InactiveAccountCleanup` in the BFF runs daily at 04:30 and does the rest (#3905):

- It deletes expired sign-in links and sessions.
- It sends a warning mail to an account that nobody used for 23 months. A use after the mail cancels the deletion.
- It deletes an account that nobody used for 24 months, but only when the warning is at least 30 days old.
- It deletes a problem report 60 days after its last change, and a report whose event, act, promoter or venue is gone (#4399, #5603).

A use is a sign-in, or a visit with a live session. The session renewal moves `last_sign_in_at` at most once a day.

§6 of both notices states all four.

### 7.2 The Art. 13 checklist

The notice is structured against the twelve mandatory items. Omitting one is the usual defect, and it is invisible
without a list, so a test enforces it. `views/legal/__tests__/legalViews.spec.ts` runs the checklist **against each
language separately**, because a section missing from one version is invisible from the other.

The notice deliberately does **not** describe processing that does not happen: no cookie table, no consent withdrawal,
no analytics section. The aggregate counts are a paragraph of §2 in the notice, because they are not analytics (§7.3a). A notice describing imaginary processing is as inaccurate as one omitting real processing, and
generators produce exactly that (§7.8).

**The checklist is Art. 13, and most personal data here is Art. 14.** Art. 13 governs data collected from the person
reading the notice, which is the visitor and the server log. An artist's name is read from a venue's website, and that
artist never came here. The one item Art. 14 adds is Art. 14 (2) (f), the source of the data, and §4 carried it in
prose from the start. Since #279 it also names the article. It names the measure Art. 14 (5) (b) requires in place of
telling each person: this page is public. Nothing else in Art. 14 differs from what the checklist already enforces, so
the test stays keyed on Art. 13.

### 7.3 Artists are people

Event data is mostly not personal data. But **where a performing artist is a natural person, their name and their
billing in a line-up are**. The notice says so, and offers a removal route requiring no reason and no public
discussion. This is the most likely real complaint the site will ever receive.

The route covers an act's links too. A link that is removed in the admin API stays removed: `artist_link_refusal` stops
every import and every lookup from filling it again (#5564).

It also governs machine-readable output. Structured data describes performers as `PerformingGroup`, never `Person`. Of
the two types Google accepts, only one asserts that a named individual is a natural person.

### 7.3a What is processed, and about whom — the answer every processor form asks for

Written down here because it is asked repeatedly, and answered from memory otherwise. Hetzner's AVV asks for it as
tick-boxes, an Art. 30 record needs it as prose, and §5 of the notice is the same facts written for a visitor. **Three
documents, one set of facts.** The only way to notice when they stop agreeing is to keep the facts in one place and
derive the rest.

**This is also the scope actually declared in the Hetzner AVV.** The AVV was concluded on 2026-08-19 and amended on
2026-10-24 for account data (#3887) and on 2026-12-12 for donation notifications (#480). This section is therefore the record of what the contract covers, not merely an
analysis of what could have been declared. That has a consequence worth stating in advance. **Processing a category not listed below means the AVV needs revisiting, not just the notice.** A
contact form, a newsletter, or any stored email address or phone number would each do it. Updating the notice is the
change everyone remembers, and the contract behind it is the one nobody does.

**Anthropic is the second processor since 2026-09-08, and it is outside the EU.** The importer sends an event's
description to a machine-translation service, and the description names artists. The categories in the table below do
not change, so the Hetzner AVV needs no revisiting. What was missing was the second processor's own contract and its
disclosure, which is what [#1233](https://github.com/enorm-labs/event-junkie/issues/1233) found and closed:

- **The Art. 28 contract exists through the terms the API is used under.** Anthropic's Data Processing Addendum is
  incorporated into its Commercial Terms of Service, and accepting those accepts the DPA. Anthropic is the processor
  and we are the controller, which its own documentation states in terms.
- **The transfer rests on the standard contractual clauses**, which that DPA includes. Art. 46 (2) (c) is the
  provision, and §5 of the notice names it.
- **The same contract rules out training on the transmitted text.** The Commercial Terms state it as _"Anthropic may
  not train models on Customer Content from Services"_.
- **Three purposes, one processor.** Translation sends the description and the protected names. It also sends an
  ensemble's Wikipedia lead where only one wiki has it (#1861), and the lead can name the members. The data-quality check
  (#3241, ADR-041) sends the title, the subtitle and the description, and gets back suggestions that a person applies.
  For some music nights with no act, it also sends the stored flyer image with the title and the date (ADR-059). It never sends a flyer the site withholds.
  The Instagram drafts (ADR-048, ADR-049) send the caption and the images of a venue's post, the venue's name and the
  post's date. They get back drafted events that a person approves. A flyer can show a photograph of an identifiable
  person. Anthropic receives it under the same DPA as the caption, and it is not stored on either side of the call. The legal basis of the check and of the drafts is Art. 6 (1) (f): correct
  and complete event information. The categories in the table below do not change. The lead is an artist's
  `description`, which the personal master data row already lists, so the Hetzner AVV needs no revisiting (#3001).
- **Nothing else goes.** No log data, and nothing about a visitor. §4 and §5 of the notice say that too, because a
  reader cannot check it.

**Scaleway is the third processor since #3887, and it is in the EU** (ADR-054). The BFF sends the sign-in mail
through Scaleway Transactional Email, so Scaleway receives the recipient's address and the text of the mail.

- **The Art. 28 contract is Scaleway's DPA**, which its terms of service include. Scaleway SAS is in Paris, and the
  mail service runs in its EU region. There is no third-country transfer, so the notice needs no transfer mechanism.
- **The address is a new category for Hetzner too.** The account row in `accounts.account` stores it in the
  database at Hetzner. The table below lists it under contractual master data. The Hetzner AVV declares it since its amendment of 2026-10-24.
- **The client's IP address counts sign-in requests in memory only.** The BFF holds it per pod, for an hour at most,
  to limit links to 20 an hour from one client. It is written nowhere. The connection data row below covers it.
- **Scaleway also stores the encrypted copy of the backups** (#6298, ADR-062). It holds every category in the table
  below, because it is the whole database. Scaleway cannot read it: the node encrypts it before upload, and the key
  is on the node and with the operator. The bucket is in `fr-par`, under the same DPA, so there is still no
  third-country transfer.

**The browsers' push services receive data when a visitor turns notifications on** (ADR-055, #3894). The BFF sends
each notification to the push service the visitor's browser chose: Google, Mozilla, Apple or Microsoft. All four are US
companies.

- **What they receive:** the subscription endpoint, which identifies one browser, the time of each notification, and
  the BFF's address. The payload is encrypted for the browser (RFC 8291), so they cannot read the title or the link.
- **What Hetzner stores:** the endpoint and the browser's two keys in `accounts.push_subscription`. They are account
  data, in the contractual master data row below. The Hetzner AVV declares that category (checked 2026-10-27).
- **Each push service is a recipient, not a processor** (#6775). The browser maker runs the service for its own browser,
  on its own terms, and the visitor's browser picks it. Event Junkie neither chooses nor instructs it, and none of the
  four offers a DPA for push delivery.
- **The transfer basis is the EU-U.S. Data Privacy Framework for Google LLC and Microsoft Corporation** (Art. 45). Both
  are listed as active on the DPF list (checked 2026-12-17). The [DPF list](https://www.dataprivacyframework.gov/list) renders only in a browser: a
  plain fetch gets a script shell and finds no company. Check it in a browser, and search a known participant first to prove that the search works.
- **Apple and Mozilla are not on the DPF list, so their transfer rests on explicit consent** (Art. 49 (1) (a), #6775). The text
  sits beside "Turn on notifications" on the account page and names the risks: no adequacy decision, possible access by
  US authorities. It links to the notice, which adds the weaker remedies. It shows where the user agent suggests Firefox,
  Safari or iOS, and after any subscription the site had to undo. The click is the consent. A subscription at Mozilla
  or Apple made without the text shown, from the bell or a wrong guess, is undone before the BFF stores it. So no other path in the site reaches Mozilla or Apple. The BFF does not check this. Turning notifications off withdraws the consent and
  deletes the row. No consent time is stored: the row's `created_at` and the release that added the text are the record.
- **Four subscriptions predate the consent text** (on 2026-12-18, 3 Apple and 1 Mozilla, at most 3 accounts). They stay
  and are still sent to, without consent. The operator chose this over deleting them, and the notice does not mention them (2026-12-18). Art. 49 consent for a regular
  transfer is a point for the qualified opinion (#788).

**The header's bell stores what it announced to an account** (#4078). `accounts.notification` holds one row per account
and event: the follow that caused it, when it was made and when the visitor opened it. A change to an event the account
marked interested or going makes a row too, with what changed (#4045). A resolved problem report makes a row with no
event (#5308). It holds the page's kind and its name at the resolve, the outcome, and the operator's optional reply of at
most 500 characters. It is account data, in the contractual master data row below. No processor receives it. Each row is deleted after 30 days, read or not. The reminder on the day of a
marked event (#4253) is a push only and makes no row.

**A private calendar link shows an account's RSVPs to the calendar app that holds it** (#4023). `accounts.calendar_token`
holds one row per account: the link's secret, its SHA-256, and when it was made. The secret is stored so that "My
calendar" shows the address on every visit (#6771). A link made before that holds the hash alone. The feed answers to
the secret alone, without a session, so anyone who has the address reads the account's RSVPs. A leak of the database
would expose every stored address until its holder makes a new link. The holder makes a new link or turns it off on "My calendar", and the old address stops at once. The
row is account data, in the contractual master data row below, and goes with the account. **The calendar app's provider
receives the address and fetches it.** Google and Microsoft fetch from their own servers. The visitor chooses that
provider, as for a push service.

**"Report a problem" stores what an account says is wrong with an event, an act, a promoter or a venue** (#4399,
#5603). The button sits in the header row of every detail page. Signed out, it leads to sign-in (#5605), and every
signed-in account can report (#5604). The operator can withdraw it from an account that abuses the form
(`accounts.account.can_report`). An account holds at most 200 open reports. The operator can lift that cap for one account (`report_cap_exempt`), and does so only for their own.
`accounts.report` holds one row per account and page. A row holds the kind of page, the ticked problems, an optional note of at most 500 characters, and two dates. It also holds the page's public name, so a page removed by the fix still has a name in the note (#7097). The operator reads the reports through the importer's admin API. That API does not name the reporter. It shows only if the operator's own account filed a report. The importer's cluster Secret holds that account's id (#7615). The site shows them only to their holder, on the account page (#5308), and no processor receives them. Resolving a report deletes it and leaves the reporter a note under the bell with the outcome and the optional reply. A report that nobody resolves is deleted 60 days
after its last change. The basis is Art. 6 (1) (f): the interest in correct listings, which the reporter shares. The note
is free text, so the form asks only about the page.

**The operator picks events for the Instagram posts on the event page.** Only an account with `accounts.account.can_pick_posts` sees the button, and the operator sets that flag only
for their own account. `accounts.post_pick` holds the event and the date of the pick. It does not say which account picked, so a pick is not personal data.
The operator also sets "Our pick" on the event page (#7025). Only an account with `accounts.account.can_pick_featured` sees that button, set the same way.
The pick is `events.event.featured_until`, as from the admin app. It does not say which account set it.

**The BFF counts views and outbound clicks per event, and searches with no result, with no visitor in them** (#482).
The counts answer two questions: which events people want, and whether a ticket shop's affiliate programme pays (#480).

- **What is stored:** `counters.event_daily` holds one number per event, day and kind. A ticket or source click also
  holds the shop's host, for example `eventim.de`. `counters.daily` holds the searches with no result per day, without the term. It also holds the uses of four features per day: share, add to calendar, calendar subscribe and listen links (#6196). `counters.shop_monthly` holds the clicks per host and month, with no event.
- **What is not stored:** no IP address, no `User-Agent`, no cookie, no session, no account and no search term.
  `CountersTest` checks the columns of the schema and the log line. So two counts cannot be traced to one person.
- **How a click arrives:** the page sends `POST /api/events/{slug}/outbound?link=TICKET` as a beacon. The link itself
  goes straight to the shop. The BFF reads the host from the stored link, never from the request. A feature use
  arrives as `POST /api/counters/features?feature=SHARE`, which accepts only the four names.
- **Crawlers do not count.** The BFF reads the `User-Agent` once, in memory, and counts only a browser (`ClientKind`).
- **The access log shows the beacon** like any request, under the log data row below. Its query string holds only the
  link's kind.
- **Retention:** the BFF deletes the daily rows after 90 days, at 04:40 every day. The monthly totals per host stay,
  because they name no event and no person.

The counts are not personal data, so the categories in the table below do not change. They are still processing that
reads a request, so §2 of the notice describes them, with Art. 6 (1) (f) as the basis. If a count ever needs to know
that two views came from one person, this paragraph is wrong. Then it is analytics, and it must be decided again.

**MusicBrainz is a source, not a processor, and this is where that is decided so it is not asked again** (ADR-031,
[#1567](https://github.com/enorm-labs/event-junkie/issues/1567)). On a scheduled tick the importer sends every billed
artist's stage name as a search term to the MetaBrainz Foundation (California). It stores what came back: the verdict
and, on an exact match, the MusicBrainz id. A read-only lookup of a public database is not processing on our behalf.
MetaBrainz decides nothing for us and holds nothing of ours, and the name it receives is one it already publishes. So
there is no Art. 28 contract to conclude, and the Hetzner AVV is untouched. The warning above about a new category does
not fire either: the two columns sit under personal master data, in the row below. §4 of the notice names the lookup
and says that only the stage name is sent, because a reader cannot check that either.

**A venue's page is a second source of an act's links** ([#5564](https://github.com/enorm-labs/event-junkie/issues/5564)).
Some venues print an act's own Instagram, SoundCloud, Bandcamp, Spotify or Resident Advisor link beside its name. The
importer stores such a link when the page places it under that one act and the column is empty. The basis is Art. 6 (1)
(f), as for the line-up: the venue published the link to announce the act. The category is not new, because artist
profile and social URLs are in the table below. Nothing is sent to the linked site. A row that may belong to a
namesake takes no link, and [DATA_MODEL.md](DATA_MODEL.md) lists those rows. §4 of the notice names the source.

**A visitor's search for an act to watch goes to MusicBrainz too, and MusicBrainz stays a source**
([#5214](https://github.com/enorm-labs/event-junkie/issues/5214)). A signed-in visitor types a name, and the BFF sends it
to MusicBrainz as a search term. The request leaves from our server. It carries the term, the format, a limit and our
`User-Agent`. It carries no address, cookie or account of the visitor. So MetaBrainz cannot connect the term to a person.
The term is free text, and a visitor can type something other than an act's name. The risk is in our own logs, which
could connect the term to a session. So the BFF does not log the term. The access log masks the query string of
`/api/me/musicbrainz/artists`, and the client logs only the length of the term. The answers stay in memory for one day.
Nothing writes them to a disk. `MusicBrainzSearchTest` and `WatchFlowTest` check the headers and the log. If the BFF
starts to send something from the visitor, or logs the term with a session, this decision is wrong. Then MusicBrainz
receives visitor data, and this paragraph must be decided again. Once a month the BFF reads each watched id again, to
move a watch whose id MusicBrainz merged into another ([#5225](https://github.com/enorm-labs/event-junkie/issues/5225)).
That request carries the id, the format and our `User-Agent`, and nothing of an account. The watch itself is account
data in the row below. The notice paragraph "Acts, die hier noch nicht spielen" names the search.

**ListenBrainz is a source of the same kind, for the operator's picks only**
([#7491](https://github.com/enorm-labs/event-junkie/issues/7491)). Once a week the importer reads the listener count of
each act billed in the next 30 days. ListenBrainz is also run by the MetaBrainz Foundation, and its data is CC0. What
leaves the stack is the MusicBrainz id, never a name. The count is stored in the artist row and shown only in the admin
app and `post-picks.py`. No public route returns it. It sits under personal master data in the row below, which the
Hetzner AVV declares, so the AVV needs no change. Deezer's fan count is not read: Deezer's API terms forbid a local copy
of its metadata (§III.4). The notice paragraph after the Discogs sentence names ListenBrainz.

**The Wikimedia Foundation is a second source of the same kind** (ADR-031 step C,
[#1568](https://github.com/enorm-labs/event-junkie/issues/1568)). For an exact match the importer reads the artist's
MusicBrainz entity once. Where the entity links a Wikidata item, the importer asks Wikidata for that item's picture.
It then asks Wikimedia Commons for the file's licence and credit. What leaves the stack is a MusicBrainz id and a
Wikidata id. Neither names a person on its own. What arrives follows the rule of the venue photographs in the row
below. The picture, its author, its licence and its source page are stored together, or none of them. The birth date
and birthplace MusicBrainz publishes for a person are not read. The founding date and place of a group are, and a CHECK
constraint keeps the two apart. The second sentence of the notice paragraph names both sources.

**Wikidata also gives an artist's occupation, and one flag of it is stored** (ADR-039,
[#2314](https://github.com/enorm-labs/event-junkie/issues/2314)). For an exact match with a Wikidata link, the
importer reads the item's occupations. It stores only `comedian`: true when one of them is comedian, stand-up comedian or
cabaret performer. The flag types a night as comedy when the venue gives no category. What leaves the stack is the
Wikidata id, as for the picture. A stage occupation is a public, professional fact, and it is personal master data in
the row below. The notice paragraph names it after the Wikipedia sentence.

**An act without an exact match can take the same flag by its name** (ADR-063,
[#5733](https://github.com/enorm-labs/event-junkie/issues/5733)). It must headline a night that its venue gives no
category. The importer searches Wikidata for the name, among people with a comedy occupation. It stores only
`comedian` and the time of the search, never the item it found. What leaves the stack is the stage name, as for
MusicBrainz. The notice paragraph names the search after the comedian sentence.

**Wikidata also gives an artist's genres, and their item ids are stored** (ADR-060,
[#5222](https://github.com/enorm-labs/event-junkie/issues/5222)). For an exact match with a Wikidata link, the
importer reads the item's genres (P136). It stores the item ids in `wikidata_genres`. An event that no other rule tags
takes the mapped genres of its billed acts. What leaves the stack is the Wikidata id, as for the picture. A musical genre
is a public, professional fact, and it is personal master data in the row below. The notice paragraph names it after
the comedian sentence.

**Wikipedia is the same source again, for an ensemble's description** (ADR-031 step C+,
[#1837](https://github.com/enorm-labs/event-junkie/issues/1837)). This applies to a group, an orchestra or a choir
with an exact match and no description. The importer asks Wikidata for the item's German and English article titles. It then asks
Wikipedia for the lead of each article. What leaves the stack is a Wikidata id and the article titles. The leads are stored
in `description` and `description_alt`, each with its credit and licence (CC BY-SA 4.0). Both are the `description`
that the row below already lists. Where only one wiki has an article, the importer machine-translates that lead into
`description_alt` (#1861). The translation is an adaptation under CC BY-SA 4.0, so its credit names the original and
says that a machine translated it. A person gets no lead,
because the first sentence of a person's article is a birth date and a birthplace. A lead that contains birth data is
refused on an ensemble too. A lead often names the members of the band. Those names are published stage credits, and
the removal route in §7.3 covers them with the description. The third sentence of the notice paragraph names the source.

**Discogs is a second source of the same kind** (ADR-035, [#2026](https://github.com/enorm-labs/event-junkie/issues/2026)).
The importer asks Discogs only about an artist that MusicBrainz does not know. It sends the stage name as a search term
to Zink Media, LLC (Oregon, USA). On an exact match it also asks for that Discogs artist's release years, by the Discogs
id (#2054). It stores the verdict and, on an exact match, the Discogs id and the page link. A
read-only lookup of a public database is not processing on our behalf, for the reason given above for MusicBrainz. So
there is no Art. 28 contract to conclude, and the Hetzner AVV is untouched. The Discogs API terms forbid storing more,
and nothing more is stored. The fourth sentence of the notice paragraph names the source.

**sisy.fan is a source of the same kind** (ADR-036, [#2187](https://github.com/enorm-labs/event-junkie/issues/2187)).
The Sisyphos importer reads the fan-run timetable at sisy.fan on weekends. It takes the line-up, the floors and the set
times of each Sisyphos weekend. Nothing leaves the stack but the page request, and that request carries no personal data.
So it is not processing on our behalf, there is no Art. 28 contract to conclude, and the Hetzner AVV is untouched. The
developer of the site allows the use on two conditions: a credit beside the line-up, and few requests. The notice names
the source in a paragraph of its own, after the MusicBrainz paragraph.

**Meta's Business Discovery is a source of the same kind** (ADR-048, [#3366](https://github.com/enorm-labs/event-junkie/issues/3366)).
For a venue with no website of its own, the importer reads the recent posts of the venue's Instagram business account.
It reads them through the Graph API as our own business account, `eventjunkie.berlin`. It reads the text, the link,
the date and the images of a post (ADR-049). The request carries the venue's public handle and our token, and no personal
data. Meta Platforms Ireland Ltd. decides nothing for us and holds nothing of ours, so this is not processing on our
behalf. There is no Art. 28 contract to conclude, and the Hetzner AVV is untouched. A caption can name people who are
not artists: a host, a designer, a caterer. Those names are public credits in a venue's promotional text, the same kind
of text as an event's `description`. **The caption and the text the model reads off the images stay only until a person
judges the draft, and 14 days at most.** CHECK constraints keep both on unjudged drafts only.
The importer holds an image in memory for one model call and then drops it. No image is stored, so the Image files row
below does not change. No caption and no image reaches the site. The
event links the post. The notice names the source in a paragraph of its own, after the sisy.fan paragraph, and names
the captions under Anthropic in §5.

**The comments on our own Instagram posts are counted, not stored.** `scripts/post-publish.py comments` runs on the operator's computer. It reads the
comments of the last posts through the Graph API, and prints a number and the link of the post. It prints and stores no name and no text.

**Brave Search is a recipient of the act names that operator tooling searches for** ([#7590](https://github.com/enorm-labs/event-junkie/issues/7590)).
To find an act's Instagram account, an agent session on the operator's computer searches the web through the Brave Search API
(`/admin-review`'s "An act's Instagram"). The search term is the act's public stage name with `instagram.com`, `dj` or `berlin`. The request
goes to Brave Software, Inc. (USA) with our API key. It carries no visitor data. Brave decides for itself what it keeps of a query, under its own
API terms. A web search for a published name is not processing on our behalf, for the reason given above for MusicBrainz. So there is no Art. 28
contract to conclude, the categories in the table below do not change, and the Hetzner AVV is untouched. **The privacy notice does not
name Brave.** The search is operator tooling, not part of the running application, and it is the same as the operator searching a name by hand.

**The Deutscher Wetterdienst is a source of the same kind** (ADR-057, [#2726](https://github.com/enorm-labs/event-junkie/issues/2726)).
Every six hours the BFF reads the MOSMIX forecast file of station 10384 from `opendata.dwd.de`. The request is a GET
for a fixed URL. It carries no visitor data and no personal data, and the visitor's browser never contacts the DWD. What
arrives is a weather forecast, which names nobody. The BFF holds it in memory and stores nothing. So this is not processing
on our behalf, there is no Art. 28 contract to conclude, and the Hetzner AVV is untouched. The privacy notice does not
change, because no personal data goes to the DWD or comes from it. The DWD asks for a credit, and `/legal/notices` gives it
in both languages: "Datenbasis: Deutscher Wetterdienst".

**The role mailboxes hold email, and the Hetzner AVV covers them.** `hello@`, `security@` and `alerts@` are mailboxes
on Hetzner Webhosting S, under the same Hetzner account as the servers ([`ops/EMAIL.md`](ops/EMAIL.md)). The AVV is
account-level, so the mailboxes add no processor. A mailbox holds the sender's address, the message and whatever the
sender writes into it. That can be an Art. 15 request, a Code of Conduct report or a security disclosure. The category
is communication data, in the table below. The data subjects are the people who write to us, in the first row of the
second table. **A mail is kept until its request is dealt with, and deleted one year after that at the latest.** The
year covers follow-up questions about the same request. §5 of the notice states the period. Nothing deletes a mail
automatically, so the period holds only while the maintainer deletes by hand.

**`hello@` and `security@` have no forward, and `alerts@` has one.** The maintainer reads the first two over IMAP from
Hetzner. A forward to a personal Gmail account would give the mail to Google under its consumer terms. Those terms are
not an Art. 28 contract, and Gmail stores mail outside the EU. So both forwards were removed before go-live.
`alerts@` keeps its forward, because OpenObserve is its only sender and an alert mail names a rule and a cluster, not a
person. **A forward from `hello@` or `security@` to any provider other than Hetzner is a new recipient.** It needs a
row in §5 of the notice first ([`ops/EMAIL.md`](ops/EMAIL.md) §4 step 7).

**Categories of personal data**, mapped to the vocabulary these forms use:

| Category                        | Applies                        | What it actually is here                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                            |
| ------------------------------- | ------------------------------ | --------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| **Personal master data**        | **yes**                        | Artist names, and each artist's `description`, `imageUrl`, ten profile links, its type, an ensemble's founding date and place, its country, `musicbrainzId`, `discogsId`, both verdicts, the ListenBrainz listener count with its read time (#7491, admin only), the comedian flag and the Wikidata genres (ADR-031, ADR-035, ADR-039, ADR-060). The largest category by far; see §7.3 for why it counts                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                            |
| **Image files**                 | **yes**                        | Copies of the images venues, promoters and artists publish, and of venue photographs and promoter logos from open archives (#1275, #5177), stored in `event-junkie-images` at Hetzner (ADR-019, #833). An artist photograph shows an identifiable person, so this is personal data in its own right                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                 |
| **Communication data**          | **yes — mailboxes and URLs**   | Mail to the role mailboxes: the sender's address and the message (see below). No phone numbers. Artist profile and social URLs, a venue's Instagram and Facebook URLs (#2839), and a promoter's Instagram URL. Declared before the mailboxes existed, so no AVV change                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                              |
| **Contractual master data**     | **yes — since #3887**          | An account: the e-mail address, the language, the creation date, the last use, what it follows (#3889), the recurring nights it follows by venue and title (#6935), its saved searches with the name the holder gives each (#3890), the acts it watches by MusicBrainz id with the name MusicBrainz gives each, until the act has an artist row (#5214), the events it marks interested or going (#3892), per browser with notifications on its push subscription (#3894), the new dates, the changes to its marked events and the answers to its resolved reports the header's bell announced to it, with when each was opened, kept 30 days (#4078, #4045, #5308), the "Changes to my plans" switch (#4045), the "Reminders on the day" switch (#4253), its open problem reports on events, acts, promoters and venues with the ticked problems and an optional note, kept until resolved and at most 60 days (#4399, #5603, Art. 6 (1) (f), see §7.3a), per passkey its public key, credential id, counter, name and two dates (#3888), and per session its start, last use and expiry. The link and the session token are stored as hashes. The account terms are the contract (Art. 6 (1) (b)) |
| **Log data**                    | **yes**                        | Timestamp, requested path with its query string (a search term, the filters), HTTP status, bytes transferred, referrer, browser and OS. **No IP address** since §7.5 was settled on 2026-08-19. Retention is a size bound, not a period — see §7.5.1                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                |
| **Connection data**             | **yes, transient only**        | The visitor's IP address, held in memory by Traefik's per-source rate limiter until two seconds after its last request and written nowhere (#268). The BFF holds it in memory for an hour at most to limit sign-in links (#3887). Declared for the same reason log data was — see below and §7.5.1                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                  |
| Contract, invoicing and payment | **yes — donations, mail only** | Payment notices in the `hello@` mailbox. Stripe's can carry the donor's e-mail address and the amount, and Ko-fi's carries a transaction ID (§8.4). No payment is processed on our systems. The Hetzner AVV declares the category and donors as data subjects since its amendment of 2026-12-12                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                     |

**Log data was declared even though §7.5 is open**, and the reasoning generalises. A processor agreement should cover
the maximum that might be processed. Narrowing it later is trivial, and discovering that something was processed
outside its scope is not.

**Categories of data subject**, which is where this project is unusual:

| Who                                                        | Applies                                |                                                                                                                                                                                    |
| ---------------------------------------------------------- | -------------------------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Customers and interested parties                           | **yes**                                | Site visitors, account holders, and anyone who writes to a role mailbox. Nothing is sold, so they are _Interessenten_ rather than customers, but that is the box these forms offer |
| Employees                                                  | no                                     | There are none                                                                                                                                                                     |
| **Artists and promoters named in the imported event data** | **yes — and it must be added by hand** | Neither customers nor employees, and **the largest group of data subjects in the system**. A form filled in with only the two standard boxes would omit almost everyone            |

That last row is the one to get right. The personal data here is overwhelmingly about **third parties whose names
were published by venues**, not about anyone who ever visited the site. That is also why §7.3's removal route matters
more than a contact form would.

**Event-data retention is a criterion, not a period, and §4 of the notice states it (#769).** Past events are kept for
as long as the calendar operates. Nothing deletes them by age, and #350's housekeeping policy does not change that.
Art. 13 (2) (a) accepts the criteria used to determine the period in place of a duration, which is what this is.
Erasure is on objection under Art. 21, with no reason required — the same route §7.3 already offers. Decided in #362,
jointly with the archive: keeping past events reachable is deciding not to delete them.

**An artist row that no event bills is deleted.** A daily pass in the importer deletes it once the row is a day old
(#350). Such a row holds no event history, so this deletes personal data and keeps none longer. The pass keeps a row
with an exact MusicBrainz match or a profile, because that row names a real act that the next billing reuses.
A second daily pass deletes a promoter row that no event credits, by the same one-day rule (#2653). It keeps a row
with a description or an image. Its log line names the slugs it deletes.

**A stored image is a different question from a stored URL, and the row above is new because of it.** Until ADR-019
the site embedded the venue's URL and held no file. It now downloads the file and keeps it, which is a reproduction
under § 16 UrhG and a processing operation under the DSGVO. Two consequences follow.

- **The bucket is inside the AVV scope, and it is a third one.** `event-junkie-images` sits beside `event-junkie-o2`
  and `event-junkie-backups` under the Hetzner contract of 2026-08-19. It adds no processor, which is what
  [ADR-019](adr/ADR-019_VENUE_IMAGE_DELIVERY.md) weighed. It is a new bucket all the same.
- **Erasure has to reach the file, not only the row.** A database row deletes its own image and an object does not.
  The takedown route in `SCRAPING_POSITION.md` §5 deletes the objects, and an orphan sweep finds what nothing
  references. Art. 17 is answerable here only because that endpoint exists.
- **An artist photograph is erased through §7.3, not through the venue opt-out.** An artist plays many venues. The
  takedown deliberately covers a venue's own image and its events' images, and stops there. Deleting a performer's
  photograph on one venue's request would remove it from every other listing.
- **An artist description from Wikipedia is erased through §7.3 too, with the member names in it.** Deleting the text
  clears its credit and the lead in the other language. An edit through the admin API does the same, so a person's
  own text never carries Wikipedia's credit.
- **A venue photograph from an open archive answers to its photographer.** 43 of the 86 venue images come from
  Wikimedia Commons or Flickr (#1275). The venue neither took nor published them, so a request to remove one reaches
  us from the photographer. The credit under each picture names that person and links the original.
- **A promoter logo comes from Wikimedia Commons, in the public domain** (#5177). It shows no person. Its credit names
  the author Commons states, or the promoter where Commons states none, and links the file.

**`images.serving.enabled` is a published claim, the way `ZO_COMPACT_DATA_RETENTION_DAYS` is.** With it on, the API
hands out our own URL and the visitor's browser contacts no venue. §5 of the notice says so, and `legalViews.spec.ts`
pins the sentence. With it off the API hands out the venue's own URL, and every card is a third-party request. That
sentence is then false, so **turning it off is a notice change rather than a rollback.** Production served its own
images from 2026-08-30. The notice went on warning about venue requests until #279 — a warning about a request the
browser could not make.

**The images carry no retention period either**, for the same reason event data carries none. They live as long as the
event they belong to. What removes one is an objection, a venue opting out, or the sweep finding that nothing
references it.

**Two places this has to stay in step.** The backups in Hetzner Object Storage hold the same database. So does their encrypted copy at Scaleway. Both carry the same categories rather than being a separate question. And a processor's sub-processor annex is worth reading
against §5. If any of them sits outside the EU for a service in use, the notice's "no third-country transfer" sentence
stops being true.

**Backup retention is two numbers, and the notice states both (#586).** A nightly `wal-g` sweep on the node deletes at
**30 days**. A lifecycle rule on the bucket deletes at **35**, regardless of whether anything of ours is running. The
gap is not slack. The sweep uses `delete before FIND_FULL`, which deliberately keeps a backup older than the window
whenever the rest of the window depends on it. A bucket rule set at exactly 30 would therefore break the restore chain
rather than enforce the promise. Before #586 only the sweep existed, which meant the stated period held only while the
node did. That is the defect §7.5 names for log retention, one system over. **If either number moves, both notices
state them and both must move with it.** The copy at Scaleway has no sweep. Its own bucket rules delete a copied backup
at **35** days, and a compliance lock keeps it for the first 30 (`infra/bootstrap/offsite.tf`). The notice states the
35 for the copy too.

### 7.4 Device storage — `localStorage`, not just cookies

Until a visitor opens the sign-in page, the site sets **no cookies**. It stores exactly three keys: **`theme`** (`App.vue`), **`locale`**
(`i18n/locales.ts`) and **`view`** (`composables/useCompactView.ts`). § 25 TDDDG covers _storage on terminal
equipment_, not cookies specifically. Each item is strictly necessary for a setting the visitor chose, so § 25 (2) 2
applies and **no consent banner is required**.

**The sign-in adds two cookies** (#3887). Both are strictly necessary for a service the visitor asked
for, so § 25 (2) 2 applies to them too.

- **`XSRF-TOKEN`** holds the CSRF token. Only `GET /api/auth/csrf` sets it. For a visitor who is signed out, only the
  sign-in page and the link page call that endpoint. Every other caller acts for a signed-in visitor. The cookie expires
  after 30 days, so a visitor who leaves the sign-in page without a sign-in keeps it (#4036).
- **`__Host-ej_session`** identifies the session. The sign-in sets it, and it expires 30 days after its last use.
  Signing out deletes it.

**A passkey is not our storage** (#3888). The visitor's device or password manager makes and keeps it, on the visitor's
own action on the account page. The site writes nothing to the device for it. The BFF stores only the public half
(§7.3a).

The BFF sets both cookies, so `storedKeys.spec.ts` cannot see them. `legalViews.spec.ts` pins both names in both notices. The
names are in `SessionSecurityContextRepository.kt` and `AccountSecurityConfiguration.kt`.

**The notice fell behind the code twice.** It said "exactly one" while the site wrote `locale`, and "exactly two" for
eleven days after the compact view added `view`. A test that pins names in the notice cannot see a new key in the
code. `storedKeys.spec.ts` therefore reads every `localStorage.setItem` key from `src/` and requires it in both
notices, and `legalViews.spec.ts` pins the count the prose states.

That is a property worth defending deliberately. The first non-essential stored item makes a banner mandatory. It is a
product decision, not an implementation detail, so escalate rather than implement.

### 7.4a Location — measured in the browser, never sent

"Near me" on the events map (#358) and on the venues map uses the visitor's position. The
Christmas markets page uses it for "Nearest first" (#5010). The position stays in the browser. The design keeps it there,
so that the notice can say so.

- **The browser asks, on a click only.** `useLocation.ts` calls the Geolocation API when the visitor chooses "Use my
  location". The browser's own prompt is the consent. Nothing asks on page load.
- **The distance is computed on the device.** The events map loads `/events/calendar`, and the venues map loads `/venues`.
  The Christmas markets page loads `/events?feature=christmas-market`. Each response is the same for every
  visitor. `lib/mapPins.ts` and `lib/christmasMarkets.ts` filter and sort them by distance in the browser. The
  markets page puts only `sort=distance` in the URL.
- **The position goes nowhere.** It is not in a request, a URL, a log or `localStorage`. It is held in memory and goes
  when the page reloads.
- **The header allows it for this origin only.** The chart's `permissionsPolicy` sets `geolocation=(self)`.

**Two designs were rejected for this reason.** A BFF parameter such as `near=lat,lng` puts a precise position into
access logs and response-cache keys. A list of the venue slugs within the radius is a coarse position too.

**If distance moves to the server, this section and §3 of both notices become false.** `legalViews.spec.ts` pins the
notice's claim, but no test can see where the code sends the position. Read this section in the review of such a change.

### 7.4b Push notifications — a service worker on request only

Web Push (ADR-055, #3894) needs a service worker, which is storage on terminal equipment under § 25 TDDDG. It exists
only in a browser where the visitor pressed "Turn on notifications". A bell rung in a browser without a subscription also asks for the permission, and the worker exists once the visitor allows it (#6784).

- **Registered on a click only.** `usePush.ts` registers `/push-sw.js` after the browser's own permission prompt. No
  page registers it on load.
- **It controls no page.** Its scope is `/push/`, where no page lives. It has no `fetch` handler and stores nothing.
- **It goes with the switch.** "Turn off notifications" unsubscribes and unregisters it.
- **§ 25 (2) 2 TDDDG, strictly necessary.** The worker and the browser's subscription serve only the notifications the
  visitor asked for. Both notices say so in §3.

**If the worker ever caches or registers on load, this section and §3 of both notices become false**, and #2727's
offline question opens again.

### 7.5 Logging

> Log data is declared to processors as in scope regardless of how this lands — see §7.3a. A processor agreement
> should cover the maximum that might be processed. Narrowing it later is trivial, and discovering something was
> processed outside its scope is not.

#### 7.5.1 The four decisions, and their answers

The notice must state truthfully which logs hold personal data, what is in them, and for how long. All four were open
until 2026-08-19. They were closed by **reading the running system rather than the configuration**. A k3d rehearsal,
requests driven through the real ingress, and the resulting log lines read out of the pods.

| #   | Decision                                                | Answer                                                                                                                         |
| --- | ------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------ |
| 1   | Do Traefik and the nginx container log real client IPs? | **Traefik: no, it logs 4xx only, with every address field dropped.** **nginx: it logged an address field, and no longer does** |
| 2   | Is any logged IP truncated?                             | **Moot — none is logged.** Truncation was rejected as the weaker lever                                                         |
| 3   | What is the retention period per stream?                | **14 days** for each stream with visitor data; a size bound on the node, which usually bites first                             |
| 4   | Where is retention actually enforced?                   | The kubelet on the node, and OpenObserve's compactor in **both** clusters (#271, #880)                                         |

**On 1 — the mechanism was not the one this section predicted, and the difference matters.** The earlier text reasoned
that removing Cloudflare left no proxy between visitor and origin, so nginx would write real addresses from the first
request. Traefik is still a proxy, so `$remote_addr` was never the visitor. It was Traefik's own pod address. The leak
was one field further along. **The base image's default `main` log format ends with `"$http_x_forwarded_for"`.**
Traefik populates X-Forwarded-For with the immediate client, which on the public internet is the visitor. Observed
directly:

```
10.42.1.5 - - [19/Aug/2026:19:54:32 +0000] "GET / HTTP/1.1" 200 1212 "-" "curl/8.7.1" "10.42.1.1"
└─ Traefik, not the visitor                                                           └─ the visitor
```

That distinction is worth keeping because it changes the fix. A proxy-shaped problem would be solved by trusting or
not trusting a header. This one is solved by choosing a log format. `events-frontend/docker/nginx.conf` now defines
`ej_no_ip` — time, request, status, bytes, referrer, user agent — and drops `$remote_addr` as well as X-Forwarded-For.
`$remote_addr` is harmless only while a proxy sits in front, which is a property of the topology rather than of the
file. Logging no address is the version that stays true if that changes. **Verified after the change: zero IP
addresses in the pod's entire log stream.**

**The meta-injection sidecar (#287, ADR-014) changes none of this.** It is a second process in the same frontend pod.
It fills the head of `index.html` for a detail page before the response leaves the cluster. The check the ADR asked
for is this paragraph. It runs on the same German infrastructure. There is no new processor and nothing for §5 to
name. It makes one request to the BFF per page, inside the namespace. That request carries no header from the
visitor's request: no address, no user agent, no cookie. Before it proxies to the sidecar, nginx clears
`X-Forwarded-For` and `X-Real-IP`. The visitor's address therefore never enters that process. The sidecar writes no per-request
log line of its own. What the visitor sends and what is stored about them are exactly what they were.

**One sentence above is wrong, and #268 measured it.** It claims X-Forwarded-For holds the visitor on the public
internet. That was reasoning, not an observation. k3s exposes Traefik through ServiceLB. Its `klipper-lb` container
installs `iptables -t nat -I POSTROUTING -d <clusterIP> -j MASQUERADE`, read out of the `svclb-traefik` pod's own
startup log on both clusters. Every packet is rewritten before Traefik reads it. Traefik's peer is therefore the
`svclb` pod for every visitor, and X-Forwarded-For inherits that address. The `10.42.1.1` annotated above as "the
visitor" was the load balancer.

**Both clusters now carry a real visitor address, and it took two attempts to get there (#1013).**
`externalTrafficPolicy: Local` was the documented fix and was not enough. The controller did aim klipper-lb at the
node and its NodePort. Its container still installed the MASQUERADE, so the source was rewritten before the packet
arrived. What worked is a **hostPort** on Traefik, with the Service dropped to `ClusterIP`. That removes ServiceLB
from the path.

**Measured rather than inferred.** Traefik's access log was turned on for one request on staging, and removed the same
day. It recorded `"ClientHost":"10.10.1.2"`, the operator's own tunnel address. Production followed once staging held.

**One thing had to move with it, and it is not optional.** A hostPort and the chart's default rolling update cannot
both work on a single node. `maxUnavailable: 0` starts the replacement before stopping the old pod, and it cannot
schedule while the old one holds the ports. On staging that wedged Traefik behind a site still answering, so nothing
complained. `updateStrategy: Recreate` is what avoids it, at the cost of an ingress gap on every Traefik change.

**That makes this section's conclusion stronger, and changes nothing in the notice.** The address field nginx used to
write held a cluster address rather than a visitor's. Less was logged than this section feared. The decision stands for
the reason it already gave: a log format that writes no address survives the topology changing. **Do not read this as
permission to write the field again.** X-Forwarded-For carries a real visitor address on both clusters now. So
`ej_no_ip` is the only thing keeping the claim true, and it has no second line of defence behind it.

**A second consequence, and it is a processing operation rather than a logging one (#268).** Now that Traefik sees the
visitor's address, its per-source rate limit works, and it is on in both clusters. That means Traefik **holds a
visitor's IP address in memory**. It is a counter in a token bucket, keyed on that address. Traefik drops the bucket two seconds after the address's last
request, at a limit of one request a second or more.
Nothing writes it. It reaches no log, no stream in OpenObserve, and no disk. Every claim this section makes about
logging therefore stands word for word.

**Traefik's access log is on for 4xx answers only, and it writes no address (#6640).** Without it, nobody can say who
sent a flood of 404s that Traefik answers itself. `traefik-host-ports.yaml` on each cluster sets it. The rules are:

1. Only a status from 400 to 499 writes a line.
2. `ClientAddr`, `ClientHost`, `ClientPort` and `ClientUsername` are dropped.
3. Every request header is dropped except `User-Agent`. So `X-Forwarded-For` never reaches the line.
4. The query string is dropped, because it can carry a search term.

A line keeps the time, method, host, path, status, size, duration and user agent. That is the same set the nginx
format `ej_no_ip` keeps, less the referrer. **Verified on Traefik 3.7.19 with these flags:** a request with
`X-Forwarded-For` and a query wrote neither. The lines go to the `default` stream and are kept 14 days, as row 3 says.
The notice's § 2 already names these fields and says no address is written, so it does not change.

**"Not logged" and "not processed" are different claims, and the notice states both.** A transient in-memory counter
keyed on an IP address is still processing under Art. 4 (2), on Art. 6 (1) (f), for the purpose of keeping the service
available. §2 of the notice names it under "Rate limit", beside the log data, and the BFF's sign-in counter has its own
paragraph. The notice gives no number of requests and no exact duration. Both are configuration, and a number in the
notice becomes false when the configuration changes. **If the limiter ever writes the address, or keeps it for longer
than a few seconds, the notice changes with it.**

**Rows 3 and 4 changed on 2026-09-02: the duration is now real, and the notice states it (#278).** This section used
to end by forbidding a number of days until OpenObserve's retention policy existed. It exists. #271 shipped it and
**#880 gave production the same stack on 2026-08-31**, so both clusters run `ZO_COMPACT_DATA_RETENTION_DAYS: "14"`.

**Both bounds are real, and the notice states both.** The collector's `filelog` agent reads every container's stdout
and stderr from `/var/log`, so nginx's access log reaches OpenObserve like everything else. On the node the kubelet
rotates by volume, and a line often disappears sooner. In the log store nothing survives 14 days. Art. 13 (2) (a)
needs the maximum, so the notice leads with 14 days. The rotation comes second.

**`ZO_COMPACT_DATA_RETENTION_DAYS` is a published claim.** Its own comment in `openobserve.yaml` says so. Change it
without changing the privacy notice and the notice becomes false. `legalViews.spec.ts` asserts the number in both
languages, so the two cannot drift apart quietly.

**A rebuild must not leave the old instance's files behind (#4302).** The compactor deletes only what its own file
list names, and a rebuilt instance starts with an empty one. So each new instance writes under a new bucket prefix.
A `retire-*` lifecycle rule then expires the old prefix 14 days after its last write. The 90-day backstop does not
keep the promise on its own. OPENOBSERVE.md § Changing the prefix has the steps.

**One stream keeps its rows longer, and it holds no personal data.** On both clusters, `smoke_test` keeps the results of
the post-deploy smoke test for 60 days (#2393).
The rows hold k6 metrics and check names. The collector sends a record there only when its container is `smoke-test`
and its namespace is `event-junkie`. Thus no visitor log line can get into it. Only a stream like this one can have a
retention above 14 days. `deploy/streams/streams.json` lists each of these streams, and this paragraph names each one.

**The trap this replaces, recorded because it nearly shipped.** #877's body says production does not run OpenObserve.
That was true when written, and #880 closed it a day later. Reading the issue instead of the tree gave a notice that
claimed no fixed period. That is a second false retention statement in place of the first.

**On 3 and 4 — the node's bound is a size, and it must not be rounded into a duration.** `k3s.sh` sets
`container-log-max-size=10Mi` and `container-log-max-files=3`. That is a bound but not a period. The 14 days come from
OpenObserve alone.

**Two caveats on that, both load-bearing:**

- **The kubelet limits reach a node only when it is provisioned**, because they are cloud-init. Both nodes were
  provisioned after the change: staging was rebuilt on 2026-08-21, and production was created after it. A node edited by
  hand instead of rebuilt does not get them.
- The `10Mi × 3` figures are reasoned, not measured. The number to revisit is **the duration they buy** under real traffic.

What is settled and must not drift:

- **The Spring applications log no IP addresses.** `RequestLoggingFilter` logs `METHOD /path?query -> status (Nms)`. An observation on
  2026-08-19 confirmed this, not only a reading of the code. **Never add the client IP to it.** The query string is part of the line. It holds what a visitor types into the search, and a
  name is possible. The notice declares it in §2, in both languages. The filter masks the query of two routes. The first is `/api/me/musicbrainz/artists` (#5214).
  Its term goes to MusicBrainz. A signed-in line beside it could connect the term to a session. The second is
  `/api/calendar/rsvps.ics` (#4023), because its query holds the calendar link's secret. Traefik's access log drops every query parameter. nginx's request line and referrer carry a query string too.
  The line also carries `clientKind` (#4783): `browser`, `none`, or a crawler's own name
  without its version. It is read from the user agent, which the notice already declares as browser and OS. The full user agent is not logged.
- **nginx's access log must never regain an address field.** `ej_no_ip` exists to be the thing that is edited, and
  the base image's `main` format is what it overrides. A future base-image bump that changed `main` would now be inert
  here, which is the point of defining our own.
- **Do not claim server logs contain no personal data** if any address is ever reintroduced. A dynamic IP held by the
  operator of an online service is personal data — _Breyer_ (C-582/14). Today the claim is available because no
  address is logged. It is a consequence of a decision, not a permanent property.
- **The retention period in the notice must be the one actually configured.** A stated period that rotation does not
  enforce is a worse defect than a longer honest one. That is exactly the defect that existed here until this issue.

### 7.6 The disclaimer

Two registers, deliberately not literal translations of each other:

<!-- ste-lint: allow the published wording of the disclaimer, quoted verbatim in both languages -->

- **Footer** (brand voice): _"Event data is aggregated from public sources and provided without warranty. Always
  check with the venue before you go."_ / _"Die Event-Daten stammen aus öffentlichen Quellen, alle Angaben ohne
  Gewähr. Frag im Zweifel bei der Location nach, bevor du losziehst."_
- **Imprint** (formal): _"…provided without warranty as to accuracy, completeness or timeliness."_ / _"Alle Angaben
  erfolgen ohne Gewähr für Richtigkeit, Vollständigkeit und Aktualität."_

Treat these as a translation unit, not a legal constant: translate from intent, never word for word.

**These two registers are the whole answer. There is no Terms of Use page** (#478). A visitor who never registers agrees
to nothing, so terms would bind nobody. A third copy of the disclaimer would be drift risk, not protection. The
database-maker's right (§§ 87a ff. UrhG) applies whether or not a page claims it. What limits bulk access is rate
limiting (#268) and `robots.txt`, not a document.

**Accounts did not change that** (#398). An account is free, and it holds nothing a visitor publishes. Its follows,
saved searches and RSVPs only arrange public event data for its holder. A problem report (#4399) goes only to the operator,
and the site never shows it. A push goes out only after two opt-ins: the
browser's permission and the bell. For a change to a marked event or for its day, the RSVP is the second opt-in
(#4045, #4253). The holder
turns it off in the browser or on the account page. It names a new date, a change or the day's events, and links to it. It carries no advertising, and §7.4b and the privacy notice say what it holds. The contract
behind Art. 6 (1) (b) exists without written terms, and the statutory rules govern it. Terms would add a consent step
at sign-up, and every later change would need fresh consent.

**Terms of Use become necessary with any of these:**

- content that a visitor publishes on the site (#399)
- a paid feature that visitors buy on the site. The partner API (#5337) is paid, but each partner signs [PARTNER_API_AGREEMENT.md](PARTNER_API_AGREEMENT.md), so it does not trigger this
- mail that the site sends on its own schedule, such as the digest (#3891)

### 7.7 Keeping the notice true

A privacy notice describes what the system _actually does_, so it becomes false the moment the system changes. The
change that breaks it is rarely labelled "privacy work". The standing list of triggers lives in
**[`AGENTS.md`](../AGENTS.md)**, with a checkbox in the PR template. Both are part of the mechanism, not documentation
about it.

The review date on the privacy page (`LAST_REVIEWED` in `lib/legal.ts`) is the visible half. An undated notice cannot
be audited.

### 7.8 DSGVO generator — as a cross-check, not a source

Running the German notice past a generator such as [datenschutz-generator.de](https://datenschutz-generator.de/) is
worthwhile _as a second opinion_. The German it produces is the idiom a German reader expects. It is **not** a
substitute for the notice being written from what the system does. A generator emits boilerplate for processing you do
not perform, which §7.2 rules out.

**Run twice.** The first run, on 2026-09-03, compared against the generator's own published output and its own Art. 13
checklist. Nothing of ours was entered. The second, on 2026-09-09, filled the form with the imprint details the site
already publishes. Every input and module is in
[docs/legal-review/GENERATOR_INPUT.md](legal-review/GENERATOR_INPUT.md). The run can be repeated from it. The free version does not finish generating in an automated browser session. The
output text is therefore a manual copy, which that file describes.
[docs/legal-review/README.md](legal-review/README.md) is the review both runs support.

Three things came out of the first pass.

**One correction, applied.** Our Beschwerderecht named two fora — habitual residence and place of work. Art. 77 (1)
names three. The notice now also names the place of the alleged infringement, in both languages.

**Two structural differences, deliberately kept, and both are now reviewer questions.** The generator always carries a
`Sicherheitsmaßnahmen` clause and an `Übersicht der Verarbeitungen` table. Neither is an Art. 13 requirement. The
second is the more interesting one here. It states _categories of data subject_. This site's largest such category is
artists who never visited it, and §7.3a holds that fact while the notice does not.

**What the generator would have produced is the argument for not using one as a source.** Its defaults include a
cookie section, a contact-management section, newsletters and social media — none of which happen here. Its hosting
clause states **"maximal 30 Tage"** for logfiles as boilerplate. Ours states 14 days because 14 days is configured.
That is precisely the defect §7.5 names, handed to you pre-written. Its deletion clause is framed on withdrawn
consent, and nothing here rests on consent.

**The generator's own guidance agrees with §7.2**: it warns against listing purposes _"auf Vorrat"_, and says to
disclose only processing actually planned.

## 8. Imprint (§ 5 DDG)

The imprint names the provider, a reachable postal address, an email address, and the person responsible for
editorial content under § 18 (2) MStV. The last is there because an events guide that curates third-party content can
fall under the journalistic-editorial test. Naming someone costs one line and removes the question.

It states explicitly what does _not_ apply. No commercial register entry, no VAT ID under § 27a UStG, no supervisory
authority, no regulated professional title, and no participation in consumer arbitration.

Its copyright section separates three rights. The code is under the BUSL-1.1. Descriptions and images stay with their
rights holders. The collection of event data is ours, as a database under §§ 87a ff. UrhG. The imprint says that
systematic or automated reuse of substantial parts needs a licence, unless the law permits it (#5335). It claims the
collection, not the single facts. It is a notice, not Terms of Use, so it needs no consent (§7.6). The licence a partner signs
is #5350.

### 8.3 The address

§ 5 DDG requires a _ladungsfähige Anschrift_, and a private individual has no company address to use. The decision was to **rent one from
[Postflex](https://www.postflex.de/)** — done on **2026-08-21**, €47.48/year ([ops/COSTS.md](ops/COSTS.md)). It is in `CONTROLLER` in `lib/legal.ts` and
renders on all four legal pages.

There is no way around this by omitting the imprint — Art. 13 GDPR requires the controller's identity and contact details in the privacy notice regardless.

**`careOf` is its own field, and that is not cosmetic.** German postal convention puts the `c/o` line between the name
and the street, and the customer number in it is what routes the post. An envelope carrying the street but not the
number may never arrive. Folded into `street` it would render as one line, and read as an address that is _almost_
right. That is the worst kind: reachable-looking and undeliverable. A unit test asserts the number's shape for the
same reason.

**The guard now holds the other way round.** `CONTACT_DETAILS_ARE_PROVISIONAL` is `false`, and the banner no longer
claims the details are placeholders. The test in `legal.spec.ts` fails if the flag and the address ever disagree in
**either** direction. **Set it back to `true` if the rental lapses.** An imprint naming an address that no longer
forwards fails § 5 DDG while looking entirely finished. Nothing in code can observe a missed renewal.

That the tripwire works is not a claim here. Replacing the address broke a view test that asserted the pages call the
contact details placeholders. It caught a page and a test disagreeing about reality, which is what it was for.

### 8.4 Donations

Donations go through Ko-fi, at `ko-fi.com/eventjunkie` (`KOFI_URL` in `lib/links.ts`, #480). The account uses `hello@`,
and Stripe and PayPal Business accounts named Event Junkie, so no donor sees the operator's private address.

- **Link out, never embed.** The footer links the About section `#support`, and only that section links to Ko-fi. An
  embedded widget would be a third-party request on every page view.
- **Ko-fi, Stripe and PayPal are controllers in their own right**, not processors. They need no Art. 28 contract, and
  the notice names them in §5 beside GitHub. Ko-fi is in the United Kingdom, which has an adequacy decision.
- **What reaches us:** the Ko-fi, Stripe and PayPal dashboards name the donor, the address, the amount and the
  message. Mail to `hello@` can carry the address and the amount. On a test donation on 2026-12-12, Stripe's payment notice did, and Ko-fi's notice carried only a transaction ID (§7.3a). The notice states Art. 6 (1) (b) and (c) and a retention of at most ten years for tax records.
- **No reward.** A donation buys nothing, and the About section says so. A perk would make it a sale.
- **The imprint stays as it is.** A donation is a gift, not a sale, so § 5 DDG asks for nothing more. Paid features,
  affiliate links or a paid API change that analysis (#480).
- `.github/FUNDING.yml` names the same page on GitHub.

### 8.5 Our Instagram account

The footer links `@eventjunkie.berlin` (`INSTAGRAM_URL` in `lib/links.ts`).

- **Link out, never embed.** A feed, a follow button or a post of Meta's would be a third-party request on every page view. The logo is bundled.
- **Meta is a controller in its own right**, not a processor. It needs no Art. 28 contract, and the notice names it in §5 beside Ko-fi.
- **Joint responsibility for the account's statistics is not settled.** Authorities hold the operator of a Facebook page jointly responsible with Meta
  (Art. 26 GDPR). Whether that covers an Instagram account of this size is open, so the notice says "where Meta and I are jointly responsible".
- **What reaches us:** the username, the public profile and the words of a person who comments, likes, follows or writes. The notice says that nothing is
  stored outside Instagram. Keep it true: a script that stores a comment or a name makes the notice false.
- **`scripts/instagram-comments.py` stores no name and no caption.** It keeps the links of matched posts and the business accounts it read, on the
  operator's machine. A post under a hashtag can come from a personal account, so the script deletes a handled link after 30 days (#7291). The notice
  needs no line for it, because nothing leaves the operator's machine.
- **`scripts/instagram-lineups.py` stores no name and no caption either.** It reads only the business accounts of venues and promoters we list. On the
  operator's machine it keeps the link of a post, the account and our event. It also keeps how many acts, times and links the event lacks. It deletes a
  handled link after 30 days. It prints an account that several posts tag, and does not store it.

## 9. Third-party licences and notices

### 9.1 Tooling — not ORT

[ORT](https://github.com/oss-review-toolkit/ort) was evaluated and judged disproportionate for this project. What runs instead:

- `npm run generate:notices` produces the committed `src/assets/notices.json` behind `/legal/notices`. It lists
  what the two images distribute. On the JVM side that is the classpath `bootJar` is built from. On the npm side
  it is the production dependencies, without the peer edges that lead to the build tool.
- **Two allow-list gates**, because one tool sees only one ecosystem. `./gradlew checkLicense` covers the JVM tree, and
  `npm run check:licenses` covers npm. The npm half was missing at first, so the notices page disclosed frontend
  licences that nothing audited.
- `dependency-review.yml` enforces a deny-list on PRs.

The policy files are `config/allowed-licenses-jvm.json` and `config/allowed-licenses-npm.json`. Note that the JVM one
lists **prose licence names**, not SPDX ids. The Gradle plugin's normaliser emits `The 2-Clause BSD License`, and using
an SPDX id there produces a false failure.

### 9.2 Which licences to avoid

The question is not "compatible with BUSL-1.1" in the abstract, but **"compatible with a publicly reachable network service whose own code is under
BUSL-1.1"**. The maintainer must be able to license that code commercially, and each version must become available under Apache-2.0 on its Change Date.

| Category                   | Examples                                         | Verdict                                                                                                                                                  |
| -------------------------- | ------------------------------------------------ | -------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Permissive                 | MIT, BSD-2/3, Apache-2.0, ISC, Unlicense, Zlib   | ✅ Use freely. Attribution only — the notices page satisfies it.                                                                                         |
| Weak copyleft              | MPL-2.0, EPL-2.0, CDDL, LGPL                     | ⚠️ Acceptable for unmodified library use; file-level or relinking obligations. Prefer an alternative; record why if used.                                |
| Strong copyleft            | GPL-2.0, GPL-3.0                                 | ❌ Avoid. GPL would require the whole work under GPL, which BUSL-1.1 cannot be.                                                                          |
| **Network copyleft**       | **AGPL-3.0**                                     | ❌ **The one to watch.** § 13 fires on _network interaction_, not distribution — this project is the trigger case. It would relicense the combined work. |
| Source-available           | BUSL/BSL, SSPL, Elastic 2.0, FSL, Commons Clause | ❌ Not OSI-approved; several forbid exactly "offer this as a service", the use this project makes of them.                                               |
| Unknown / missing / custom | no metadata, bespoke terms                       | ❌ Treat as a build failure until resolved. The largest real category in npm trees.                                                                      |

Two specifics. Prefer **OpenSearch** (Apache-2.0) over Elasticsearch if that step is ever taken. And keep
**FullCalendar's premium plugins** out: the standard packages are MIT, and the premium ones are commercially
licensed.

### 9.3 The map's data, fonts and icons

The maps use three things that are not packages, so `notices.json` does not list them. [ADR-037](adr/ADR-037_SELF_HOSTED_MAP.md) says where they come from.

| What                            | Licence  | How the obligation is met                                                          |
| ------------------------------- | -------- | ---------------------------------------------------------------------------------- |
| Berlin tiles (`berlin.pmtiles`) | ODbL-1.0 | The map shows `© OpenStreetMap · Protomaps`, with a link to the OSM copyright page |
| Noto Sans glyphs                | OFL-1.1  | `map/fonts/OFL.txt` ships beside the glyphs                                        |
| Map icons (sprites)             | MIT      | `map/sprites/LICENSE.md` ships beside the sprites                                  |

The tiles are a Produced Work of OpenStreetMap. The ODbL asks for credit where the data is shown. It asks for nothing more while we do not publish the
extract as a database. Two venues, AMT and Sonnenraum, hold coordinates from Google and not from OpenStreetMap. The map shows them as pins, not as map data.

### 9.4 Stop data

The stations on venue and event pages come from VBB's GTFS feed (#2724). The importer downloads it once a quarter. The browser never asks VBB.

| What                     | Licence   | How the obligation is met                                                                    |
| ------------------------ | --------- | -------------------------------------------------------------------------------------------- |
| VBB GTFS stops and lines | CC BY 4.0 | `/legal/notices` names VBB, links the licence and says "extract" (Auszug), in both languages |

The operator accepted the licence on 2026-10-15. A change to the source or to what is shown from it is a change to that line.

## 12. Accessibility (WCAG 2.1 Level AA)

**Target: WCAG 2.1 Level AA** — the level German and EU law reference (BFSG / EN 301 549).

What enforces it: five automated checks.

1. `eslint-plugin-vuejs-accessibility` checks the source. `events-frontend/eslint.config.ts` loads its `flat/recommended` rules into `npm run lint`.
2. An `@axe-core/playwright` sweep checks every static route **in both locales and both themes**. It is `events-frontend/e2e/a11y.spec.ts`. German is
   reliably longer than English, so it is where an overflow or contrast regression actually appears. The sweep already caught two real contrast failures.
   Both were fixed at the design tokens rather than at the call sites.
3. The keyboard flows complete each main flow with the keyboard alone (#2989). They are `events-frontend/e2e/keyboard-flows.spec.ts`. Each stop asserts a
   visible focus indicator (WCAG 2.4.7). They run in the desktop Chromium and Firefox projects only.
4. The Lighthouse gate requires an accessibility score of 100. It is `scripts/lighthouse.sh`, on every page in its `CELLS` list, mobile and desktop.
5. Aria snapshots keep the accessibility tree of the events list, an event detail and the calendar the same (#373). A screen reader reads this tree. They are
   `events-frontend/e2e/screen-reader.spec.ts`, in both locales, in Chromium only.

`build-frontend.yml` runs the first three and the fifth on each pull request that changes the frontend. `lighthouse.yml` runs the fourth against production, after each
production deployment and once a week.

**Do not claim conformance publicly** until something measures it end to end. axe finds roughly a third of WCAG
issues. An accessibility statement is a _claim_, so it can only be published once the target is actually met.

The rules themselves are in [`events-frontend/AGENTS.md` §Accessibility](../events-frontend/AGENTS.md) — the frontend file, because that is what an agent
editing a `.vue` file loads.

## 13. Decision log

Settled questions, so they are not re-litigated. The reasoning is in the section named.

| #   | Question               | Decision                                                                                                                                                                                                                                       | Where                |
| --- | ---------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | -------------------- |
| 1   | Imprint address        | A rented _ladungsfähige Anschrift_ from Postflex, €47.48/yr. `c/o` is its own field                                                                                                                                                            | §8.3                 |
| 2   | Legal-page language    | English and German, German authoritative                                                                                                                                                                                                       | §6.1                 |
| 3   | Version scheme         | Computed from the release tags and commits, and no file carries it. Only a released `X.Y.Z` links                                                                                                                                              | §4.7                 |
| 4   | `package.json` version | A `0.0.0` placeholder. The site reads `GET /meta`                                                                                                                                                                                              | §4.6                 |
| 5   | Actuator               | `/actuator/info` internally **and** `GET /meta` publicly — same bean, different consumers                                                                                                                                                      | §4.4                 |
| 6   | Code of Conduct        | Contributor Covenant **3.0** (not GitHub's built-in 2.1 template)                                                                                                                                                                              | `CODE_OF_CONDUCT.md` |
| 7   | Donations              | Ko-fi, linked from About `#support`, never embedded. No reward for a donation                                                                                                                                                                  | §8.4                 |
| 8   | Localisation           | English + German — [ADR-013](adr/ADR-013_LOCALISATION.md)                                                                                                                                                                                      | §6.2                 |
| 9   | Accessibility          | Target **WCAG 2.1 AA**, with linting, an axe sweep, keyboard flows and a Lighthouse gate enforcing it                                                                                                                                          | §12                  |
| 10  | Licence tooling        | Not ORT: generated notices plus two allow-list gates and a PR deny-list                                                                                                                                                                        | §9.1                 |
| 11  | Version source         | Build-stamped from the release tags and commits, never the GitHub API                                                                                                                                                                          | §4.1                 |
| 12  | Role mailboxes         | Hetzner Webhosting S, **not** a mail specialist — the account-level AVV already covers it, so no second processor                                                                                                                              | `ops/EMAIL.md`       |
| 13  | Art. 28 contracts      | Three: Hetzner's AVV, Anthropic's DPA and Scaleway's DPA for the sign-in mail and the backup copy (#3887, #6298). Anthropic, for translation, the data check and the Instagram drafts, is the one third-country transfer — #1233, #3242, #3366 | §7.3a                |
| 14  | Event-data retention   | Kept while the calendar operates, no deletion by age; erased on Art. 21 objection — #362                                                                                                                                                       | §7.3a                |
| 15  | Terms of Use           | None, confirmed with push (2026-10-27). Free, no user content, push only after two opt-ins and without advertising, so the §7.6 disclaimer is still the whole answer — #478. The triggers are in §7.6                                          | §7.6                 |
| 16  | Notice review          | Our own, article by article — #279. A qualified opinion is deferred with its triggers — #788                                                                                                                                                   | `legal-review/`      |

## 14. Open items

**No item blocks go-live.** A new blocking item goes here, and the site does not go public while one is open. Each item
is also an issue, and this section says what it _means_.

**Not blocking, recorded so it is not rediscovered:**

1. **`1.0.0` and dropping the beta badge** — one decision, deliberately deferred (§4.7).
2. **An accessibility statement** — only publishable once conformance is actually measured (§12).

### Two rules this section exists to enforce

**A notice naming processors without a DPA in place is worse than one naming none.** `PROCESSOR_CONTRACTS_PENDING` is
the machine-readable record of the Art. 28 position, because nothing in code can observe a signed PDF. It is `false`
today: Hetzner's AVV is concluded, §5 names Hetzner in Germany, and there is no transfer outside the EU to disclose.
**Set it back to `true` if that contract lapses, is superseded, or a second processor is added without one.** Filing
matters as much as signing. Concluding a contract and not filing the countersigned copy is the same position as not
concluding it, the day somebody asks.

**A blocker outlives the thing that blocked it.** This section twice carried an item whose stated reason was false for
days. When you close something here, delete the item rather than annotating it. What survives a closed item is at most
one sentence of reasoning, moved into the section it constrains.

**healthchecks.io needs no entry in §5, and the assessment is recorded rather than assumed.** A ping is an HTTPS
request to an opaque random UUID, with no query string. The `GET` pings have no body. OpenObserve's `POST` has the constant
body `{"heartbeat": true}`, which `deploy/alerts/alert_objects.py` sets. No personal data, no database contents, nothing
identifying a visitor. What it reveals is our server's public IP and the timing of the pings — an address of ours, not
of a data subject. That is not processing on our behalf, so there is no Art. 28 relationship and no entry. **Re-open
this the moment a ping carries a value that varies.** `/fail` and `/log` accept a body, and a payload is where this stops
holding.

**Better Stack needs no entry in §5 either.** The reasoning differs from healthchecks.io's. The monitor makes an
HTTPS `GET` to a public page of ours every three minutes. It asserts the status and one string in the body
([ADR-021](adr/ADR-021_PUBLIC_SITE_MONITORING.md)). It sends us a request. We send it no data. What it holds about us
is a public URL, our server's IP, response timings and the account email. That is not processing on our behalf, so
there is no Art. 28 relationship, no DPA and no entry.

**Better Stack, Inc. is a Delaware corporation, and it says it processes personal data primarily in the European
Union.** The US incorporation is recorded here because it was weighed and not skipped. It changes nothing, for one
reason. The monitor receives no personal data at all. So no transfer of personal data occurs, and a transfer mechanism
has nothing to protect. An EU-incorporated vendor was preferred at first and rejected on the evidence. Two of the
candidates run on Hetzner, which is the infrastructure this layer exists to outlive.

**The privacy notice does not change, and that is a decision rather than an omission.** §Rule 1 requires a notice
update for a new third-party request. That rule means a request the visitor's browser makes. This is a request made
**to** us, by a machine, for a page that is already public. No visitor is involved and nothing reaches the visitor's
device. **Re-open this if the monitor is ever pointed at a page behind a login, or at a URL carrying a query string
with visitor data.**

**Processor forms are answered from
[§7.3a](#73a-what-is-processed-and-about-whom--the-answer-every-processor-form-asks-for)** — categories of data, and
categories of data subject. Every agreement, this document and §5 of the notice therefore describe the same
processing. The next form is filled in from there rather than from memory.

## 15. References

- [GDPR](https://gdpr-info.eu/) — esp. [Art. 6](https://gdpr-info.eu/art-6-gdpr/), [Art. 13](https://gdpr-info.eu/art-13-gdpr/),
  [Art. 21](https://gdpr-info.eu/art-21-gdpr/), [Art. 28](https://gdpr-info.eu/art-28-gdpr/)
- [Impressumspflicht nach § 5 DDG (eRecht24)](https://www.e-recht24.de/artikel/datenschutz/209.html) ·
  [ladungsfähige Anschrift ≠ Meldeadresse](https://zerodox.de/blog/ladungsfaehige-anschrift-meldeadresse)
- [WCAG 2.1](https://www.w3.org/TR/WCAG21/) · [How to Meet WCAG (quick reference)](https://www.w3.org/WAI/WCAG21/quickref/)
- [FSF licence list](https://www.gnu.org/licenses/license-list.html) · [Contributor Covenant 3.0](https://ethicalsource.dev/projects/contributor-covenant-3/)
- [Spring Boot Actuator — info endpoint](https://reflectoring.io/spring-boot-info-endpoint/) · [OSS Review Toolkit](https://github.com/oss-review-toolkit/ort)
