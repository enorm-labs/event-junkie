import { expect, type Page, test } from './test'
import { sectionLink, wordmarkLines } from './header-nav'

/**
 * Resilient smoke suite, deliberately shallow: the app boots, the router mounts each static view,
 * the shared chrome renders. Nothing about data-driven content, so it survives UI churn; detail
 * routes are covered by detail-routes.spec.ts, which mocks the BFF. The BFF is not running, so
 * `onMounted` API calls fail by design and the views render their error state; assertions are on
 * uncaught exceptions (`pageerror`) only, the true "the app broke" signal.
 */

/** Static routes and the stable <h1> each is expected to mount. */
// `path` is what a visitor types, `url` where they end up: routes are locale-prefixed (ADR-013
// §Decision 2) and home is `/en`, not `/en/`. Pinned to English as the stable handle (AGENTS.md
// §Testing, locale strategy). Listed in header order, so the nav walk reads left to right.
const staticRoutes = [
  // `nav` is the accessible name of the nav link — home's is the brand logo, not "Home".
  { path: '/', url: '/en', name: 'home', nav: 'Event Junkie', heading: 'Event Junkie' },
  { path: '/events', url: '/en/events', name: 'events', nav: 'Events', heading: 'Events' },
  {
    path: '/calendar',
    url: '/en/calendar',
    name: 'calendar',
    nav: 'Calendar',
    heading: 'Calendar',
  },
  { path: '/map', url: '/en/map', name: 'map', nav: 'Map', heading: 'Map' },
  { path: '/venues', url: '/en/venues', name: 'venues', nav: 'Venues', heading: 'Venues' },
  {
    path: '/promoters',
    url: '/en/promoters',
    name: 'promoters',
    nav: 'Promoters',
    heading: 'Promoters',
  },
  { path: '/about', url: '/en/about', name: 'about', nav: 'About', heading: 'About' },
] as const

/** Attach an uncaught-exception collector before navigation. */
function collectPageErrors(page: Page): string[] {
  const errors: string[] = []
  page.on('pageerror', (error) => errors.push(error.message))
  return errors
}

for (const route of staticRoutes) {
  test(`mounts the ${route.name} view without crashing`, async ({ page }) => {
    const errors = collectPageErrors(page)

    await page.goto(route.path)

    // View mounted: its landmark and heading are present.
    await expect(page.getByRole('main')).toBeVisible()
    await expect(page.getByRole('heading', { level: 1, name: route.heading })).toBeVisible()

    // Shared app shell rendered.
    await expect(page.getByRole('navigation', { name: 'Main' })).toBeVisible()

    expect(errors, 'unexpected uncaught exceptions').toEqual([])
  })
}

test('navigates between static routes via the nav bar', async ({ page }) => {
  const errors = collectPageErrors(page)

  await page.goto('/')
  const nav = page.getByRole('navigation', { name: 'Main' })

  const expectRoute = async (route: (typeof staticRoutes)[number]) => {
    await expect(page).toHaveURL(new RegExp(`${route.url.replaceAll('/', '\\/')}$`))
    await expect(page.getByRole('heading', { level: 1, name: route.heading })).toBeVisible()
  }

  // Home is the brand logo, which stays in the header row at every width.
  const [home, ...sections] = staticRoutes
  await nav.getByRole('link', { name: home.nav, exact: true }).click()
  await expectRoute(home)

  for (const route of sections) {
    await (await sectionLink(page, route.nav)).click()
    await expectRoute(route)
  }

  expect(errors, 'unexpected uncaught exceptions').toEqual([])
})

test('header nav lists the sections in the intended order', async ({ page }) => {
  // The order is a product decision: Events, Calendar and Map are three views of the same data, Venues a
  // different entity, About is meta. Every other test addresses links by name, so without this an
  // edit could reshuffle it silently.
  await page.goto('/about')

  const nav = page.getByRole('navigation', { name: 'Main' })
  await expect(await sectionLink(page, 'About')).toBeVisible()
  const labels = await nav.getByRole('link').allInnerTexts()

  // Filtered to the section links: the header also carries the brand, the beta badge and the locale
  // links.
  const sections = ['Events', 'Calendar', 'Map', 'Venues', 'Promoters', 'About']
  const rendered = labels.map((label) => label.trim()).filter((label) => sections.includes(label))

  expect(rendered).toEqual(sections)
})

// One row overflowed a ~390px screen, and later the 640–800px band where the nav had already
// switched to one row, which neither the desktop nor the phone project ever rendered. So the widths
// in between are set here, in both languages: the German labels are the longer ones. Scoped to the
// nav because this runs without a BFF; the document-level check lives in home-feeds.spec.ts, where
// real cards exist to overflow.
for (const locale of ['en', 'de']) {
  test(`header nav fits its viewport without overflowing (${locale})`, async ({ page }) => {
    await page.goto(`/${locale}/about`)
    const nav = page.getByRole('navigation', { name: locale === 'de' ? 'Hauptnavigation' : 'Main' })
    await expect(nav).toBeVisible()

    for (const width of [320, 360, 375, 390, 640, 720, 800, 900, 1024, 1280]) {
      await page.setViewportSize({ width, height: 800 })
      const box = await nav.evaluate((el) => ({ scroll: el.scrollWidth, client: el.clientWidth }))
      expect(box.scroll, `nav content is wider than the nav at ${width}px`).toBeLessThanOrEqual(
        box.client,
      )

      // A flex row out of room shrinks the logo first, so "Event Junkie" broke onto two lines and
      // nothing overflowed (#2357): one line. Counted as the text's line boxes rather than measured
      // against the line height, because the stamp frame's padding and tilt make one line taller.
      const lines = await nav
        .getByRole('link', { name: 'Event Junkie', exact: true })
        .locator('.font-wordmark')
        .evaluate(wordmarkLines)
      expect(lines, `wordmark wraps at ${width}px`).toBe(1)

      // The right-most control must land inside the viewport, not merely inside a clipped nav.
      const toggle = nav.getByRole('button').last()
      const toggleBox = await toggle.boundingBox()
      expect(
        toggleBox!.x + toggleBox!.width,
        `last control off-screen at ${width}px`,
      ).toBeLessThanOrEqual(width)

      // The controls share the brand's row at every width; only the section links may wrap below
      // `lg`. At 320px the beta badge pushed the controls onto a second row (#2666).
      const brandBox = await nav
        .getByRole('link', { name: 'Event Junkie', exact: true })
        .boundingBox()
      expect(toggleBox!.y, `controls wrap onto a second row at ${width}px`).toBeLessThan(
        brandBox!.y + brandBox!.height,
      )
    }
  })
}

test('the Menu button shows on phones only', async ({ page }) => {
  // HeaderMenu's root rendered no element, so App.vue's `md:hidden` was dropped and the button sat
  // beside the inline links on every desktop.
  await page.goto('/about')
  const menu = page.getByRole('navigation', { name: 'Main' }).getByRole('button', {
    name: 'Menu',
    exact: true,
  })

  for (const width of [390, 767]) {
    await page.setViewportSize({ width, height: 800 })
    await expect(menu, `at ${width}px`).toBeVisible()
  }
  for (const width of [768, 1280]) {
    await page.setViewportSize({ width, height: 800 })
    await expect(menu, `at ${width}px`).toBeHidden()
  }
})

test('app shell marks the app as beta and explains what that means', async ({ page }) => {
  await page.goto('/venues')

  const badge = page.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: /beta/i })
  await expect(badge).toBeVisible()
  // "beta" alone is a useless accessible name out of context, so the link carries a full sentence.
  await expect(badge).toHaveAttribute('aria-label', /data may be incomplete/i)
  await expect(badge).toHaveAttribute('title', /data may be incomplete/i)

  await badge.click()

  await expect(page).toHaveURL(/\/about#beta$/)
  // In view, not only rendered: About loads after the navigation, so the scroll has to wait (#2689).
  await expect(page.getByRole('heading', { name: 'Why it says beta' })).toBeInViewport()
})

test.describe('on a phone', () => {
  test.use({ viewport: { width: 390, height: 844 } })

  test('the menu sheet links to the source repository on GitHub', async ({ page }) => {
    await page.goto('/about')

    const link = await sectionLink(page, 'Source code on GitHub')
    await expect(link).toBeVisible()
    await expect(link).toHaveAttribute('href', 'https://github.com/enorm-labs/event-junkie')
    await expect(link).toHaveAttribute('title', 'Source code on GitHub')
  })

  test('the menu sheet links to the Ko-fi page', async ({ page }) => {
    await page.goto('/about')

    const link = await sectionLink(page, 'Support on Ko-fi')
    await expect(link).toBeVisible()
    await expect(link).toHaveAttribute('href', 'https://ko-fi.com/eventjunkie')
  })

  // On a phone the footer sits below a long list, so the menu carries the install link too.
  test('the menu sheet offers to install the app, and leads to the steps', async ({ page }) => {
    await page.goto('/events')

    const link = await sectionLink(page, 'Install as app')
    await expect(link).toHaveAttribute('href', '/en/about#install')
    await link.click()

    await expect(page).toHaveURL(/\/about#install$/)
    await expect(page.getByRole('dialog')).toHaveCount(0)
  })
})

test.describe('on desktop', () => {
  test.use({ viewport: { width: 1280, height: 800 } })

  // An outbound icon among the header's controls read as one more setting; the footer's link
  // is the one there (footer.spec.ts).
  test('the header carries no GitHub or Ko-fi link', async ({ page }) => {
    await page.goto('/about')

    const nav = page.getByRole('navigation', { name: 'Main' })
    // Rendered first, so the zero below is not a count taken before the header mounted.
    await expect(nav.getByRole('link', { name: 'About', exact: true })).toBeVisible()
    await expect(nav.getByRole('link', { name: 'Source code on GitHub' })).toHaveCount(0)
    await expect(nav.getByRole('link', { name: 'Support on Ko-fi' })).toHaveCount(0)
  })
})

test('app shell exposes the display settings, and only there', async ({ page }) => {
  await page.goto('/')
  const nav = page.getByRole('navigation', { name: 'Main' })

  const settings = nav.getByRole('button', { name: 'Display settings', exact: true })
  await expect(settings).toHaveAttribute('title', 'Display settings')

  // Keyboard only: focus the trigger, open it, walk to an option.
  await settings.focus()
  await page.keyboard.press('Enter')
  const popover = page.getByRole('dialog', { name: 'Display settings' })
  const theme = popover.getByRole('group', { name: 'Theme', exact: true })
  const events = popover.getByRole('group', { name: 'Events', exact: true })

  // New visitors start in System (dark, on the suite's dark OS) and posters, and each group says so.
  await expect(page.locator('html')).toHaveClass(/dark/)
  await expect(theme.getByRole('button', { name: 'System' })).toHaveAttribute(
    'aria-pressed',
    'true',
  )
  await expect(events.getByRole('button', { name: 'Posters' })).toHaveAttribute(
    'aria-pressed',
    'true',
  )

  await theme.getByRole('button', { name: 'Light' }).focus()
  await page.keyboard.press('Enter')
  await expect(page.locator('html')).not.toHaveClass(/dark/)
  await expect(theme.getByRole('button', { name: 'Light' })).toHaveAttribute('aria-pressed', 'true')

  await page.keyboard.press('Escape')
  await expect(popover).toBeHidden()
  await expect(settings).toBeFocused()

  // Neither preference keeps a header icon or a menu-sheet entry of its own (#2568). Asking for
  // a section link opens the sheet on a phone, so both places are checked.
  await expect(await sectionLink(page, 'About')).toBeVisible()
  await expect(nav.getByRole('button', { name: /mode|compact|poster/i })).toHaveCount(0)
})
