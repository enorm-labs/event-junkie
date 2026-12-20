import process from 'node:process'
import { eventDetail, json, mockBff } from './bff-mocks'
import { expect, type Page, test } from './test'

/**
 * Screenshot tests for the layout: spacing, rules and type that no behaviour test asserts (#6838, #6858). A change
 * that moves a gap or adds a line fails here with a diff image in the Playwright report.
 *
 * The baselines are rendered in the Playwright image CI runs, so a run elsewhere would compare another OS's font
 * rendering and fail on every pixel. Chromium only: the subject is our CSS, not five engines. After an intended
 * change, `npm run test:visual:update` renders new baselines in that image; commit them with the change.
 */
test.beforeEach(() => {
  // eslint-disable-next-line playwright/no-skipped-test -- a baseline from another OS or engine differs in every glyph
  test.skip(
    test.info().project.name !== 'chromium' || process.platform !== 'linux',
    'baselines are Linux Chromium, rendered in the Playwright image',
  )
})

/** The mocked night's afternoon in Berlin, so "Tonight" and every relative date read the same on each run. */
const NOW = new Date('2026-08-15T12:00:00Z')

const PAGES = [
  { name: 'events', path: '/en/events', view: 'poster' },
  { name: 'events-compact', path: '/en/events', view: 'compact' },
  { name: 'event', path: '/en/events/tonight-show', view: 'poster' },
  { name: 'venues', path: '/en/venues', view: 'poster' },
  { name: 'search', path: '/en/search?q=mock', view: 'poster' },
] as const

/** `override` runs after mockBff, so a route it adds is the one Playwright consults first. */
async function open(
  page: Page,
  path: string,
  view: string,
  override?: () => Promise<void>,
): Promise<void> {
  await page.clock.setFixedTime(NOW)
  await page.addInitScript((stored) => {
    localStorage.setItem('theme', 'light')
    localStorage.setItem('view', stored)
  }, view)
  await mockBff(page)
  await override?.()
  await page.goto(path)
  // toHaveScreenshot then waits for two identical frames, so a list still rendering is not captured.
  await expect(page.locator('h1')).toBeVisible()
  await page.evaluate(() => document.fonts.ready)
}

for (const width of [1280, 390]) {
  test.describe(`at ${width} px`, () => {
    test.use({ viewport: { width, height: 900 }, colorScheme: 'light', timezoneId: 'Europe/Berlin' })

    for (const { name, path, view } of PAGES) {
      test(name, async ({ page }) => {
        await open(page, path, view)
        await expect(page).toHaveScreenshot(`${name}-${width}.png`, { fullPage: true })
      })
    }
  })
}

// The event page's link row, which wrapped on a phone (#6958, #6977): German at 360 px is the tightest case (#6989).
test.describe('at 360 px', () => {
  test.use({ viewport: { width: 360, height: 900 }, colorScheme: 'light', timezoneId: 'Europe/Berlin' })

  test('event links, German', async ({ page }) => {
    await open(page, '/de/events/tonight-show', 'poster', () =>
      page.route(/\/api\/events\/tonight-show(\?|$)/, (route) =>
        json(route, {
          ...eventDetail,
          ticketUrl: 'https://tickets.example.de/tonight-show',
          sourceUrl: 'https://venue.example.de/tonight-show',
        }),
      ),
    )
    await expect(page).toHaveScreenshot('event-links-de-360.png', { fullPage: true })
  })
})
