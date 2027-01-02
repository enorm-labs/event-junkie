import { readFile } from 'node:fs/promises'

import jsQR from 'jsqr'

import { expect, type Locator, type Page, type Route, test } from './test'
import { outlastRetries } from './retry'
import { buildScan, expectNoViolations, transitionsSettled } from './axe'

/**
 * Detail-route e2e tests with a fully mocked BFF: Playwright's request routing intercepts it, so
 * the happy and the not-found path run with no backend. Endpoints per page:
 * /events/:slug     GET /api/events/:slug   + GET /api/events/:slug/related
 * /venues/:slug     GET /api/venues/:slug   + GET /api/events?venue=… (feed)
 * /artists/:slug    GET /api/artists/:slug  + GET /api/events?artist=… (feed)
 * /promoters/:slug  GET /api/promoters/:slug + GET /api/events?promoter=… (feed)
 *
 * Regexes rather than globs, because the search URL carries a query string. The detail and
 * search matchers do not overlap, so registration order is free.
 */

/** Collect uncaught exceptions — the "the app broke" signal, as in the smoke suite. */
function collectPageErrors(page: Page): string[] {
  const errors: string[] = []
  page.on('pageerror', (error) => errors.push(error.message))
  return errors
}

/** The nearest element at or above [locator] that declares a language: the description's wrapper, not its paragraph. */
const langOf = (locator: Locator): Locator => locator.locator('xpath=ancestor-or-self::*[@lang][1]')

/** The text of the QR code in a PNG, which is first scaled and saved as a JPEG when `shrink` says so. */
async function readCode(
  page: Page,
  png: string,
  shrink?: { longSide: number; quality: number },
): Promise<string | undefined> {
  const { data, width, height } = await page.evaluate(
    async ({ png, shrink }) => {
      // Bitmaps and not `data:` images: the built site's `img-src` refuses those.
      const draw = async (source: Blob, longSide?: number) => {
        const image = await createImageBitmap(source)
        const scale = longSide ? longSide / Math.max(image.width, image.height) : 1
        const canvas = document.createElement('canvas')
        canvas.width = Math.round(image.width * scale)
        canvas.height = Math.round(image.height * scale)
        canvas.getContext('2d')!.drawImage(image, 0, 0, canvas.width, canvas.height)
        return canvas
      }
      const bytes = Uint8Array.from(atob(png), (char) => char.charCodeAt(0))
      let canvas = await draw(new Blob([bytes], { type: 'image/png' }), shrink?.longSide)
      if (shrink) {
        const jpeg = await new Promise<Blob | null>((resolve) =>
          canvas.toBlob(resolve, 'image/jpeg', shrink.quality),
        )
        canvas = await draw(jpeg!)
      }
      const { width, height } = canvas
      return { data: canvas.getContext('2d')!.getImageData(0, 0, width, height).data, width, height }
    },
    { png, shrink },
  )
  return jsQR(new Uint8ClampedArray(data), width, height)?.data
}

/** Fulfill a matched request with a JSON body. */
function json(route: Route, body: unknown, status = 200): Promise<void> {
  return route.fulfill({ status, contentType: 'application/json', body: JSON.stringify(body) })
}

/** Empty paged result for the upcoming-events feed on venue/artist/promoter pages. */
const emptyEventPage = { content: [], page: 0, size: 50, totalElements: 0, totalPages: 0 }

/** An ISO date offset from today. A literal one changes what these tests assert once it passes. */
/** Today in Berlin, the boundary the app treats as the start of "upcoming". */
const todayInBerlin = () =>
  new Intl.DateTimeFormat('en-CA', { timeZone: 'Europe/Berlin' }).format(new Date())

function isoDaysFromNow(days: number): string {
  // Anchored on Berlin's calendar date, which the app computes from (`todayIso` in lib/format):
  // between 22:00 and midnight UTC the runner's date is a day behind. Midnight-UTC arithmetic so no
  // DST hour can move it.
  const date = new Date(`${todayInBerlin()}T00:00:00Z`)
  date.setUTCDate(date.getUTCDate() + days)
  return date.toISOString().slice(0, 10)
}

const eventBody = {
  slug: 'mock-event',
  title: 'Mock Fest',
  eventDate: isoDaysFromNow(30),
  ticketUrl: 'https://tickets.test/buy',
  startTime: '20:00',
  status: 'SCHEDULED',
  venue: { slug: 'mock-venue', name: 'Mock Venue', address: 'Test Str. 1', city: 'Berlin' },
  lineup: [
    { artist: { slug: 'mock-artist', name: 'Mock Artist' }, role: 'HEADLINER', billingOrder: 1 },
  ],
  promoters: [{ slug: 'mock-promoter', name: 'Mock Promoter' }],
}
const venueBody = { slug: 'mock-venue', name: 'Mock Venue', city: 'Berlin' }

/** The smallest valid PNG, so a routed poster request decodes instead of rendering as broken. */
const ONE_PIXEL_PNG = Buffer.from(
  'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNkYAAAAAYAAjCB0C8AAAAASUVORK5CYII=',
  'base64',
)
const artistBody = {
  slug: 'mock-artist',
  name: 'Mock Artist',
  bandcampUrl: 'https://mock-artist.bandcamp.com/',
  residentAdvisorUrl: 'https://ra.co/dj/mock-artist',
  musicbrainzUrl: 'https://musicbrainz.org/artist/41f4d85a-0bd7-4602-a3e3-8c47f36efb0a',
}
const promoterBody = { slug: 'mock-promoter', name: 'Mock Promoter' }

/** Matches the events search feed (`/api/events?…` or bare `/api/events`), not `/api/events/:slug`. */
const eventsFeed = /\/api\/events(\?(?!.*folded=true)|$)/

const detailRoutes = [
  {
    name: 'event',
    path: '/events/mock-event',
    matcher: /\/api\/events\/[^/?]+/,
    body: eventBody,
    heading: 'Mock Fest',
    notFoundHeading: 'Event not found',
  },
  {
    name: 'venue',
    path: '/venues/mock-venue',
    matcher: /\/api\/venues\//,
    body: venueBody,
    heading: 'Mock Venue',
    notFoundHeading: 'Venue not found',
  },
  {
    name: 'artist',
    path: '/artists/mock-artist',
    matcher: /\/api\/artists\//,
    body: artistBody,
    heading: 'Mock Artist',
    notFoundHeading: 'Artist not found',
  },
  {
    name: 'promoter',
    path: '/promoters/mock-promoter',
    matcher: /\/api\/promoters\//,
    body: promoterBody,
    heading: 'Mock Promoter',
    notFoundHeading: 'Promoter not found',
  },
] as const

test.beforeEach(async ({ page }) => {
  // Venue/artist/promoter pages also load an upcoming-events feed; stub it empty so nothing falls
  // through to the network.
  await page.route(eventsFeed, (route) => json(route, emptyEventPage))
})

for (const detail of detailRoutes) {
  test.describe(`${detail.name} detail page`, () => {
    test('renders the page when the API returns data', async ({ page }) => {
      const errors = collectPageErrors(page)
      await page.route(detail.matcher, (route) => json(route, detail.body))

      await page.goto(detail.path)

      await expect(page.getByRole('heading', { level: 1, name: detail.heading })).toBeVisible()
      expect(errors, 'unexpected uncaught exceptions').toEqual([])
    })

    test('signed out, the header row offers Report a problem, and no report mail', async ({
      page,
    }) => {
      await page.route(detail.matcher, (route) => json(route, detail.body))
      await page.goto(detail.path)

      // In the header, beside Share (#5605), not at the end of the page.
      const report = page.locator('header').getByRole('link', { name: 'Report a problem' })
      await expect(report).toBeVisible()
      await expect(page.locator('header').getByRole('button', { name: 'Share' })).toBeVisible()
      await expect(page.getByRole('main').locator('a[href^="mailto:"]')).toHaveCount(0)
      await report.click()
      await expect(page).toHaveURL(`/en/sign-in?next=/en${detail.path}?do=report&intent=report`)
      await expect(page.getByRole('heading', { level: 1 })).toHaveText('Sign in to report a problem')
    })

    test('shows the not-found state on a 404', async ({ page }) => {
      await page.route(detail.matcher, (route) => json(route, { message: 'not found' }, 404))

      await page.goto(detail.path)

      await expect(
        page.getByRole('heading', { level: 1, name: detail.notFoundHeading }),
      ).toBeVisible()
    })

    test('shows a reloadable error state on a 500', async ({ page }) => {
      await page.route(detail.matcher, (route) => json(route, { message: 'boom' }, 500))
      await page.clock.install()

      await page.goto(detail.path)

      // A 500 is the `error` branch, not `notFound`: after the retries the describeError message
      // opens with "Couldn't load …", which distinguishes it from success and the 404 empty state.
      await outlastRetries(page, page.getByText(/couldn't load/i).first())
      await expect(page.getByRole('heading', { level: 1, name: detail.heading })).toHaveCount(0)
      await expect(
        page.getByRole('heading', { level: 1, name: detail.notFoundHeading }),
      ).toHaveCount(0)
    })
  })
}

test.describe('an artist reached by a former slug', () => {
  test('lands on the artist, and the URL and the canonical name the current slug', async ({
    page,
  }) => {
    await page.route(/\/api\/artists\//, (route) => json(route, artistBody))

    await page.goto('/en/artists/old-mock-artist')

    await expect(page.getByRole('heading', { level: 1, name: 'Mock Artist' })).toBeVisible()
    await expect(page).toHaveURL(/\/en\/artists\/mock-artist$/)
    await expect(page.locator('link[rel="canonical"]')).toHaveAttribute(
      'href',
      /\/en\/artists\/mock-artist$/,
    )
  })
})

test.describe('a past event', () => {
  const pastEventBody = { ...eventBody, eventDate: isoDaysFromNow(-30) }

  // Links shared in a group chat outlive the event; this stops a deletion policy (#350) turning
  // them into 404s without failing a test first.
  test('still resolves rather than 404-ing', async ({ page }) => {
    const errors = collectPageErrors(page)
    await page.route(/\/api\/events\/[^/?]+/, (route) => json(route, pastEventBody))

    await page.goto('/events/mock-event')

    await expect(page.getByRole('heading', { level: 1, name: 'Mock Fest' })).toBeVisible()
    await expect(page.getByText('Event not found')).toHaveCount(0)
    expect(errors, 'unexpected uncaught exceptions').toEqual([])
  })

  test('says it has taken place and stops selling tickets for it', async ({ page }) => {
    await page.route(/\/api\/events\/[^/?]+/, (route) => json(route, pastEventBody))

    await page.goto('/events/mock-event')

    await expect(page.getByText('This event has already taken place.')).toBeVisible()
    await expect(page.getByRole('link', { name: 'Buy tickets' })).toHaveCount(0)
  })

  test('points at what is coming up at the venue', async ({ page }) => {
    // A search engine keeps sending people here after the night (#293), and the page offers the
    // venue's own site as the onward link (#1268).
    await page.route(/\/api\/events\/[^/?]+/, (route) => json(route, pastEventBody))

    await page.goto('/events/mock-event')

    const onward = page.getByRole('link', { name: /coming up at Mock Venue/i })
    await expect(onward).toBeVisible()
    await onward.click()
    await expect(page).toHaveURL(/\/venues\/mock-venue$/)
  })

  test('falls back to the list when the event has no venue', async ({ page }) => {
    await page.route(/\/api\/events\/[^/?]+/, (route) =>
      json(route, { ...pastEventBody, venue: undefined }),
    )

    await page.goto('/events/mock-event')

    await expect(page.getByRole('link', { name: /what is on now/i })).toBeVisible()
  })

  test('an upcoming event still offers its tickets', async ({ page }) => {
    await page.route(/\/api\/events\/[^/?]+/, (route) => json(route, eventBody))

    await page.goto('/events/mock-event')

    await expect(page.getByRole('link', { name: 'Buy tickets' })).toBeVisible()
    await expect(page.getByText('This event has already taken place.')).toHaveCount(0)
  })

  test('an all-headliner co-bill lists its acts without role labels', async ({ page }) => {
    // A venue that bills `A + B + C` names no order, so three "Headliner" tags would only repeat
    // the list.
    const coBill = {
      ...eventBody,
      lineup: [
        { artist: { slug: 'alibi', name: 'Alibi' }, role: 'HEADLINER', billingOrder: 0 },
        { artist: { slug: 'onyon', name: 'Onyon' }, role: 'HEADLINER', billingOrder: 1 },
      ],
    }
    await page.route(/\/api\/events\/[^/?]+/, (route) => json(route, coBill))

    await page.goto('/events/mock-event')

    await expect(page.getByRole('link', { name: 'Onyon' })).toBeVisible()
    await expect(page.getByText('Headliner', { exact: true })).toHaveCount(0)
  })

  test('an all-DJ night keeps its role labels', async ({ page }) => {
    // Uniform is not the test — `DJ` still says the acts play records rather than live.
    const djNight = {
      ...eventBody,
      lineup: [
        { artist: { slug: 'dj-one', name: 'DJ One' }, role: 'DJ', billingOrder: 0 },
        { artist: { slug: 'dj-two', name: 'DJ Two' }, role: 'DJ', billingOrder: 1 },
      ],
    }
    await page.route(/\/api\/events\/[^/?]+/, (route) => json(route, djNight))

    await page.goto('/events/mock-event')

    await expect(page.getByText('DJ', { exact: true })).toHaveCount(2)
  })

  test("a live act on a DJ night is labelled Live and printed at the DJs' size", async ({
    page,
  }) => {
    // Berghain's `Live` marker says the act plays live, not that it tops the bill (#2925).
    const liveSet = {
      ...eventBody,
      lineup: [
        { artist: { slug: 'dj-one', name: 'DJ One' }, role: 'DJ', billingOrder: 0 },
        { artist: { slug: 'hansgod', name: 'Hansgod' }, role: 'LIVE', billingOrder: 1 },
      ],
    }
    await page.route(/\/api\/events\/[^/?]+/, (route) => json(route, liveSet))

    await page.goto('/en/events/mock-event')

    await expect(page.getByText('Live', { exact: true })).toHaveCount(1)
    await expect(page.getByText('Headliner', { exact: true })).toHaveCount(0)
    const size = (name: string) =>
      page.getByText(name, { exact: true }).evaluate((el) => getComputedStyle(el).fontSize)
    expect(await size('Hansgod')).toBe(await size('DJ One'))
  })

  test('keeps a gap between the poster and the description', async ({ page }) => {
    // `space-y-8` puts its margin on the element before the gap, and the cached-image <picture> is
    // `display: contents`, so without a wrapper the poster sat flush against the description.
    const withPoster = {
      ...eventBody,
      description: 'Doors at eight.',
      imageUrl: '/api/images/poster/704.jpg',
      imageSources: [{ type: 'image/jpeg', srcset: '/api/images/poster/704.jpg 704w' }],
      intrinsicWidth: 704,
      intrinsicHeight: 469,
    }
    await page.route(/\/api\/events\/[^/?]+/, (route) => json(route, withPoster))
    await page.route(/\/api\/images\//, (route) =>
      route.fulfill({ status: 200, contentType: 'image/png', body: ONE_PIXEL_PNG }),
    )

    await page.goto('/events/mock-event')

    const poster = await page.getByRole('img', { name: 'Mock Fest' }).boundingBox()
    const description = await page.getByText('Doors at eight.').boundingBox()
    expect(poster).not.toBeNull()
    expect(description).not.toBeNull()
    expect(description!.y - (poster!.y + poster!.height)).toBeGreaterThanOrEqual(32)
  })

  test('marks the language of a description the page locale does not match', async ({ page }) => {
    // A German text under English chrome is what the venue wrote; the `lang` attribute is the part
    // we can get wrong.
    const german = {
      ...eventBody,
      description: 'Ein Abend mit Aussicht.',
      descriptionLanguage: 'de',
    }
    await page.route(/\/api\/events\/[^/?]+/, (route) => json(route, german))

    await page.goto('/en/events/mock-event')

    await expect(langOf(page.getByText('Ein Abend mit Aussicht.'))).toHaveAttribute('lang', 'de')
  })

  test('shows the venue headings, bold and italic of a formatted description', async ({ page }) => {
    // #5857: the BFF sends the plain text and, beside it, the same text with the Markdown subset.
    const formatted = {
      ...eventBody,
      description: 'Line-up\n\nWith Magna Pia and Soma.',
      descriptionFormatted: '## Line-up\n\nWith **Magna Pia** and _Soma_.',
    }
    await page.route(/\/api\/events\/[^/?]+/, (route) => json(route, formatted))

    await page.goto('/en/events/mock-event')

    await expect(page.getByRole('heading', { name: 'Line-up', level: 2 })).toBeVisible()
    await expect(page.locator('strong', { hasText: 'Magna Pia' })).toBeVisible()
    await expect(page.locator('em', { hasText: 'Soma' })).toBeVisible()
    await expect(page.getByText('**')).toHaveCount(0)
    const size = (locator: Locator) => locator.evaluate((el) => getComputedStyle(el).fontSize)
    expect(await size(page.getByRole('heading', { name: 'Line-up' }))).toBe(await size(page.locator('strong', { hasText: 'Magna Pia' })))
  })

  test('a long URL in the description does not widen the page at 320 px', async ({ page }) => {
    // An unbreakable run laid the page out 339 px wide on a 320 px phone, which then zoomed out
    // (#2660).
    const longUrl = {
      ...eventBody,
      description: `Tickets: https://www.instagram.com/${'a'.repeat(34)}\n${'_'.repeat(60)}`,
    }
    await page.setViewportSize({ width: 320, height: 800 })
    await page.route(/\/api\/events\/[^/?]+/, (route) => json(route, longUrl))

    await page.goto('/en/events/mock-event')

    await expect(page.getByText('Tickets:', { exact: false })).toBeVisible()
    const widths = await page.evaluate(() => ({
      scroll: document.scrollingElement!.scrollWidth,
      inner: window.innerWidth,
    }))
    expect(widths.scroll).toBe(widths.inner)
  })

  test('a long word in the title does not widen the page at 360 px', async ({ page }) => {
    // A 23-letter title word laid the page out wider than a Pixel 7 (#7297).
    const longTitle = { ...eventBody, title: 'WER NICHT GEGEN SICH SELBST DENKT, DENKT ÜBERHAUPT NICHT. ABWESENHEITSERFAHRUNGEN' }
    await page.setViewportSize({ width: 360, height: 800 })
    await page.route(/\/api\/events\/[^/?]+/, (route) => json(route, longTitle))

    await page.goto('/en/events/mock-event')

    await expect(page.getByRole('heading', { level: 1, name: longTitle.title })).toBeVisible()
    const widths = await page.evaluate(() => ({
      scroll: document.scrollingElement!.scrollWidth,
      inner: window.innerWidth,
    }))
    expect(widths.scroll).toBe(widths.inner)
  })

  test('discloses a machine translation and links to the original', async ({ page }) => {
    const translated = {
      ...eventBody,
      description: 'Ein Abend mit Aussicht.',
      descriptionLanguage: 'de',
      descriptionAlt: 'An evening with a view.',
      descriptionAltLanguage: 'en',
      descriptionAltOrigin: 'MACHINE',
      sourceUrl: 'https://example.test/event',
    }
    await page.route(/\/api\/events\/[^/?]+/, (route) => json(route, translated))

    await page.goto('/en/events/mock-event')

    await expect(langOf(page.getByText('An evening with a view.'))).toHaveAttribute('lang', 'en')
    await expect(page.getByText('Machine-translated.', { exact: false })).toBeVisible()
    await expect(page.getByRole('link', { name: 'Original text' })).toHaveAttribute(
      'href',
      'https://example.test/event?utm_source=event-junkie.de&utm_medium=referral',
    )
  })

  test('a published running order lists each floor in time order', async ({ page }) => {
    // A Klubnacht runs from Saturday to Monday, so each floor marks where a new night begins (#2002).
    const klubnacht = {
      ...eventBody,
      lineup: [
        {
          artist: { slug: 'late', name: 'Late Set' },
          role: 'DJ',
          billingOrder: 0,
          stage: 'Berghain',
          setStart: '2026-09-27T08:30:00+02:00',
          setEnd: '2026-09-27T12:30:00+02:00',
        },
        {
          artist: { slug: 'opener', name: 'Opener' },
          role: 'DJ',
          billingOrder: 1,
          stage: 'Berghain',
          setStart: '2026-09-26T23:59:00+02:00',
          setEnd: '2026-09-27T04:30:00+02:00',
        },
        {
          artist: { slug: 'bar', name: 'Bar Act' },
          role: 'DJ',
          billingOrder: 2,
          stage: 'Panorama Bar',
          setStart: '2026-09-26T23:59:00+02:00',
        },
      ],
    }
    await page.route(/\/api\/events\/[^/?]+/, (route) => json(route, klubnacht))

    await page.goto('/en/events/mock-event')

    await expect(page.getByRole('heading', { name: 'Running order' })).toBeVisible()
    await expect(page.getByRole('heading', { name: 'Berghain', level: 3 })).toBeVisible()
    await expect(page.getByRole('heading', { name: 'Panorama Bar', level: 3 })).toBeVisible()
    const berghain = page.getByRole('list').filter({ hasText: 'Opener' })
    await expect(berghain.getByRole('listitem')).toHaveText([
      /Sat\s+23:59–04:30\s*Opener/,
      /Sun\s+08:30–12:30\s*Late Set/,
    ])
    await expect(page.getByRole('heading', { name: 'Lineup' })).toHaveCount(0)
  })

  test('a night on two floors shows them side by side, and one at a time on a phone', async ({
    page,
  }) => {
    const set = (name: string, stage: string, from: string, to: string) => ({
      artist: { slug: name.toLowerCase(), name },
      role: 'DJ',
      stage,
      setStart: `2026-09-${from}:00+02:00`,
      setEnd: `2026-09-${to}:00+02:00`,
    })
    const lineup = [
      set('Opener', 'Berghain', '26T22:00', '27T04:00'),
      set('Closer', 'Berghain', '27T04:00', '27T12:00'),
      set('Barkeeper', 'Panorama Bar', '27T04:00', '27T12:00'),
    ]
    await page.route(/\/api\/events\/[^/?]+/, (route) => json(route, { ...eventBody, lineup }))
    await page.setViewportSize({ width: 1280, height: 900 })
    await page.goto('/en/events/mock-event')
    await page.getByRole('button', { name: 'Timetable', exact: true }).click()

    const top = async (name: string) =>
      (await page.getByRole('listitem').filter({ hasText: name }).boundingBox())!.y
    expect(await top('Barkeeper')).toBe(await top('Closer'))
    expect(await top('Closer')).toBeGreaterThan(await top('Opener'))

    await page.setViewportSize({ width: 390, height: 844 })
    await expect(page.getByRole('link', { name: 'Closer' })).toBeVisible()
    await expect(page.getByRole('link', { name: 'Barkeeper' })).toBeHidden()
    await page.getByRole('button', { name: 'Panorama Bar' }).click()
    await expect(page.getByRole('link', { name: 'Barkeeper' })).toBeVisible()
    await expect(page.getByRole('link', { name: 'Closer' })).toBeHidden()
    const overflow = await page.evaluate(
      () => document.documentElement.scrollWidth - document.documentElement.clientWidth,
    )
    expect(overflow).toBe(0)
  })

  test('the Share menu and the button above the running order save the timetable as an image made on the device', async ({ page }) => {
    // A phone's share sheet never closes here; without file sharing, every browser downloads.
    await page.addInitScript(() => Object.defineProperty(navigator, 'canShare', { value: undefined }))
    const lineup = [
      {
        artist: { slug: 'opener', name: 'Opener' },
        role: 'DJ',
        stage: 'Berghain',
        setStart: '2026-09-26T22:00:00+02:00',
      },
    ]
    await page.route(/\/api\/events\/[^/?]+/, (route) => json(route, { ...eventBody, lineup }))
    await page.goto('/en/events/mock-event')
    const origin = new URL(page.url()).origin
    const foreign: string[] = []
    page.on('request', (request) => {
      if (!/^(blob|data):/.test(request.url()) && !request.url().startsWith(origin)) foreign.push(request.url())
    })

    await page.getByRole('button', { name: 'Share' }).click()
    const download = page.waitForEvent('download')
    await page.getByRole('menuitem', { name: 'Save timetable as image' }).click()

    expect((await download).suggestedFilename()).toBe('mock-event-timetable.png')
    await expect(page.getByText('Timetable saved as an image.')).toHaveCount(1)
    expect(foreign).toEqual([])

    // The button above the running order saves the same picture and says so beside itself.
    await page.getByRole('button', { name: 'Save as image' }).click()
    const again = page.waitForEvent('download')
    await page.getByRole('menuitem', { name: 'Timetable without highlights' }).click()
    expect((await again).suggestedFilename()).toBe('mock-event-timetable.png')
    await expect(page.getByText('Timetable saved as an image.')).toHaveCount(2)
  })

  for (const locale of ['en', 'de']) {
    test(`the saved timetable carries a QR code of the /${locale} event page that survives a chat app's shrink`, async ({
      page,
    }) => {
      await page.addInitScript(() => Object.defineProperty(navigator, 'canShare', { value: undefined }))
      const slug = '2027-01-01-berghain-panorama-bar-silvester-klubnacht'
      const lineup = ['Berghain', 'Panorama Bar', 'XXX-Floor', 'Salon'].flatMap((stage) =>
        Array.from({ length: 12 }, (_, index) => ({
          artist: { slug: `act-${index}`, name: `Act ${index}` },
          role: 'DJ',
          stage,
          setStart: new Date(Date.UTC(2027, 0, 1, index * 4)).toISOString(),
          setEnd: new Date(Date.UTC(2027, 0, 1, index * 4 + 4)).toISOString(),
        })),
      )
      await page.route(/\/api\/events\/[^/?]+/, (route) => json(route, { ...eventBody, slug, lineup }))
      await page.goto(`/${locale}/events/${slug}`)

      await page.getByTestId('timetable-save').click()
      const download = page.waitForEvent('download')
      await page.getByRole('menuitem', { name: locale === 'de' ? 'Timetable ohne Markierung' : 'Timetable without highlights' }).click()
      const png = await readFile(await (await download).path(), 'base64')

      const url = `https://event-junkie.de/${locale}/events/${slug}`
      expect(await readCode(page, png)).toBe(url)
      expect(await readCode(page, png, { longSide: 1080, quality: 0.7 })).toBe(url)
    })
  }

  test('an event without set times offers no timetable image', async ({ page }) => {
    await page.route(/\/api\/events\/[^/?]+/, (route) => json(route, { ...eventBody, lineup: [] }))
    await page.goto('/en/events/mock-event')
    await page.getByRole('button', { name: 'Share' }).click()
    await expect(page.getByRole('menuitem', { name: 'Copy link' })).toBeVisible()
    await expect(page.getByRole('menuitem', { name: 'Save timetable as image' })).toHaveCount(0)
    await expect(page.getByTestId('timetable-save')).toHaveCount(0)
  })

  test('sets picked in the list and in the timetable are saved as one image, and stored nowhere', async ({ page }) => {
    // A phone's share sheet never closes here; without file sharing, every browser downloads.
    await page.addInitScript(() => Object.defineProperty(navigator, 'canShare', { value: undefined }))
    const set = (name: string, stage: string, hour: string, slot?: number) => ({
      artist: { slug: name.toLowerCase(), name },
      role: 'DJ',
      stage,
      setStart: `2026-09-26T${hour}:00:00+02:00`,
      slot,
    })
    const lineup = [set('Opener', 'Berghain', '20'), set('Kid', 'Berghain', '22', 1), set('Broc', 'Berghain', '22', 1), set('Barkeeper', 'Panorama Bar', '21')]
    await page.route(/\/api\/events\/[^/?]+/, (route) => json(route, { ...eventBody, lineup }))
    await page.goto('/en/events/mock-event')
    const stored = () => page.evaluate(() => JSON.stringify([{ ...localStorage }, document.cookie, location.href]))
    const before = await stored()
    const sent: string[] = []
    page.on('request', (request) => {
      if (request.method() !== 'GET') sent.push(new URL(request.url()).pathname)
    })

    const menuButton = page.getByRole('button', { name: 'Save as image' })
    await menuButton.click()
    await page.getByRole('menuitem', { name: 'Highlight my sets in the timetable' }).click()
    // The mode opens with the focus on the first set, which the keyboard picks.
    await expect(page.getByRole('checkbox', { name: 'Opener' })).toBeFocused()
    const save = page.getByRole('button', { name: 'Save image' })
    await expect(save).toBeDisabled()
    await page.keyboard.press('Space')
    await expect(page.getByText('1 set highlighted')).toBeVisible()

    await page.getByRole('button', { name: 'Timetable', exact: true }).click()
    await expect(page.getByRole('checkbox', { name: 'Opener' })).toBeChecked()
    await page.getByRole('checkbox', { name: 'Kid b2b Broc' }).check()
    const floor = page.getByRole('button', { name: 'Panorama Bar' })
    if (await floor.isVisible()) await floor.click()
    await page.getByRole('checkbox', { name: 'Barkeeper' }).check()
    await expect(page.getByText('3 sets highlighted')).toBeVisible()
    await transitionsSettled(page)
    expectNoViolations(await buildScan(page).analyze())

    const download = page.waitForEvent('download')
    await save.click()
    expect((await download).suggestedFilename()).toBe('mock-event-timetable.png')
    await expect(page.getByText('Timetable saved as an image.')).toBeVisible()
    expect(await stored()).toBe(before)
    // The router keeps its scroll positions here, so only the picks are ruled out.
    expect(await page.evaluate(() => JSON.stringify({ ...sessionStorage }))).not.toMatch(/opener|barkeeper/i)
    expect(sent.filter((path) => path !== '/api/counters/features')).toEqual([])

    // The mode closes with the save, and the focus goes back to the button that opened it.
    await expect(page.getByRole('checkbox')).toHaveCount(0)
    await expect(menuButton).toBeFocused()
  })

  test('a lineup from a fan-run timetable credits it as a plain link', async ({ page }) => {
    const credited = {
      ...eventBody,
      lineupSourceUrl: 'https://sisy.fan/events/from/25.09.2026/to/28.09.2026',
      lineup: [
        { artist: { slug: 'micha', name: 'Micha Stahl' }, role: 'HEADLINER', billingOrder: 0 },
      ],
    }
    await page.route(/\/api\/events\/[^/?]+/, (route) => json(route, credited))

    await page.goto('/en/events/mock-event')

    const credit = page.getByRole('link', { name: 'sisy.fan' })
    await expect(credit).toHaveAttribute('href', credited.lineupSourceUrl)
    await expect(page.getByText('Lineup and set times from')).toBeVisible()
  })

  test('a lineup act links out to Bandcamp and SoundCloud, and loads nothing from either', async ({
    page,
  }) => {
    const listenable = {
      ...eventBody,
      lineup: [
        {
          artist: {
            slug: 'mock-artist',
            name: 'Mock Artist',
            bandcampUrl: 'https://mock-artist.bandcamp.com/',
            soundcloudUrl: 'https://soundcloud.com/mock-artist',
          },
          role: 'HEADLINER',
          billingOrder: 0,
        },
        { artist: { slug: 'quiet', name: 'Quiet Act' }, role: 'SUPPORT', billingOrder: 1 },
      ],
    }
    const thirdParty: string[] = []
    page.on('request', (request) => {
      if (/bandcamp|soundcloud/.test(new URL(request.url()).host)) thirdParty.push(request.url())
    })
    await page.route(/\/api\/events\/[^/?]+/, (route) => json(route, listenable))

    await page.goto('/en/events/mock-event')

    await expect(
      page.getByRole('link', { name: 'Listen to Mock Artist on Bandcamp' }),
    ).toHaveAttribute('href', 'https://mock-artist.bandcamp.com/')
    await expect(
      page.getByRole('link', { name: 'Listen to Mock Artist on SoundCloud' }),
    ).toHaveAttribute('href', 'https://soundcloud.com/mock-artist')
    await expect(page.getByRole('link', { name: /Quiet Act on/ })).toHaveCount(0)
    expect(thirdParty).toEqual([])
  })

  test('an event in one room of a venue names the room beside the venue', async ({ page }) => {
    await page.route(/\/api\/events\/[^/?]+/, (route) =>
      json(route, { ...eventBody, room: 'Saal' }),
    )

    await page.goto('/en/events/mock-event')

    await expect(page.locator('header').getByText('Saal', { exact: true })).toBeVisible()
  })

  test('a mixed lineup labels every act', async ({ page }) => {
    const mixed = {
      ...eventBody,
      lineup: [
        { artist: { slug: 'main', name: 'Main Act' }, role: 'HEADLINER', billingOrder: 0 },
        { artist: { slug: 'opener', name: 'Opener' }, role: 'SUPPORT', billingOrder: 1 },
      ],
    }
    await page.route(/\/api\/events\/[^/?]+/, (route) => json(route, mixed))

    await page.goto('/events/mock-event')

    await expect(page.getByText('Headliner', { exact: true })).toBeVisible()
    await expect(page.getByText('Support', { exact: true })).toBeVisible()
  })
})

test('serves the venue description in the page language', async ({ page }) => {
  // Our own prose in both languages (#1210), neither disclosed as machine-made; `lang` is what a
  // screen reader reads it with.
  const bilingual = {
    ...venueBody,
    description: 'A former cinema on the canal.',
    descriptionLanguage: 'en',
    descriptionAlt: 'Ein früheres Kino am Kanal.',
    descriptionAltLanguage: 'de',
  }
  await page.route(/\/api\/venues\//, (route) => json(route, bilingual))
  await page.route(eventsFeed, (route) => json(route, emptyEventPage))

  await page.goto('/de/venues/mock-venue')
  await expect(page.getByText('Ein früheres Kino am Kanal.')).toHaveAttribute('lang', 'de')
  await expect(page.getByText('Machine-translated.', { exact: false })).toHaveCount(0)

  await page.goto('/en/venues/mock-venue')
  await expect(page.getByText('A former cinema on the canal.')).toHaveAttribute('lang', 'en')
})

test('a venue with only past events shows them as an archive', async ({ page }) => {
  const pastEvent = {
    slug: 'past-night',
    title: 'Past Night',
    eventDate: isoDaysFromNow(-14),
    venue: { slug: 'mock-venue', name: 'Mock Venue' },
    genreTags: [],
  }
  await page.route(/\/api\/venues\//, (route) => json(route, venueBody))
  // The two feeds hit one endpoint and differ only by the archive's `to` bound.
  await page.route(eventsFeed, (route) =>
    route.request().url().includes('to=')
      ? json(route, { ...emptyEventPage, content: [pastEvent], totalElements: 1 })
      : json(route, emptyEventPage),
  )

  await page.goto('/venues/mock-venue')

  await page.getByText('Past events').click()
  await expect(page.getByRole('link', { name: /Past Night/ })).toBeVisible()
  await expect(page.getByText(/archive starts when we started watching/i)).toBeVisible()
})

test('an artist page links the profiles MusicBrainz filled, and MusicBrainz itself', async ({
  page,
}) => {
  await page.route(/\/api\/artists\//, (route) => json(route, artistBody))

  await page.goto('/artists/mock-artist')

  await expect(page.getByRole('link', { name: 'Bandcamp' })).toHaveAttribute(
    'href',
    'https://mock-artist.bandcamp.com/',
  )
  await expect(page.getByRole('link', { name: 'Resident Advisor' })).toHaveAttribute(
    'href',
    'https://ra.co/dj/mock-artist',
  )
  // The correction path (ADR-031): a wrong match is fixed at MusicBrainz, and a visitor can see it.
  await expect(page.getByRole('link', { name: 'MusicBrainz' })).toHaveAttribute(
    'href',
    'https://musicbrainz.org/artist/41f4d85a-0bd7-4602-a3e3-8c47f36efb0a',
  )
  // A column the enrichment did not fill draws no link.
  await expect(page.getByRole('link', { name: 'Spotify' })).toHaveCount(0)
})

test('links nested entities and navigates from an event to its venue', async ({ page }) => {
  const errors = collectPageErrors(page)
  await page.route(/\/api\/events\/[^/?]+/, (route) => json(route, eventBody))
  await page.route(/\/api\/venues\//, (route) => json(route, venueBody))

  await page.goto('/events/mock-event')

  // Nested data is bound into working router links, locale-prefixed (ADR-013 §Decision 2).
  await expect(page.getByRole('link', { name: 'Mock Artist' })).toHaveAttribute(
    'href',
    '/en/artists/mock-artist',
  )
  const venueLink = page.getByRole('link', { name: 'Mock Venue' })
  // In-app links are locale-prefixed (ADR-013 §Decision 2).
  await expect(venueLink).toHaveAttribute('href', '/en/venues/mock-venue')

  await venueLink.click()

  await expect(page).toHaveURL(/\/venues\/mock-venue$/)
  await expect(page.getByRole('heading', { level: 1, name: 'Mock Venue' })).toBeVisible()
  expect(errors, 'unexpected uncaught exceptions').toEqual([])
})

test.describe('the spoken language', () => {
  // A fact beside the venue and the tickets, not a word under the title (#2523).
  test('sits in its own block beside the tickets, and is absent when the venue said nothing', async ({
    page,
  }) => {
    const screening = {
      ...eventBody,
      eventType: 'SCREENING',
      spokenLanguages: ['en'],
      subtitleLanguage: 'de',
    }
    await page.route(/\/api\/events\/[^/?]+/, (route) => json(route, screening))

    await page.goto('/en/events/mock-event')

    const block = page
      .locator('div', { has: page.getByRole('heading', { name: 'Language' }) })
      .last()
    await expect(block).toContainText('English')
    await expect(block).toContainText('German subtitles')
    await expect(page.locator('article > header')).not.toContainText('English')

    await page.unrouteAll()
    await page.route(eventsFeed, (route) => json(route, emptyEventPage))
    await page.route(/\/api\/events\/[^/?]+/, (route) => json(route, eventBody))
    await page.goto('/en/events/mock-event')
    await expect(page.getByRole('heading', { level: 1, name: 'Mock Fest' })).toBeVisible()
    await expect(page.getByRole('heading', { name: 'Language' })).toHaveCount(0)
  })
})

test.describe('related events', () => {
  /** Matches only the related list; registered after the detail route, so it wins for that URL. */
  const relatedFeed = /\/api\/events\/[^/?]+\/related$/

  const relatedBody = [
    {
      slug: 'next-mock-night',
      title: 'Next Mock Night',
      eventDate: isoDaysFromNow(40),
      startTime: '23:00',
      venue: { slug: 'mock-venue', name: 'Mock Venue', city: 'Berlin' },
      genreTags: ['Techno'],
      // Shares the act, so the heading is "More like this" and not "Also at Mock Venue" (#3337).
      artistNames: ['Mock Artist'],
    },
  ]

  test('lists events like this one, each a link to its own page', async ({ page }) => {
    const errors = collectPageErrors(page)
    const nextNight = { ...eventBody, slug: 'next-mock-night', title: 'Next Mock Night' }
    await page.route(/\/api\/events\/[^/?]+/, (route) =>
      json(route, route.request().url().includes('next-mock-night') ? nextNight : eventBody),
    )
    await page.route(relatedFeed, (route) => json(route, relatedBody))

    await page.goto('/events/mock-event')

    const section = page.getByTestId('related-events')
    await expect(section.getByRole('heading', { level: 2, name: 'More like this' })).toBeVisible()
    const link = section.getByRole('link', { name: /Next Mock Night/ })
    await expect(link).toHaveAttribute('href', '/en/events/next-mock-night')
    await link.click()
    await expect(page).toHaveURL(/\/events\/next-mock-night$/)
    await expect(page.getByRole('heading', { level: 1, name: 'Next Mock Night' })).toBeVisible()
    expect(errors, 'unexpected uncaught exceptions').toEqual([])
  })

  test('leaves no trace when nothing is like it', async ({ page }) => {
    await page.route(/\/api\/events\/[^/?]+/, (route) => json(route, eventBody))
    await page.route(relatedFeed, (route) => json(route, []))

    await page.goto('/events/mock-event')

    await expect(page.getByRole('heading', { level: 1, name: 'Mock Fest' })).toBeVisible()
    await expect(page.getByTestId('related-events')).toHaveCount(0)
  })

  test('leaves no trace when the list fails', async ({ page }) => {
    await page.route(/\/api\/events\/[^/?]+/, (route) => json(route, eventBody))
    await page.route(relatedFeed, (route) => json(route, { message: 'boom' }, 500))

    await page.goto('/events/mock-event')

    await expect(page.getByRole('heading', { level: 1, name: 'Mock Fest' })).toBeVisible()
    await expect(page.getByTestId('related-events')).toHaveCount(0)
    await expect(page.getByText(/couldn't load/i)).toHaveCount(0)
  })
})

test.describe('venue character tags', () => {
  test('are pills that list every venue with the tag, with their sources once below', async ({
    page,
  }) => {
    const tagged = {
      ...venueBody,
      characterTags: [
        { tag: 'awareness-team', sourceUrl: 'https://www.mock-venue.example/awareness/' },
        { tag: 'queer', sourceUrl: 'https://www.mock-venue.example/awareness/' },
      ],
    }
    await page.route(/\/api\/venues\//, (route) => json(route, tagged))
    await page.goto('/en/venues/mock-venue')

    const tags = page.getByTestId('venue-facets')
    // Display order, not the API's slug order: queer before awareness-team.
    await expect(tags.getByRole('link', { name: /^(Queer|Awareness team)$/ })).toHaveText([
      'Queer',
      'Awareness team',
    ])
    await expect(tags.getByRole('link', { name: 'Queer', exact: true })).toHaveAttribute(
      'href',
      '/en/venues?character=queer',
    )
    // Two tags on one page: the source is listed once.
    const source = tags.getByRole('link', { name: 'mock-venue.example/awareness' })
    await expect(source).toHaveCount(1)
    await expect(source).toHaveAttribute('href', 'https://www.mock-venue.example/awareness/')
  })
})
