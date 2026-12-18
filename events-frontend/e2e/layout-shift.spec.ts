import { expect, type Page, type Route, test } from './test'

/**
 * A page must not move while it loads. The fetch is held back so the loading state paints first,
 * as a visitor on a slow line sees it. A footer painted before the content dropped when it arrived,
 * which scored 0.3 to 0.8 (#1207), so `App.vue` renders it once the view has loaded (#2567).
 */

// eslint-disable-next-line playwright/no-skipped-test -- the Layout Instability API is Chromium's alone
test.skip(({ browserName }) => browserName !== 'chromium', 'layout-shift entries are Chromium-only')

/**
 * A tenth of Google's 0.1 line. The mocks leave a fixed page at about 0.001, and the filter bar's
 * wrap scored 0.07: a budget of 0.1 would not see it (#1830).
 */
const BUDGET = 0.02

/** A 1x1 PNG, so every card renders a real `<picture>` without a backend or a fixture file. */
const PIXEL = Buffer.from(
  'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8DwHwAFAAH/q842iQAAAABJRU5ErkJggg==',
  'base64',
)

const events = Array.from({ length: 20 }, (_, i) => ({
  slug: `shift-gig-${i + 1}`,
  title: `Shift Gig ${i + 1}`,
  eventDate: '2026-08-15',
  startTime: '20:00',
  imageUrl: `/api/images/shift-${i + 1}/512.png`,
  venue: { slug: 'mock-venue', name: 'Mock Venue', city: 'Berlin' },
}))

/** The longest names on staging: the venue select grows to the widest option. */
const venues = [
  "Monster Ronson's Ichiban Karaoke",
  'Eschschloraque Rümschrümp',
  'Berghain / Panorama Bar',
  'Kulturhaus Insel Berlin',
].map((name) => ({ slug: name.toLowerCase().replace(/\W+/g, '-'), name, city: 'Berlin' }))

const genres = [
  { slug: 'progressive-psytrance', name: 'Progressive Psytrance', family: 'electronic' },
  { slug: 'techno', name: 'Techno', family: 'electronic' },
]

function json(route: Route, body: unknown, delayMs = 0): Promise<void> {
  const fulfil = () =>
    route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(body) })
  return delayMs ? new Promise((resolve) => setTimeout(resolve, delayMs)).then(fulfil) : fulfil()
}

test.beforeEach(async ({ page }) => {
  await page.addInitScript(() => {
    const scores = ((window as unknown as { __shifts: number[] }).__shifts = [])
    new PerformanceObserver((list) => {
      for (const entry of list.getEntries() as (PerformanceEntry & {
        value: number
        hadRecentInput: boolean
      })[]) {
        if (!entry.hadRecentInput) scores.push(entry.value)
      }
    }).observe({ type: 'layout-shift', buffered: true })
  })
  await page.route('**/api/images/**', (route) =>
    route.fulfill({ status: 200, contentType: 'image/png', body: PIXEL }),
  )
  await page.route(/\/api\/events(\?(?!.*folded=true)|$)/, (route) =>
    json(route, { content: events, page: 0, size: 20, totalElements: 20, totalPages: 1 }, 500),
  )
  await page.route(/\/api\/events\/shift-gig-1$/, (route) =>
    json(route, { ...events[0], intrinsicWidth: 800, intrinsicHeight: 1000 }, 500),
  )
  await page.route(/\/api\/events\/no-such-gig$/, (route) =>
    new Promise((resolve) => setTimeout(resolve, 500)).then(() =>
      route.fulfill({ status: 404, contentType: 'application/json', body: '{}' }),
    ),
  )
  // After the events, as on staging: the options change the bar's size under a rendered grid.
  await page.route(/\/api\/genres/, (route) => json(route, genres, 800))
  await page.route(/\/api\/venues/, (route) =>
    json(route, { content: venues, page: 0, size: 500, totalElements: 4, totalPages: 1 }, 800),
  )
})

/** The layout shift the page has scored, once two animation frames have passed after the content. */
async function cumulativeShift(page: Page): Promise<number> {
  return page.evaluate(
    () =>
      new Promise<number>((resolve) =>
        requestAnimationFrame(() =>
          requestAnimationFrame(() =>
            resolve(
              (window as unknown as { __shifts: number[] }).__shifts.reduce((a, b) => a + b, 0),
            ),
          ),
        ),
      ),
  )
}

for (const [label, path] of [
  ['', '/events'],
  [', with a genre family chosen', '/events?family=electronic'],
]) {
  test(`the events list does not move when its results and filters arrive${label}`, async ({
    page,
  }) => {
    const venuesArrived = page.waitForResponse(/\/api\/venues/)
    await page.goto(path)
    await expect(page.getByRole('heading', { level: 2, name: 'Shift Gig 20' })).toBeVisible()
    // The response, not an option: below `sm` the venue select is in the closed sheet (#2890).
    await (await venuesArrived).finished()

    expect(await cumulativeShift(page)).toBeLessThan(BUDGET)
  })
}

test('an event page does not move when its event arrives', async ({ page }) => {
  await page.goto('/events/shift-gig-1')
  await expect(page.getByRole('heading', { level: 1, name: 'Shift Gig 1' })).toBeVisible()

  expect(await cumulativeShift(page)).toBeLessThan(BUDGET)
})

test.describe('a page shorter than the viewport', () => {
  test.use({ viewport: { width: 1440, height: 900 } })

  test('shows its footer once loaded, and the footer stays put', async ({ page }) => {
    await page.goto('/events/no-such-gig')
    await expect(page.getByRole('heading', { level: 1, name: 'Event not found' })).toBeVisible()

    const footer = page.getByRole('contentinfo')
    await expect(footer).toBeInViewport()
    const top = (await footer.boundingBox())!.y

    // eslint-disable-next-line playwright/no-wait-for-timeout -- the claim is that nothing moves in this second
    await page.waitForTimeout(1000)
    expect((await footer.boundingBox())!.y).toBe(top)
    expect(await cumulativeShift(page)).toBeLessThan(BUDGET)
  })

  test('does not move when a link opens a view that loads', async ({ page }) => {
    await page.goto('/events/no-such-gig')
    await expect(page.getByRole('contentinfo')).toBeInViewport()
    // Only the navigation is under test. Chrome ignores a shift within 500 ms of the click, not later.
    await page.evaluate(() => ((window as unknown as { __shifts: number[] }).__shifts.length = 0))

    const upcoming = page.waitForResponse(/\/api\/events\?/)
    await page.getByRole('link', { name: 'Back to home' }).click()
    await upcoming
    await expect(page.getByRole('contentinfo')).toBeAttached()

    expect(await cumulativeShift(page)).toBeLessThan(BUDGET)
  })
})
