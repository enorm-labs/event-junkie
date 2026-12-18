import { expect, type Page, type Route, test } from './test'
import { outlastRetries } from './retry'

/**
 * Home page feeds with a mocked BFF. Two independent feeds on mount:
 * Today     GET /api/events/today        (an EventSummary[] array)
 * Upcoming  GET /api/events?from=&size=12 (an EventPage; the view reads .content)
 * Each has its own loading / error / empty / list state. The matchers do not overlap.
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

/** Build an EventPage payload from a list of event titles (for the Upcoming feed). */
function eventPage(titles: string[]) {
  return {
    content: titles.map((title) => ({ slug: slugify(title), title, eventDate: '2026-08-15' })),
    page: 0,
    size: 12,
    totalElements: titles.length,
    totalPages: titles.length ? 1 : 0,
  }
}

const todayFeed = /\/api\/events\/today/
const upcomingFeed = /\/api\/events(\?(?!.*folded=true)|$)/

const todayEvents = [
  { slug: 'tonight-show', title: 'Tonight Show', eventDate: '2026-07-01', startTime: '21:00' },
]

test.beforeEach(async ({ page }) => {
  await page.route(todayFeed, (route) => json(route, todayEvents))
  await page.route(upcomingFeed, (route) =>
    json(route, eventPage(['Upcoming One', 'Upcoming Two'])),
  )
})

const eventHeading = (page: Page, name: string) => page.getByRole('heading', { level: 3, name })

test('renders the today and upcoming feeds', async ({ page }) => {
  const errors = collectPageErrors(page)
  await page.goto('/')

  await expect(page.getByRole('heading', { level: 2, name: 'Today', exact: true })).toBeVisible()
  await expect(page.getByRole('heading', { level: 2, name: 'Upcoming' })).toBeVisible()
  // The count sits beside the heading, not in its name.
  await expect(page.getByText('1 event', { exact: true })).toBeVisible()

  await expect(eventHeading(page, 'Tonight Show')).toBeVisible()
  await expect(eventHeading(page, 'Upcoming One')).toBeVisible()
  await expect(eventHeading(page, 'Upcoming Two')).toBeVisible()
  expect(errors, 'unexpected uncaught exceptions').toEqual([])
})

test('the hero leads to the events list first, with the calendar and the map beside it', async ({ page }) => {
  await page.goto('/')

  // The primary way in is the list (#366); the calendar and the map follow it.
  const hero = page.getByRole('main')
  await expect(hero.getByRole('link', { name: 'Events', exact: true })).toHaveAttribute(
    'href',
    '/en/events',
  )
  await expect(hero.getByRole('link', { name: 'Calendar', exact: true })).toHaveAttribute(
    'href',
    '/en/calendar',
  )
  await expect(hero.getByRole('link', { name: 'Map', exact: true })).toHaveAttribute('href', '/en/map')

  await hero.getByRole('link', { name: 'Events', exact: true }).click()
  await expect(page).toHaveURL(/\/en\/events$/)
})

test('the upcoming feed ends in a link to the full list', async ({ page }) => {
  await page.goto('/')

  await expect(eventHeading(page, 'Upcoming Two')).toBeVisible()
  await page.getByRole('link', { name: 'See all upcoming events' }).click()
  await expect(page).toHaveURL(/\/en\/events$/)
})

test('shows empty states when both feeds are empty', async ({ page }) => {
  await page.route(todayFeed, (route) => json(route, []))
  await page.route(upcomingFeed, (route) => json(route, eventPage([])))

  await page.goto('/')

  // Empty-state copy is in the brand voice; assert on a stable substring so wording can flex.
  await expect(page.getByText(/nothing on today/i)).toBeVisible()
  await expect(page.getByText(/nothing upcoming/i)).toBeVisible()
})

test('shows an error in one feed without affecting the other', async ({ page }) => {
  // Today fails; Upcoming keeps the default (successful) mock.
  await page.route(todayFeed, (route) => json(route, { message: 'boom' }, 500))
  await page.clock.install()

  await page.goto('/')

  await expect(page.getByText(/back in a moment/i)).toBeVisible()
  await expect(eventHeading(page, 'Upcoming One')).toBeVisible()
  await outlastRetries(page, page.getByText(/couldn't load today's events/i))
})

test('a feed that fails while the server restarts loads without a reload (#3569)', async ({
  page,
}) => {
  let failures = 2
  await page.route(todayFeed, (route) =>
    failures-- > 0 ? json(route, { message: 'restarting' }, 503) : json(route, todayEvents),
  )
  await page.clock.install()

  await page.goto('/')

  await expect(page.getByText('Event Junkie is back in a moment. Retrying…')).toBeVisible()
  await outlastRetries(page, eventHeading(page, 'Tonight Show'))
  await expect(page.getByText(/back in a moment/i)).toHaveCount(0)
  await expect(page.getByText(/couldn't load/i)).toHaveCount(0)
})

test('navigates to an event detail from a feed card', async ({ page }) => {
  await page.route(/\/api\/events\/tonight-show/, (route) =>
    json(route, { slug: 'tonight-show', title: 'Tonight Show', eventDate: '2026-07-01' }),
  )

  await page.goto('/')

  await page.getByRole('link', { name: /Tonight Show/ }).click()

  await expect(page).toHaveURL(/\/events\/tonight-show$/)
  await expect(page.getByRole('heading', { level: 1, name: 'Tonight Show' })).toBeVisible()
})

test('long titles truncate inside the feed instead of widening the page', async ({ page }) => {
  // The feed grid had no explicit `grid-cols-1`, so below `sm` its single track sized to
  // min-content, and a `truncate` heading's min-content is the whole untruncated string: one long
  // title stretched the track to ~1600px. Numbered `grid-cols-*` resolve to `minmax(0, 1fr)`.
  // Needs real cards, hence the mocked feeds.
  const longTitle = 'An Extraordinarily Long Event Title That Should Truncate Rather Than Expand'
  await page.route(todayFeed, (route) =>
    json(route, [
      {
        slug: 'long-one',
        title: longTitle,
        subtitle: 'A subtitle that is also considerably longer than any narrow viewport allows',
        eventDate: '2026-07-01',
        startTime: '21:00',
        venue: { slug: 'a-venue', name: 'A Venue With A Notably Long Name Attached To It' },
      },
    ]),
  )

  await page.goto('/')
  await expect(eventHeading(page, longTitle)).toBeVisible()

  const overflow = await page.evaluate(
    () => document.documentElement.scrollWidth - document.documentElement.clientWidth,
  )
  expect(overflow, 'page scrolls horizontally').toBe(0)

  // And the card itself stays inside the viewport rather than being clipped by an ancestor.
  const card = page.getByRole('link', { name: new RegExp(longTitle.slice(0, 30)) })
  const box = await card.boundingBox()
  const viewport = page.viewportSize()
  expect(box && viewport && box.x + box.width).toBeLessThanOrEqual(viewport!.width)
})

/** Today on a busy day: more events than the section's cap of six cards, or twelve rows (#2321). */
const busyNight = Array.from({ length: 15 }, (_, i) => ({
  slug: `night-${i + 1}`,
  title: `Night ${i + 1}`,
  eventDate: '2026-07-01',
  startTime: '21:00',
}))

test('a busy Today shows six cards, and the button reveals the rest', async ({ page }) => {
  await page.route(todayFeed, (route) => json(route, busyNight))
  await page.goto('/')

  await expect(eventHeading(page, 'Night 6')).toBeVisible()
  await expect(eventHeading(page, 'Night 7')).toHaveCount(0)

  await page.getByRole('button', { name: 'Show all of today' }).click()

  await expect(eventHeading(page, 'Night 15')).toBeVisible()
  await expect(page.getByRole('button', { name: /show all/i })).toHaveCount(0)
  // The button is gone, so focus lands on the first event it revealed.
  await expect(page.getByRole('link', { name: /Night 7\b/ })).toBeFocused()
})

test('the compact view caps Today at twelve rows', async ({ page }) => {
  await page.route(todayFeed, (route) => json(route, busyNight))
  await page.addInitScript(() => localStorage.setItem('view', 'compact'))
  await page.goto('/')

  await expect(page.getByRole('link', { name: /Night 12\b/ })).toBeVisible()
  await expect(page.getByRole('link', { name: /Night 13\b/ })).toHaveCount(0)
  await expect(page.getByRole('button', { name: 'Show all of today' })).toBeVisible()
})

test('Today at the cap shows every event and no button', async ({ page }) => {
  await page.route(todayFeed, (route) => json(route, busyNight.slice(0, 6)))
  await page.goto('/')

  await expect(eventHeading(page, 'Night 6')).toBeVisible()
  await expect(page.getByRole('button', { name: /show all/i })).toHaveCount(0)
})

test('the header stays on screen after scrolling down a long feed', async ({ page }) => {
  await page.route(todayFeed, (route) => json(route, busyNight))
  await page.goto('/')
  await page.getByRole('button', { name: 'Show all of today' }).click()
  await eventHeading(page, 'Night 15').scrollIntoViewIfNeeded()

  expect(await page.evaluate(() => window.scrollY)).toBeGreaterThan(0)
  const box = await page.getByRole('navigation', { name: 'Main' }).boundingBox()
  expect(box?.y, 'the header nav scrolled away').toBeGreaterThanOrEqual(0)
  expect(box?.y).toBeLessThan(20)
})

test('the scroll padding clears the sticky header at every width', async ({ page }) => {
  // main.css fixes `scroll-padding-top` rather than measuring the header. The header is tallest at
  // 320px, where the controls wrap, and in German from `lg`, where the links are longest.
  for (const [locale, width] of [
    ['en', 320],
    ['en', 768],
    ['de', 1024],
    ['de', 1280],
  ] as const) {
    await page.setViewportSize({ width, height: 800 })
    await page.goto(`/${locale}/about`)
    const { header, padding } = await page.evaluate(() => ({
      header: document.querySelector('header')!.getBoundingClientRect().height,
      padding: parseFloat(getComputedStyle(document.documentElement).scrollPaddingTop),
    }))
    expect(padding, `${locale} at ${width}px`).toBeGreaterThanOrEqual(header)
  }
})
