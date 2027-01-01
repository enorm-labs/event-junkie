import { expect, type Page, type Route, test } from './test'
import { openMoreFilters, venueFilter } from './filter-bar'

/**
 * Events list-page filtering with a mocked BFF. The view keeps every filter in the URL query and
 * re-fetches `GET /api/events?…` on change; the mock keys its response off the query params, so
 * asserting the rendered result and the URL proves the frontend sent the right filter. Results
 * render as an event title per card, `h2` here because this page has no section heading between
 * its `h1` and the grid (`EventCard`'s `as`).
 */

function collectPageErrors(page: Page): string[] {
  const errors: string[] = []
  page.on('pageerror', (error) => errors.push(error.message))
  return errors
}

function json(route: Route, body: unknown, status = 200): Promise<void> {
  return route.fulfill({ status, contentType: 'application/json', body: JSON.stringify(body) })
}

const slugify = (title: string) => title.toLowerCase().replace(/\s+/g, '-')

// The filters' wiring to the URL and the BFF does not depend on the width; below `sm` the
// panel is a modal sheet that hides the results it changes, and filter-sheet.spec.ts covers it.
test.use({ viewport: { width: 1280, height: 900 } })

/** Today in Berlin, the boundary the app treats as the start of "upcoming". */
const todayInBerlin = () =>
  new Intl.DateTimeFormat('en-CA', { timeZone: 'Europe/Berlin' }).format(new Date())

/** An ISO date offset from today, for ranges that have to stay relative to the clock. */
function isoDaysFromNow(days: number): string {
  // Anchored on Berlin's calendar date, which the app computes from (`todayIso` in lib/format):
  // between 22:00 and midnight UTC the runner's date is a day behind. Midnight-UTC arithmetic so no
  // DST hour can move it.
  const date = new Date(`${todayInBerlin()}T00:00:00Z`)
  date.setUTCDate(date.getUTCDate() + days)
  return date.toISOString().slice(0, 10)
}

/** Build an EventPage payload from a list of event titles. */
function eventPage(
  titles: string[],
  opts: { page?: number; totalPages?: number; totalElements?: number } = {},
) {
  return {
    content: titles.map((title) => ({ slug: slugify(title), title, eventDate: '2026-08-15' })),
    page: opts.page ?? 0,
    size: 20,
    totalElements: opts.totalElements ?? titles.length,
    totalPages: opts.totalPages ?? (titles.length ? 1 : 0),
  }
}

/**
 * Response keyed off the query params: each filter maps to a distinct result, so a rendered
 * title identifies which filter reached the BFF. The default spans two pages for pagination.
 */
function eventsResponseFor(sp: URLSearchParams) {
  if (sp.get('q') === 'nothing') return eventPage([])
  if (sp.get('q') === 'jazz') return eventPage(['Jazz Night'])
  if (sp.getAll('eventType').join() === 'FESTIVAL,PARTY') return eventPage(['Festival Or Party'])
  if (sp.get('eventType') === 'FESTIVAL') return eventPage(['Big Festival'])
  if (sp.getAll('venue').join() === 'lido,berghain') return eventPage(['Lido Or Berghain'])
  if (sp.get('venue') === 'lido') return eventPage(['Lido Show'])
  if (sp.getAll('genre').join() === 'techno,house') return eventPage(['Techno Or House'])
  if (sp.get('genre') === 'techno') return eventPage(['Techno Rave'])
  if (sp.getAll('family').join() === 'electronic,jazz-blues')
    return eventPage(['Electronic Or Jazz'])
  if (sp.get('family') === 'electronic') return eventPage(['Electronic Night'])
  if (sp.getAll('district').join() === 'kreuzberg,neukoelln')
    return eventPage(['Kreuzberg Or Neukölln'])
  if (sp.get('district') === 'neukoelln') return eventPage(['Neukölln Night'])
  if (sp.getAll('venueType').join() === 'club,bar') return eventPage(['Club Or Bar'])
  if (sp.get('venueType') === 'club') return eventPage(['Club Night'])
  if (sp.getAll('sizeClass').join() === 'small,medium') return eventPage(['Small Or Medium'])
  if (sp.get('sizeClass') === 'small') return eventPage(['Small Room'])
  if (sp.get('wheelchair') === 'partial' && sp.getAll('access').join() === 'lift')
    return eventPage(['Step-Free With Lift'])
  if (sp.get('wheelchair') === 'partial') return eventPage(['At Least Partly'])
  if (sp.get('excludeSoldOut') === 'true') return eventPage(['Available Only'])
  if (sp.get('free') === 'true') return eventPage(['Free Show'])
  if (sp.get('minPrice') || sp.get('maxPrice')) return eventPage(['Cheap Gig'])
  const to = sp.get('to')
  if (to && to < todayInBerlin()) return eventPage(['Gig Last Month'])
  if (sp.get('from') && sp.get('to')) return eventPage(['Gig In Range'])
  if (sp.get('from')) return eventPage(['Gig From Date'])

  const page = Number(sp.get('page') ?? '0')
  // Past the last page the BFF answers with no content and the real totals, which distinguishes
  // an out-of-range page from an empty result (#1267).
  if (page >= 2) return eventPage([], { page, totalPages: 2, totalElements: 21 })
  return page >= 1
    ? eventPage(['Second Page Event'], { page: 1, totalPages: 2, totalElements: 21 })
    : eventPage(['Default Event A', 'Default Event B'], {
        page: 0,
        totalPages: 2,
        totalElements: 21,
      })
}

test.beforeEach(async ({ page }) => {
  // Populate the style dropdown so its options can be selected once a family is chosen.
  await page.route(/\/api\/genres/, (route) =>
    json(route, [
      { slug: 'techno', name: 'Techno', family: 'electronic' },
      { slug: 'house', name: 'House', family: 'electronic' },
      { slug: 'jazz', name: 'Jazz', family: 'jazz-blues' },
    ]),
  )
  // Populate the venue dropdown so its options can be selected.
  await page.route(/\/api\/venues/, (route) =>
    json(route, {
      content: [
        { slug: 'lido', name: 'Lido' },
        { slug: 'berghain', name: 'Berghain' },
      ],
      page: 0,
      size: 500,
      totalElements: 2,
      totalPages: 1,
    }),
  )
  // Serve the search feed based on the query params the frontend sends.
  await page.route(/\/api\/events(\?(?!.*folded=true)|$)/, (route) =>
    json(route, eventsResponseFor(new URL(route.request().url()).searchParams)),
  )
})

const eventHeading = (page: Page, name: string) => page.getByRole('heading', { level: 2, name })

test('filters by search query', async ({ page }) => {
  const errors = collectPageErrors(page)
  await page.goto('/events')
  await expect(eventHeading(page, 'Default Event A')).toBeVisible()

  await page.getByRole('searchbox').fill('jazz')
  await page.getByRole('searchbox').press('Enter')

  await expect(page).toHaveURL(/[?&]q=jazz\b/)
  await expect(eventHeading(page, 'Jazz Night')).toBeVisible()
  await expect(eventHeading(page, 'Default Event A')).toHaveCount(0)
  expect(errors, 'unexpected uncaught exceptions').toEqual([])
})

test('searches as the visitor types, without Enter', async ({ page }) => {
  await page.goto('/events')
  await expect(eventHeading(page, 'Default Event A')).toBeVisible()

  await page.getByRole('searchbox').pressSequentially('jazz')

  await expect(page).toHaveURL(/[?&]q=jazz\b/)
  await expect(eventHeading(page, 'Jazz Night')).toBeVisible()
  await expect(page.getByRole('searchbox')).toHaveValue('jazz')
})

test('filters by event type', async ({ page }) => {
  await page.goto('/events')
  await expect(eventHeading(page, 'Default Event A')).toBeVisible()

  await openMoreFilters(page)
  await page.getByRole('button', { name: 'Filter by event type: All types' }).click()
  await page.getByRole('checkbox', { name: 'Festival' }).check()

  await expect(page).toHaveURL(/[?&]eventType=FESTIVAL\b/)
  await expect(eventHeading(page, 'Big Festival')).toBeVisible()

  // A second type widens the list: the BFF receives both, repeated.
  await page.getByRole('checkbox', { name: 'Party' }).check()
  await expect(page).toHaveURL(/eventType=FESTIVAL&eventType=PARTY\b/)
  await expect(eventHeading(page, 'Festival Or Party')).toBeVisible()
  await expect(page.getByRole('button', { name: 'Filter by event type: 2 types' })).toBeVisible()

  await page.getByRole('button', { name: 'Clear types' }).click()
  await expect(page).not.toHaveURL(/eventType=/)
  await expect(eventHeading(page, 'Default Event A')).toBeVisible()
})

/** The style control's trigger, whatever it names; it exists only for exactly one family. */
function styleFilter(page: Page) {
  return page.getByRole('button', { name: /^Filter by style: / })
}

/** The open style list's options, by their text. */
function styleOptions(page: Page) {
  return page.getByRole('group', { name: 'Filter by style' }).locator('label')
}

test('links the feed for the filters it shows, without the dates', async ({ page }) => {
  await page.goto('/events')
  const feed = page.getByRole('link', { name: 'Subscribe to new events as an RSS feed' })
  await expect(feed).toHaveAttribute('href', '/feed.xml?locale=en')

  await page.goto('/events?genre=techno&district=kreuzberg&district=mitte&from=2099-09-01')
  await expect(
    page.getByRole('link', {
      name: 'Subscribe to new events matching these filters as an RSS feed',
    }),
  ).toHaveAttribute('href', '/feed.xml?locale=en&district=kreuzberg&district=mitte&genre=techno')
})

test('filters by several venues, found by search, any of them matching', async ({ page }) => {
  await page.goto('/events')
  await expect(eventHeading(page, 'Default Event A')).toBeVisible()

  await openMoreFilters(page)
  await venueFilter(page).click()
  const search = page.getByRole('searchbox', { name: 'Search venues' })
  await search.fill('LIDO')
  await expect(page.getByRole('checkbox', { name: 'Berghain' })).toHaveCount(0)
  await page.getByRole('checkbox', { name: 'Lido' }).check()

  await expect(page).toHaveURL(/[?&]venue=lido\b/)
  await expect(eventHeading(page, 'Lido Show')).toBeVisible()

  // A new query keeps the ticked venue listed, and the URL keeps the list's order.
  await search.fill('berg')
  await expect(page.getByRole('checkbox', { name: 'Lido' })).toBeChecked()
  await page.getByRole('checkbox', { name: 'Berghain' }).check()
  await expect(page).toHaveURL(/venue=lido&venue=berghain\b/)
  await expect(eventHeading(page, 'Lido Or Berghain')).toBeVisible()
  await page.keyboard.press('Escape')
  await expect(page.getByRole('button', { name: 'Filter by venue: 2 venues' })).toBeVisible()
  await expect(page.getByRole('button', { name: 'More filters (1)' })).toBeVisible()
})

test('an old one-venue link shows its venue ticked', async ({ page }) => {
  await page.goto('/events?venue=lido')
  await expect(eventHeading(page, 'Lido Show')).toBeVisible()

  await openMoreFilters(page)
  await page.getByRole('button', { name: 'Filter by venue: Lido' }).click()
  await expect(page.getByRole('checkbox', { name: 'Lido' })).toBeChecked()
  await expect(page.getByRole('checkbox', { name: 'Berghain' })).not.toBeChecked()
})

test('filters by genre family, then by several styles inside it', async ({ page }) => {
  await page.goto('/events')
  await expect(eventHeading(page, 'Default Event A')).toBeVisible()
  await openMoreFilters(page)
  // No family chosen: the style control does not exist yet.
  await expect(styleFilter(page)).toHaveCount(0)

  await page.getByRole('button', { name: 'Filter by genre: All genres' }).click()
  await page.getByRole('checkbox', { name: 'Electronic' }).check()
  await page.keyboard.press('Escape')

  await expect(page).toHaveURL(/[?&]family=electronic\b/)
  await expect(eventHeading(page, 'Electronic Night')).toBeVisible()

  // Only the family's own styles are offered — Jazz belongs to another family.
  await page.getByRole('button', { name: 'Filter by style: All styles' }).click()
  await expect(styleOptions(page)).toHaveText(['Techno', 'House'])
  await page.getByRole('checkbox', { name: 'Techno' }).check()
  await expect(page).toHaveURL(/[?&]genre=techno\b/)
  await expect(eventHeading(page, 'Techno Rave')).toBeVisible()

  // A second style widens: an event with either matches (#3980).
  await page.getByRole('checkbox', { name: 'House' }).check()
  await expect(page).toHaveURL(/genre=techno&genre=house\b/)
  await expect(eventHeading(page, 'Techno Or House')).toBeVisible()
  await page.keyboard.press('Escape')
  await expect(page.getByRole('button', { name: 'Filter by style: 2 styles' })).toBeVisible()

  // A second family drops every style, and styles are offered for one family only.
  await page.getByRole('button', { name: 'Filter by genre: Electronic' }).click()
  await page.getByRole('checkbox', { name: 'Jazz & Blues' }).check()
  await expect(page).toHaveURL(/family=electronic&family=jazz-blues\b/)
  await expect(page).not.toHaveURL(/[?&]genre=/)
  await expect(eventHeading(page, 'Electronic Or Jazz')).toBeVisible()
  await expect(page.getByRole('button', { name: 'Filter by genre: 2 genres' })).toBeVisible()
  await expect(styleFilter(page)).toHaveCount(0)

  // Back to one family: its styles return.
  await page.getByRole('checkbox', { name: 'Electronic' }).uncheck()
  await expect(page).toHaveURL(/[?&]family=jazz-blues\b/)
  await expect(page).not.toHaveURL(/family=electronic/)
  await page.keyboard.press('Escape')
  await page.getByRole('button', { name: 'Filter by style: All styles' }).click()
  await expect(styleOptions(page)).toHaveText(['Jazz'])
})

test('a link from before families carries only genre, and both controls still show it', async ({
  page,
}) => {
  await page.goto('/events?genre=techno')
  await expect(eventHeading(page, 'Techno Rave')).toBeVisible()

  // A genre in the URL opens the section on a phone too, and the toggle counts it.
  await expect(page.getByRole('button', { name: 'More filters (1)' })).toHaveAttribute(
    'aria-expanded',
    'true',
  )
  await expect(page.getByRole('button', { name: 'Filter by genre: Electronic' })).toBeVisible()
  await expect(page.getByRole('button', { name: 'Filter by style: Techno' })).toBeVisible()
})

test('a style-only link with two styles of one family shows that family and both ticked', async ({
  page,
}) => {
  await page.goto('/events?genre=techno&genre=house')
  await expect(eventHeading(page, 'Techno Or House')).toBeVisible()

  await expect(page.getByRole('button', { name: 'Filter by genre: Electronic' })).toBeVisible()
  await page.getByRole('button', { name: 'Filter by style: 2 styles' }).click()
  await expect(page.getByRole('checkbox', { name: 'Techno' })).toBeChecked()
  await expect(page.getByRole('checkbox', { name: 'House' })).toBeChecked()
})

test('filters by several districts, any of them matching', async ({ page }) => {
  await page.goto('/events')
  await expect(eventHeading(page, 'Default Event A')).toBeVisible()

  await openMoreFilters(page)
  await page.getByRole('button', { name: 'Filter by district: All districts' }).click()
  await page.getByRole('checkbox', { name: 'Neukölln' }).check()

  await expect(page).toHaveURL(/[?&]district=neukoelln\b/)
  await expect(eventHeading(page, 'Neukölln Night')).toBeVisible()

  // The URL keeps the list's alphabetical order, whatever the order of the ticks.
  await page.getByRole('checkbox', { name: 'Kreuzberg' }).check()
  await expect(page).toHaveURL(/district=kreuzberg&district=neukoelln\b/)
  await expect(eventHeading(page, 'Kreuzberg Or Neukölln')).toBeVisible()
  await page.keyboard.press('Escape')
  await expect(page.getByRole('button', { name: 'Filter by district: 2 districts' })).toBeVisible()
})

test('filters by venue type, any of several', async ({ page }) => {
  await page.goto('/events')
  await expect(eventHeading(page, 'Default Event A')).toBeVisible()

  await openMoreFilters(page)
  await page.getByRole('button', { name: 'Filter by venue type: All venue types' }).click()
  await page.getByRole('checkbox', { name: 'Club' }).check()

  await expect(page).toHaveURL(/[?&]venueType=club\b/)
  await expect(eventHeading(page, 'Club Night')).toBeVisible()

  // The URL keeps the list's display order, whatever the order of the ticks.
  await page.getByRole('checkbox', { name: 'Bar' }).check()
  await expect(page).toHaveURL(/venueType=club&venueType=bar\b/)
  await expect(eventHeading(page, 'Club Or Bar')).toBeVisible()
  await page.keyboard.press('Escape')
  await expect(
    page.getByRole('button', { name: 'Filter by venue type: 2 venue types' }),
  ).toBeVisible()
  await expect(page.getByRole('button', { name: 'More filters (1)' })).toBeVisible()
})

test('filters by room size, any of several', async ({ page }) => {
  await page.goto('/events')
  await expect(eventHeading(page, 'Default Event A')).toBeVisible()

  await openMoreFilters(page)
  await page.getByRole('button', { name: 'Filter by room size: All room sizes' }).click()
  await page.getByRole('checkbox', { name: 'Small rooms, up to 250' }).check()
  await expect(page).toHaveURL(/[?&]sizeClass=small\b/)
  await expect(eventHeading(page, 'Small Room')).toBeVisible()

  await page.getByRole('checkbox', { name: 'Medium, 251 to 999' }).check()
  await expect(eventHeading(page, 'Small Or Medium')).toBeVisible()
  await page.keyboard.press('Escape')
  await expect(page.getByRole('button', { name: 'Filter by room size: 2 room sizes' })).toBeVisible()
  await expect(page.getByRole('button', { name: 'More filters (1)' })).toBeVisible()
})

test("filters by the venue's access: one wheelchair level, then tags", async ({ page }) => {
  await page.goto('/events')
  await expect(eventHeading(page, 'Default Event A')).toBeVisible()

  await openMoreFilters(page)
  await page.getByRole('button', { name: 'Filter by access: Any access' }).click()
  await page.getByRole('radio', { name: 'At least partly' }).check()

  await expect(page).toHaveURL(/[?&]wheelchair=partial\b/)
  await expect(eventHeading(page, 'At Least Partly')).toBeVisible()

  await page.getByRole('checkbox', { name: 'Lift' }).check()
  await expect(page).toHaveURL(/[?&]access=lift\b/)
  await expect(eventHeading(page, 'Step-Free With Lift')).toBeVisible()
  await page.keyboard.press('Escape')
  await expect(page.getByRole('button', { name: 'Filter by access: 2 access filters' })).toBeVisible()
  // One control, so it counts once.
  await expect(page.getByRole('button', { name: 'More filters (1)' })).toBeVisible()
})

test('filters by price range', async ({ page }) => {
  await page.goto('/events')
  await expect(eventHeading(page, 'Default Event A')).toBeVisible()

  // A bound applies on Enter or when it is left; there is no Apply button any more.
  await openMoreFilters(page)
  await page.getByLabel('Minimum presale price').fill('10')
  await page.getByLabel('Maximum presale price').fill('30')
  await page.getByLabel('Maximum presale price').press('Enter')

  await expect(page).toHaveURL(/[?&]minPrice=10\b/)
  await expect(page).toHaveURL(/[?&]maxPrice=30\b/)
  await expect(eventHeading(page, 'Cheap Gig')).toBeVisible()
})

test('filters by a date range, applying each bound as it is picked', async ({ page }) => {
  await page.goto('/events')
  await expect(eventHeading(page, 'Default Event A')).toBeVisible()

  // Relative to today: a fixed `to` in the past turns into the past-range case the mock answers
  // with "Gig Last Month".
  const from = isoDaysFromNow(1)
  const to = isoDaysFromNow(30)

  // Native date inputs apply on change, so the earliest bound alone already narrows the list.
  await page.getByLabel('From', { exact: true }).fill(from)

  await expect(page).toHaveURL(new RegExp(`[?&]from=${from}\\b`))
  await expect(eventHeading(page, 'Gig From Date')).toBeVisible()

  await page.getByLabel('To', { exact: true }).fill(to)

  await expect(page).toHaveURL(new RegExp(`[?&]to=${to}\\b`))
  await expect(eventHeading(page, 'Gig In Range')).toBeVisible()
  await expect(eventHeading(page, 'Default Event A')).toHaveCount(0)
})

test('applies a date preset, marks it pressed, and clears it on a second click', async ({
  page,
}) => {
  const today = new Intl.DateTimeFormat('en-CA', { timeZone: 'Europe/Berlin' }).format(new Date())
  await page.goto('/events')
  await expect(eventHeading(page, 'Default Event A')).toBeVisible()

  const todayPreset = page.getByRole('button', { name: 'Today', exact: true })
  await todayPreset.click()

  // A preset is nothing but the two bounds, so it lands in the URL like any other filter.
  await expect(page).toHaveURL(new RegExp(`[?&]from=${today}\\b`))
  await expect(page).toHaveURL(new RegExp(`[?&]to=${today}\\b`))
  await expect(eventHeading(page, 'Gig In Range')).toBeVisible()
  await expect(todayPreset).toHaveAttribute('aria-pressed', 'true')
  // The date inputs and the preset are two views of the same state.
  await expect(page.getByLabel('From', { exact: true })).toHaveValue(today)

  await todayPreset.click()

  await expect(page).not.toHaveURL(/[?&]from=/)
  await expect(todayPreset).toHaveAttribute('aria-pressed', 'false')
  await expect(eventHeading(page, 'Default Event A')).toBeVisible()
})

test('each preset sends its own range and only one reads as pressed', async ({ page }) => {
  await page.goto('/events')
  await expect(eventHeading(page, 'Default Event A')).toBeVisible()

  await page.getByRole('button', { name: 'Next 7 days' }).click()

  await expect(page.getByRole('button', { name: 'Next 7 days' })).toHaveAttribute(
    'aria-pressed',
    'true',
  )
  await expect(page.getByRole('button', { name: 'Today', exact: true })).toHaveAttribute(
    'aria-pressed',
    'false',
  )

  // "Next 7 days" spans a week, so its bounds differ — unlike Today's single day.
  const url = new URL(page.url())
  expect(url.searchParams.get('from')).not.toBe(url.searchParams.get('to'))
})

test('bounds the date inputs so the range cannot invert', async ({ page }) => {
  await page.goto('/events?from=2099-09-01&to=2099-09-30')
  await expect(eventHeading(page, 'Gig In Range')).toBeVisible()

  // `min`/`max` come from the sibling bound, so the browser enforces from <= to for us.
  await expect(page.getByLabel('From', { exact: true })).toHaveAttribute('max', '2099-09-30')
  await expect(page.getByLabel('To', { exact: true })).toHaveAttribute('min', '2099-09-01')
})

test('leaves both date bounds open into the past, so the archive is reachable', async ({
  page,
}) => {
  await page.goto('/events')

  // The default is still upcoming-only, but that is the BFF's doing when no range is sent.
  await expect(page.getByLabel('From', { exact: true })).not.toHaveAttribute('min', /./)
  await expect(page.getByLabel('To', { exact: true })).not.toHaveAttribute('min', /./)
})

test('browses past events from an explicit range', async ({ page }) => {
  const errors = collectPageErrors(page)
  await page.goto(`/events?from=${isoDaysFromNow(-60)}&to=${isoDaysFromNow(-30)}`)

  await expect(eventHeading(page, 'Gig Last Month')).toBeVisible()
  expect(errors, 'unexpected uncaught exceptions').toEqual([])
})

test('a past range reads latest first, and the visitor can flip it', async ({ page }) => {
  const sorts: (string | null)[] = []
  page.on('request', (request) => {
    const url = new URL(request.url())
    // The "Running for weeks" block's request sends no sort (#6906); the page's request is the one to read.
    if (url.pathname.endsWith('/api/events') && !url.searchParams.has('folded')) {
      sorts.push(url.searchParams.get('sort'))
    }
  })
  const range = `from=${isoDaysFromNow(-60)}&to=${isoDaysFromNow(-30)}`
  await page.goto(`/events?${range}`)

  const sort = page.getByRole('group', { name: 'Sort' })
  await expect(sort.getByRole('button', { name: 'Date, latest first' })).toHaveAttribute(
    'aria-pressed',
    'true',
  )
  expect(sorts.at(-1)).toBe('eventDate,desc')

  // One Date button: pressing the active order flips its direction (#2763).
  await sort.getByRole('button', { name: 'Date, latest first' }).click()
  await expect(page).toHaveURL(new RegExp(`\\?${range}&sort=eventDate,asc$`))
  await expect(sort.getByRole('button', { name: 'Date, earliest first' })).toHaveAttribute(
    'aria-pressed',
    'true',
  )
  // Earliest first is the API's default, so the request carries no sort.
  await expect.poll(() => sorts.at(-1)).toBeNull()
})

test('the upcoming list sorts by date or by newest added', async ({ page }) => {
  const sorts: (string | null)[] = []
  page.on('request', (request) => {
    const url = new URL(request.url())
    // The "Running for weeks" block's request sends no sort (#6906); the page's request is the one to read.
    if (url.pathname.endsWith('/api/events') && !url.searchParams.has('folded')) {
      sorts.push(url.searchParams.get('sort'))
    }
  })
  await page.goto('/events')

  await expect(eventHeading(page, 'Default Event A')).toBeVisible()
  const sort = page.getByRole('group', { name: 'Sort' })
  await expect(sort.getByRole('button', { name: 'Date', exact: true })).toHaveAttribute(
    'aria-pressed',
    'true',
  )
  await expect(sort.getByRole('button', { name: /latest first/ })).toHaveCount(0)

  await sort.getByRole('button', { name: 'Newest added' }).click()
  await expect(page).toHaveURL(/\?sort=createdAt,desc$/)
  await expect.poll(() => sorts.at(-1)).toBe('createdAt,desc')
})

test('hides sold-out events when the toggle is pressed', async ({ page }) => {
  await page.goto('/events')
  await expect(eventHeading(page, 'Default Event A')).toBeVisible()

  await openMoreFilters(page)
  const toggle = page.getByRole('button', { name: 'Hide sold out' })
  await toggle.click()

  await expect(toggle).toHaveAttribute('aria-pressed', 'true')
  await expect(page).toHaveURL(/[?&]excludeSoldOut=true\b/)
  await expect(eventHeading(page, 'Available Only')).toBeVisible()
  await expect(eventHeading(page, 'Default Event A')).toHaveCount(0)
})

test('shows only free events when the toggle is pressed, and not on a second press', async ({
  page,
}) => {
  await page.goto('/events')
  await expect(eventHeading(page, 'Default Event A')).toBeVisible()

  await openMoreFilters(page)
  const toggle = page.getByRole('button', { name: 'Free only' })
  await toggle.click()

  await expect(page).toHaveURL(/[?&]free=true\b/)
  await expect(eventHeading(page, 'Free Show')).toBeVisible()
  await expect(eventHeading(page, 'Default Event A')).toHaveCount(0)

  await toggle.click()
  await expect(page).not.toHaveURL(/free=/)
  await expect(toggle).toHaveAttribute('aria-pressed', 'false')
})

test('clear all empties the query, and only appears when something is set', async ({ page }) => {
  await page.goto('/events')
  await expect(eventHeading(page, 'Default Event A')).toBeVisible()
  await expect(page.getByRole('button', { name: 'Clear all', exact: true })).toHaveCount(0)

  await page.goto('/events?venue=lido&free=true&from=2099-09-01')
  await expect(page.getByRole('button', { name: 'More filters (2)' })).toBeVisible()
  await page.getByRole('button', { name: 'Clear all', exact: true }).click()

  await expect(page).toHaveURL(/\/events$/)
  await expect(page.getByRole('button', { name: 'More filters', exact: true })).toBeVisible()
})

test('the second-tier filters start closed, and the toggle opens them', async ({ page }) => {
  await page.goto('/events')
  await expect(eventHeading(page, 'Default Event A')).toBeVisible()

  const toggle = page.getByRole('button', { name: 'More filters' })
  await expect(toggle).toHaveAttribute('aria-expanded', 'false')
  await expect(venueFilter(page)).toBeHidden()

  await toggle.click()
  await expect(toggle).toHaveAttribute('aria-expanded', 'true')
  await expect(venueFilter(page)).toBeVisible()
})

test('shows the empty state when no events match', async ({ page }) => {
  await page.goto('/events')
  await expect(eventHeading(page, 'Default Event A')).toBeVisible()

  await page.getByRole('searchbox').fill('nothing')
  await page.getByRole('searchbox').press('Enter')

  // Brand-voice empty state; match a stable substring so the wording can flex.
  await expect(page.getByText(/nothing matches/i)).toBeVisible()
  await expect(eventHeading(page, 'Default Event A')).toHaveCount(0)
})

test('the empty state offers a way out of the filters', async ({ page }) => {
  // The message alone was a dead end under a filter bar six rows tall on a phone (#1266).
  await page.goto('/events?q=nothing')
  await expect(page.getByText(/nothing matches/i)).toBeVisible()

  await expect(page.getByRole('link', { name: 'See what is on today' })).toBeVisible()
  await page.getByRole('button', { name: 'Clear all filters' }).click()

  await expect(page).toHaveURL(/\/events$/)
  await expect(eventHeading(page, 'Default Event A')).toBeVisible()
})

test('a page past the last one lands on the last page, not on an empty state', async ({ page }) => {
  // The list shortens every night, so a shared link or a crawler's `?page=` can outlive its own
  // range; "nothing matches those filters" names the wrong cause and leaves no pager (#1267).
  await page.goto('/events?page=99999')

  await expect(page).toHaveURL(/[?&]page=1(&|$)/)
  await expect(eventHeading(page, 'Second Page Event')).toBeVisible()
  await expect(page.getByText(/nothing matches/i)).toHaveCount(0)
})

test('shows more events under the list, keeping the scroll position', async ({ page }) => {
  const errors = collectPageErrors(page)
  await page.goto('/events')

  const showMore = page.getByRole('link', { name: 'Show more events' })
  await expect(eventHeading(page, 'Default Event A')).toBeVisible()

  await showMore.scrollIntoViewIfNeeded()
  const scrolled = await page.evaluate(() => window.scrollY)
  await showMore.click()

  await expect(page).toHaveURL(/[?&]page=1\b/)
  await expect(eventHeading(page, 'Second Page Event')).toBeVisible()
  await expect(eventHeading(page, 'Default Event A')).toBeVisible()
  await expect(showMore).toHaveCount(0)
  expect(await page.evaluate(() => window.scrollY)).toBeGreaterThanOrEqual(scrolled)
  expect(errors, 'unexpected uncaught exceptions').toEqual([])
})

test('counts the results, with the plural agreeing with the count', async ({ page }) => {
  // Exact matches: an unpluralised message renders both branches ("1 event found | 1 events
  // found"), which contains the singular. The German side is in i18n.spec.ts. The unfiltered
  // feed reports 21 across two pages; `jazz` returns one.
  await page.goto('/events')
  await expect(page.getByText('21 events found', { exact: true })).toBeVisible()

  await page.getByRole('searchbox').fill('jazz')
  await page.getByRole('searchbox').press('Enter')

  await expect(page.getByText('1 event found', { exact: true })).toBeVisible()
})
