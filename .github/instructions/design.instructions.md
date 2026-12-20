---
applyTo: "events-frontend/src/**/*.vue,events-frontend/src/**/*.ts,events-frontend/src/assets/main.css"
paths:
    - "events-frontend/src/**/*.vue"
    - "events-frontend/src/**/*.ts"
    - "events-frontend/src/assets/main.css"
---

# Design Constraints

What the result may look like. [vue](vue.instructions.md) covers how to write the component; this file covers what it is allowed to be.

[docs/BRANDING.md](../../docs/BRANDING.md) argues the decisions in prose; prose is a vibe, and where a vibe and a rule conflict a model sides with the vibe.
BRANDING.md keeps the argument; this file keeps the answer.

**`/en/styleguide` draws this file** with the real tokens, classes and components. The route exists under `npm run dev` only, and a production build drops it
(`views/styleguide/devRoutes.ts`). A change to a token, a type step, a spacing value, a shared class or a pill updates `StyleguideView.vue` in the same change. `e2e/visual.spec.ts` holds screenshots of the main pages, so such a change also renders new baselines (`npm run test:visual:update`).

## 1. The forbidden list

Each line names the issue that decided it. **`npm run lint` enforces the arbitrary-value row and §2's hex and raw-palette rule**, plus classes Tailwind
cannot generate and inline styles, through `@shadcn/lint` (the `app/design-system` block in `eslint.config.ts`, #2028). The other rows are review. A
suppression carries its reason, as the one in `MultiSelectFilter.vue` does.

| Forbidden                                                       | Instead                                                                                 | Decided by                                                      |
| --------------------------------------------------------------- | --------------------------------------------------------------------------------------- | --------------------------------------------------------------- |
| A card surface on anything that is not an event or a venue tile | Space, or one hairline rule                                                             | [#1240](https://github.com/enorm-labs/event-junkie/issues/1240) |
| Any `shadow-*`                                                  | Nothing. There is no shadow anywhere in `src/` and no reason to be the first            | [#1241](https://github.com/enorm-labs/event-junkie/issues/1241) |
| A lift, scale or translate on hover                             | A colour change the content already justifies, like the poster's grayscale reveal       | [#1241](https://github.com/enorm-labs/event-junkie/issues/1241) |
| An eyebrow label above a page title                             | The `h1` alone. `SectionLabel` is for a section that has no other heading               | [#1239](https://github.com/enorm-labs/event-junkie/issues/1239) |
| A row of pills carrying facts                                   | A meta line, `·` separated, with one coloured word for state                            | [#1248](https://github.com/enorm-labs/event-junkie/issues/1248) |
| Gradients                                                       | A flat token. The one exception is the photo credit's scrim (§2)                        | [#1250](https://github.com/enorm-labs/event-junkie/issues/1250) |
| Emoji as an icon                                                | `@lucide/vue`, or an inline SVG with `aria-hidden`. The poster's disco ball is Phosphor | [#1250](https://github.com/enorm-labs/event-junkie/issues/1250) |
| A centred column of text as a page's opening                    | Left-aligned, unless the thing centred is symmetrical artwork                           | [#1243](https://github.com/enorm-labs/event-junkie/issues/1243) |
| An arbitrary Tailwind value outside `components/ui/**`          | A built-in utility, then a `@theme` token. See the ladder in [vue](vue.instructions.md) | —                                                               |
| A dependency whose classes nothing in `src/` uses               | Delete it                                                                               | [#1238](https://github.com/enorm-labs/event-junkie/issues/1238) |

**A pill is a state that must stand out, or a small control. It is never a plain fact.** These uses pass, and another needs the same argument they carry: the
non-scheduled status pill on an event, which must not read as another word in a grey
row · "Our pick" on the lead card's poster, on the event page's poster and before a compact row's title (§5) · a festival's name on a card's poster and beside a row's title, which an operator sets as they set "Our pick"
([#3273](https://github.com/enorm-labs/event-junkie/issues/3273)) · a filter link on a detail page, such as a venue's "Mostly plays", "Hosts" and "Features" rows, each opening the list filtered by it (#2379). On a card
the same values stay words in the meta line: the card is already one link, and a pill row under a poster is what #1248 removed.

**The `beta` marker is not a pill** (`BetaMark`, BRANDING §5.11). At every width it is a lowercase superscript in the wordmark's Rubik against the logo: no frame and no tilt, because the
logo is already a stamp. Below 360 px it moves into the Menu sheet.

### How a rule leaves this list

Build the thing the rule forbids on a branch and look at it against real data — every row above was decided that way, and two candidates were rejected on a
screenshot ([#1242](https://github.com/enorm-labs/event-junkie/issues/1242), [#1247](https://github.com/enorm-labs/event-junkie/issues/1247)). If it is
better, delete the row and say in the pull request what changed. A row removed with a picture is a decision; one removed because it was inconvenient is drift.

## 2. Colour

The tokens are in `src/assets/main.css`, `:root` for light and `.dark` for dark. **Never a hex value, never a raw palette utility** (`bg-emerald-500`), because
neither flips with the theme.

| Token                | Light                        | Dark                         | For                            |
| -------------------- | ---------------------------- | ---------------------------- | ------------------------------ |
| `--background`       | `oklch(1 0 0)`               | `oklch(0.145 0 0)`           | The page                       |
| `--foreground`       | `oklch(0.145 0 0)`           | `oklch(0.985 0 0)`           | Body text                      |
| `--card`             | `oklch(1 0 0)`               | `oklch(0.205 0 0)`           | The one raised surface         |
| `--muted-foreground` | `oklch(0.556 0 0)`           | `oklch(0.708 0 0)`           | Secondary text                 |
| `--primary`          | `oklch(0.55 0.24 295)`       | `oklch(0.72 0.2 295)`        | The accent, and the focus ring |
| `--destructive`      | `oklch(0.577 0.245 27.325)`  | `oklch(0.704 0.191 22.216)`  | Sold out, cancelled            |
| `--success`          | `oklch(0.508 0.118 165.612)` | `oklch(0.765 0.177 163.223)` | Free                           |
| `--border`           | `oklch(0.922 0 0)`           | `oklch(1 0 0 / 10%)`         | Every rule and edge            |

**One accent, and it is violet.** Chroma lives on `primary`, `accent` and `ring`; everything else is neutral, so the accent reads as a spotlight
(BRANDING §5.1). **The one exception is the `--poster-*` set**: the ground of a title poster, one quiet tint per kind of night (`EventPoster.vue`). It
never colours text or a control, and it stays at chroma 0.04 to 0.05 so the accent still reads as the only colour.

**The photo credit's scrim is the one gradient, and the one raw colour** (`CreditLine.vue`, `overlay`). A licensed photo's credit sits on a black-to-transparent
gradient in `black` and `white`, because the photographs run from a black club interior to a white sky: plain text over them is unreadable on a third of the
venues, and a theme token would flip to dark text on a dark photo. It lies over a photograph only, never over the page (#4658).

**Colour is never the only carrier of meaning.** `Sold out` is the word `Sold out`; the colour is emphasis on top of it. New pairs clear 4.5:1 for text and
3:1 for a boundary, measured against the ground they sit on rather than against the value they were picked for.

**The `--chart-*` and `--sidebar-*` sets are unused on purpose** (shadcn registry defaults); a token we added ourselves and stopped using gets deleted.

## 3. Type

Seven steps, named for the role rather than the size, declared as `@theme` tokens so Tailwind generates the utility (BRANDING §5.8).

| Utility           | Size / leading | For                                                |
| ----------------- | -------------- | -------------------------------------------------- |
| `text-meta`       | 12 / 16 px     | The smallest live text                             |
| `text-body`       | 14 / 20 px     | Secondary copy, and a card's lines below its title |
| `text-prose`      | 16 / 24 px     | Multi-paragraph reading text                       |
| `text-card-title` | 17 / 22 px     | A card title where the card is small               |
| `text-lede`       | 20 / 28 px     | A card title, and a detail page's subtitle         |
| `text-section`    | 24 / 30 px     | `h2`                                               |
| `text-page`       | 30 / 36 px     | `h1`                                               |

**Tailwind's own sizes are refused** — `text-sm`, `text-2xl` and the rest fail `npm run lint` outside `components/ui/` (`vue/no-restricted-class`, #2347); three of them were the tokens under another name. **`text-prose` is the seventh step, and its argument is length:** `text-body` is too small for several paragraphs on a phone. An eighth needs an argument too, not a `text-4xl`. **Every element of live text carries a step**: `body` sets no size on purpose, so an element without one renders at the browser's 16 / 24 and `/ui-check`'s type-scale probe reports it. The faces are Geist and Geist Mono, both self-hosted; the mono is the poster eyebrow, the pick badge and the footer's
version string, not decoration (BRANDING §5.3).

## 4. Space

| Value              | Where                                                                                                                  |
| ------------------ | ---------------------------------------------------------------------------------------------------------------------- |
| `p-4 sm:p-8`       | Every page shell                                                                                                       |
| `space-y-4`        | A section's label or heading to its list: `PageSection`                                                                |
| `space-y-6`        | Listings and prose: the page header to its body                                                                        |
| `space-y-8`        | Detail pages, and between two sections of any page: `SECTION_STACK_CLASS`                                              |
| `space-y-12`       | Home, the only page with a hero                                                                                        |
| `gap-x-8 gap-y-12` | The card grid: 32 px across, 48 px down                                                                                |
| `max-w-3xl`        | Reading measure — an event page and prose                                                                              |
| `max-w-5xl`        | Listings, and an artist, venue or promoter page, whose profile keeps the 704 px measure in a left column (`max-w-176`) |

**A labelled section is a `PageSection`, and a page stacks them in `SECTION_STACK_CLASS`**, so no page picks either gap. A fourth section rhythm needs a stated reason before it is added (BRANDING §5.7). **One gap inside a `space-y-*` stack is set whole, on the child above it** (`mb-8` for 32 px):
in Tailwind v4, `space-y-*` is a bottom margin on each child but the last, so the child's own `mb-*` replaces it. `-mb-4` under `space-y-12` gives −16 px, not 32 (#6810). The grid's two gaps differ on purpose: across parts two posters that each
have their own edge, down parts one card's last line of text from the next card's poster.

## 5. Components

- **A card is an event tile or a venue tile, and nothing else.** It has no border, fill, shadow or radius: the poster is the card
  ([#1246](https://github.com/enorm-labs/event-junkie/issues/1246)). Its poster box is 3:2, filled with `object-cover`, chosen by measuring crop loss across
  the real corpus (BRANDING §5.4).
- **One card may lead `/events` at double width, and only a curated pick earns it**
  ([#1262](https://github.com/enorm-labs/event-junkie/issues/1262)). An operator sets `event.featured_until` in the `events-admin` event editor, and its Picks page lists the current picks. On the
  first page, the earliest-starting featured event that matches the filters comes first, with `lead`: both columns from `sm` up (`CARD_LEAD_CLASS`), a 2:1
  poster (`aspect-lead`, since a 3:2 box twice as wide is 640 px tall), an "Our pick" pill on the poster's top-left corner (`BaseBadge` `primary`, outside the grayscale image, so it keeps its colour; [#1262](https://github.com/enorm-labs/event-junkie/issues/1262)) and a `text-section` title. The heading level stays the page's, as on every card. With
  no matching pick, or on a later page, the grid stays even. Never lead with whichever event is first by date: that tile lands on an arbitrary night, which
  is why [#1247](https://github.com/enorm-labs/event-junkie/issues/1247) was rejected. Not on the home page, where a lead under the hero stacks two large
  images, and not in the compact view, which is a plain list.
- **A pick carries its "Our pick" pill where it is not the lead** ([#3065](https://github.com/enorm-labs/event-junkie/issues/3065)). The BFF sends
  `featured` on every list item and on the detail response. `/events` in the compact view puts the pill (`PickBadge` `small`) before the row's title, and
  the row keeps its place in time order. The event page puts it on the poster's top-left corner, or in the header when there is no poster. Not on the
  calendar, the map, the home page or On now: a calendar cell is too small, and a pill there reads as a category.
- **Chrome is a hairline rule, not a box.** The filter bar is the only chrome on a list page.
- **Below `sm` the filter bar is at most two rows: the search, then the presets.** "More filters" opens a bottom sheet with the second tier and the date inputs,
  and nothing opens it by itself ([#2890](https://github.com/enorm-labs/event-junkie/issues/2890)). A control renders in one place at a time, never twice.
- **An empty state offers a control**, not only a sentence ([#1266](https://github.com/enorm-labs/event-junkie/issues/1266)).
- **A missing image is a designed poster**, never a grey rectangle. One upcoming event in nine has no flyer. `EventPoster` sets the date and the title
  large over an outline drawing, and `lib/posterArt.ts` picks the drawing and the `--poster-*` ground from the genre family, else the event type; a venue
  from its programme families, else its venue type. The same kind of night always gets the same poster; nothing about it is random.
- **Below `sm` the poster bleeds to both viewport edges** through the shell's `p-4`, with `CARD_POSTER_CLASS` — a phone shows one card per row, and ground
  either side of a picture that _is_ the card buys nothing. A title poster bleeds with it (a card with no flyer is a normal card, not a fallback); the card's
  text keeps the inset. From `sm` up the margins stand.
- **A hover effect needs a second trigger for a touch device.** Tailwind 4 compiles every `hover:` inside `@media (hover: hover)`, so a `group-hover:` reveal
  is dead code on a phone. `useViewportFocus` marks the card crossing the middle tenth of the viewport, and the same utility is written again as
  `group-data-focus/poster:`. A pointer device gets `:hover` alone.
- **A link that leaves the site ends in ↗** (`OutboundMark`), on a button, a menu item and an accent text link alike. A leading icon still says what the
  link is: a ticket, a globe, a calendar, a brand's mark. The ↗ says only that it leaves, so the arrow-out-of-box icon is not used. Small grey print
  carries no mark: a source credit, the footer and the legal pages already name the site they open. The mark is hidden from a screen reader.
- **A heading level belongs to the page**, not to the component — see [vue](vue.instructions.md), which owns the `as` prop rule and the `heading-order` gate.
- **A run longer than 7 days folds out of a day list between its opening and its last days**
  ([#2594](https://github.com/enorm-labs/event-junkie/issues/2594)). It is a card on its opening day and on its last 3 days, where its state word is
  "Closes <weekday>". On the days between it moves into the collapsed "Running for weeks" block at the end of the list (`AlsoRunning.vue`), whose hint says what it holds, as the same card
  or row the list draws. The split is `lib/longRuns.ts`, by duration and not by type: a 5-day club weekend is that night's main event and stays a card every
  day. It applies to Today on the home page and On now, to a date range on its first day, and to `/events` with no range on today, which would otherwise open on exhibitions that started months ago (#4656). The calendar's phone Week list folds the same days: each day ends with one row, "13 more running for weeks", which opens that day's events list. A paged list leaves the fold to the BFF (`fold` and `folded` on `GET /api/events`, #6906), so each page holds 20 events and the block holds every run folded that day; On now and Today are one unpaged list and fold on the device.
- **The compact view and the calendar's phone list are the places a list has no posters** ([#1371](https://github.com/enorm-labs/event-junkie/issues/1371)): `EventRow` / `VenueRow`,
  one text row each in a single column, `CARD_LIST_CLASS` drawing a hairline between rows and nothing around them, carrying what the card carries under its
  poster and no more. The poster view stays the default. **The rows render no image element at all** — a hidden `<img>` is still downloaded.
  **An `EventRow` lays itself out by its own width** (a container query, so the map's narrow panel counts as narrow): from `@lg` the date and time are a
  176 px column and the live dot hangs in the gap, so every title starts on one edge; below it the title has the first line and the date opens the second.
- **Below `md` the calendar's Week is a list of seven days from today**, not from Monday, so a phone never opens on nights that are over. FullCalendar
  draws it, and `EventCalendar.vue` styles it as a narrow `EventRow`: the date over a hairline, then the title with the time, venue and type under it. On
  the month grid today is an accent frame, not a fill, and a past day's titles are `muted-foreground` at normal weight. The toolbar's buttons are drawn as
  `Button` `outline` at its default size, the selected view pressed rather than filled; below `md` the title takes a row of its own above them.
  A month cell shows four titles without a time, a week column fifteen, and "+N more" opens the events list for that day, never a popover of
  hundreds of titles.
