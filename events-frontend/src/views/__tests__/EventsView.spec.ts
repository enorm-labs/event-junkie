import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import { defineComponent, h } from 'vue'
import type { EventSummary } from '@/api/types'
import { useCompactView } from '@/composables/useCompactView'
import { eventSummary } from '@/test/fixtures'

const { getMock, foldedMock } = vi.hoisted(() => ({
  getMock: vi.fn<(path: string, init: { params: { query: unknown } }) => Promise<unknown>>(),
  // The block's request (#6906), apart so a test's page mock does not answer it as well.
  foldedMock: vi.fn<(query: unknown) => Promise<unknown>>(() => Promise.resolve({ content: [] })),
}))

vi.mock('@/api/client', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@/api/client')>()),
  api: {
    GET: (path: string, init: { params: { query: { folded?: boolean } } }) =>
      init?.params?.query?.folded ? foldedMock(init.params.query) : getMock(path, init),
  },
  unwrap: (promise: Promise<unknown>) => promise,
}))

const { default: EventsView } = await import('@/views/EventsView.vue')

const Page = defineComponent({ render: () => h('p') })

// 20:00 in Berlin on a Wednesday.
const NOW = '2026-10-07T18:00:00Z'
const TODAY = '2026-10-07'

const started = eventSummary({ slug: 'started', eventDate: TODAY, startTime: '19:00' })
const later = eventSummary({ slug: 'later', eventDate: TODAY, startTime: '23:00' })
// Its assumed end was at 11:30 (#5510).
const morning = eventSummary({
  slug: 'morning',
  eventDate: TODAY,
  startTime: '09:30',
  eventType: 'SHOW',
})
const lastNight = eventSummary({
  slug: 'weekender',
  eventDate: '2026-10-06',
  endDate: '2026-10-08',
  startTime: '22:00',
})

const stubs = {
  EventCard: {
    template: '<article :data-slug="event.slug" :data-lead="lead || undefined" />',
    props: { event: Object, lead: Boolean },
  },
  EventRow: {
    template: '<article :data-slug="event.slug" :data-marks-pick="marksPick || undefined" />',
    props: { event: Object, marksPick: Boolean },
  },
  EventFilterBar: true,
}

let wrapper: VueWrapper | undefined
let router: ReturnType<typeof createRouter>

async function mountAt(path: string) {
  router = createRouter({
    history: createMemoryHistory(),
    routes: [{ path: '/:locale(en|de)/:rest(.*)', component: Page }],
  })
  await router.push(path)
  wrapper = mount(EventsView, { global: { plugins: [router], stubs } })
  await flushPromises()
}

function slugs(): string[] {
  return wrapper!.findAll('article').map((card) => card.attributes('data-slug') ?? '')
}

describe('EventsView with On now', () => {
  beforeEach(() => {
    vi.useFakeTimers({ toFake: ['Date'] })
    vi.setSystemTime(new Date(NOW))
    getMock.mockReset()
    foldedMock.mockReset()
    foldedMock.mockResolvedValue({ content: [] })
    getMock.mockImplementation((path) =>
      Promise.resolve(
        path === '/api/events/calendar'
          ? [lastNight, morning, started, later]
          : { content: [later], page: 0, totalPages: 3, totalElements: 41 },
      ),
    )
  })

  afterEach(() => {
    wrapper?.unmount()
    wrapper = undefined
    vi.useRealTimers()
  })

  it("reads today's calendar with the filters, and lists only what isOnNow accepts", async () => {
    await mountAt('/en/events?now=1&venue=lido&district=kreuzberg&page=2')

    // The festival chip asks for the current festival on its own (#3273), and "Save search" for the
    // session, which the header shares in the app (#3890).
    const own = new Set(['/api/festivals/current', '/api/auth/session'])
    expect(getMock.mock.calls.filter(([path]) => !own.has(path))).toHaveLength(1)
    expect(getMock).toHaveBeenCalledWith('/api/events/calendar', {
      params: {
        query: expect.objectContaining({
          from: TODAY,
          to: TODAY,
          venue: ['lido'],
          district: ['kreuzberg'],
        }),
      },
    })
    expect(slugs()).toEqual(['weekender', 'started'])
    expect(wrapper!.text()).toContain('2 events')
  })

  it('folds a run of weeks into Also running between its opening and its last days', async () => {
    const exhibition = eventSummary({
      slug: 'exhibition',
      title: 'Exhibition',
      eventDate: '2026-10-03',
      endDate: '2026-10-18',
    })
    getMock.mockImplementation(() => Promise.resolve([exhibition, lastNight, started]))

    await mountAt('/en/events?now=1')

    const folded = wrapper!.get('details').findAll('article')
    expect(folded.map((card) => card.attributes('data-slug'))).toEqual(['exhibition'])
    expect(slugs()).toEqual(['weekender', 'started', 'exhibition'])
    expect(wrapper!.text()).toContain('3 events')
  })

  it('shows one list without pagination', async () => {
    await mountAt('/en/events?now=1')

    expect(wrapper!.text()).not.toContain('Show more events')
  })

  it('reads the paged search without On now', async () => {
    await mountAt('/en/events?venue=lido')

    expect(getMock).toHaveBeenCalledWith('/api/events', expect.anything())
    expect(getMock).not.toHaveBeenCalledWith('/api/events/calendar', expect.anything())
    expect(slugs()).toEqual(['later'])
    expect(wrapper!.text()).toContain('Show more events')
  })
})

describe('EventsView growing by Show more events', () => {
  const event = (n: number): EventSummary => eventSummary({ slug: `e${n}`, eventDate: TODAY })
  const pageRequests = () =>
    getMock.mock.calls
      .filter(([path]) => path === '/api/events')
      .map(([, init]) => (init.params.query as { page: number }).page)

  beforeEach(() => {
    getMock.mockReset()
    foldedMock.mockReset()
    foldedMock.mockResolvedValue({ content: [] })
    getMock.mockImplementation((path, init) => {
      if (path !== '/api/events') return Promise.resolve({})
      const page = (init.params.query as { page: number }).page
      return Promise.resolve({
        content: page < 20 ? [event(2 * page), event(2 * page + 1)] : [],
        page,
        totalPages: 20,
        totalElements: 40,
      })
    })
  })

  afterEach(() => {
    wrapper?.unmount()
    wrapper = undefined
  })

  it('appends the next page, fetching only that page, and keeps the filters in the link', async () => {
    await mountAt('/en/events?venue=lido')
    expect(slugs()).toEqual(['e0', 'e1'])

    const link = wrapper!.get('a[href*="page=1"]')
    expect(link.attributes('href')).toContain('venue=lido')
    await link.trigger('click', { button: 0 })
    await flushPromises()

    expect(router.currentRoute.value.query).toEqual({ venue: 'lido', page: '1' })
    expect(slugs()).toEqual(['e0', 'e1', 'e2', 'e3'])
    expect(pageRequests()).toEqual([0, 1])
  })

  it('reloads every page up to a linked one, so the list is as long as the visitor left it', async () => {
    await mountAt('/en/events?page=2')

    expect(pageRequests().sort()).toEqual([0, 1, 2])
    expect(slugs()).toEqual(['e0', 'e1', 'e2', 'e3', 'e4', 'e5'])
    expect(wrapper!.text()).not.toContain('Back to the first events')
  })

  it('starts a far page at that page, with a link back to the start', async () => {
    await mountAt('/en/events?page=12')

    expect(pageRequests()).toEqual([12])
    expect(slugs()).toEqual(['e24', 'e25'])
    expect(wrapper!.get('a[href="/en/events"]').text()).toBe('Back to the first events')
  })

  it('offers no more on the last page', async () => {
    await mountAt('/en/events?page=19')

    expect(wrapper!.text()).not.toContain('Show more events')
  })
})

describe('EventsView calendar subscription', () => {
  beforeEach(() => {
    getMock.mockReset()
    foldedMock.mockReset()
    foldedMock.mockResolvedValue({ content: [] })
    getMock.mockResolvedValue({ content: [later], page: 0, totalPages: 1, totalElements: 1 })
  })

  afterEach(() => {
    wrapper?.unmount()
    wrapper = undefined
  })

  it('offers the calendar for the filters shown in one menu, named after them', async () => {
    await mountAt('/en/events?genre=jazz&district=neukoelln&from=2026-10-10')

    const menu = wrapper!.getComponent({ name: 'CalendarSubscribeMenu' })
    expect(menu.props('path')).toBe(
      '/calendar.ics?locale=en&district=neukoelln&genre=jazz&name=jazz+%C2%B7+Neuk%C3%B6lln',
    )
    expect(menu.props('name')).toBe('Event Junkie · jazz · Neukölln')
    const trigger = wrapper!.get('[data-testid="calendar-subscribe"]')
    expect(trigger.element.tagName).toBe('BUTTON')
    expect(trigger.text()).toContain('Subscribe to calendar')
    expect(trigger.attributes('title')).toMatch(/matching these filters/)
  })

  it('names an unfiltered calendar after the site', async () => {
    await mountAt('/en/events')

    expect(wrapper!.getComponent({ name: 'CalendarSubscribeMenu' }).props('name')).toBe(
      'Event Junkie',
    )
  })
})

describe('EventsView share link', () => {
  const sharedUrl = () => wrapper!.getComponent({ name: 'ShareMenu' }).props('url')

  beforeEach(() => {
    vi.useFakeTimers({ toFake: ['Date'] })
    vi.setSystemTime(new Date(NOW))
    getMock.mockReset()
    foldedMock.mockReset()
    foldedMock.mockResolvedValue({ content: [] })
    getMock.mockResolvedValue({ content: [later], page: 0, totalPages: 3, totalElements: 41 })
  })

  afterEach(() => {
    wrapper?.unmount()
    wrapper = undefined
    vi.useRealTimers()
  })

  it('carries the filters, the dates and the order, and neither the page nor a foreign key', async () => {
    await mountAt(
      `/en/events?from=${TODAY}&to=${TODAY}&genre=jazz&genre=techno&free=true&sort=createdAt,desc&page=2&utm_source=x`,
    )

    const url = new URL(sharedUrl())
    expect(url.origin + url.pathname).toBe('https://event-junkie.de/en/events')
    expect([...url.searchParams]).toEqual([
      ['genre', 'jazz'],
      ['genre', 'techno'],
      ['free', 'true'],
      ['from', TODAY],
      ['to', TODAY],
      ['sort', 'createdAt,desc'],
    ])
  })

  it('keeps On now, which takes the place of the dates', async () => {
    getMock.mockResolvedValue([started])
    await mountAt('/en/events?now=1')

    expect(sharedUrl()).toBe('https://event-junkie.de/en/events?now=1')
  })

  it('has no query without filters', async () => {
    await mountAt('/en/events')

    expect(sharedUrl()).toBe('https://event-junkie.de/en/events')
  })

  it('stays on an empty result', async () => {
    getMock.mockResolvedValue({ content: [], page: 0, totalPages: 0, totalElements: 0 })
    await mountAt('/en/events?genre=jazz')

    expect(sharedUrl()).toBe('https://event-junkie.de/en/events?genre=jazz')
  })
})

describe('EventsView with a date range', () => {
  beforeEach(() => {
    vi.useFakeTimers({ toFake: ['Date'] })
    vi.setSystemTime(new Date(NOW))
    getMock.mockReset()
    foldedMock.mockReset()
    foldedMock.mockResolvedValue({ content: [] })
    getMock.mockResolvedValue({ content: [], page: 0, totalPages: 0, totalElements: 0 })
  })

  afterEach(() => {
    wrapper?.unmount()
    wrapper = undefined
    vi.useRealTimers()
  })

  function query(): Record<string, unknown> {
    return getMock.mock.lastCall![1].params.query as Record<string, unknown>
  }

  it('asks for events still running on the first day of the range', async () => {
    await mountAt('/en/events?from=2026-10-10&to=2026-10-10')

    expect(query()).toMatchObject({ from: '2026-10-10', to: '2026-10-10', running: true })
  })

  it('sends no running flag without a from', async () => {
    await mountAt('/en/events?venue=lido')
    expect(query().running).toBeUndefined()

    wrapper!.unmount()
    await mountAt('/en/events?to=2026-10-10')
    expect(query().running).toBeUndefined()
  })

  it('folds a run of weeks that opened before today out of the list with no range (#4656)', async () => {
    const exhibition = eventSummary({
      slug: 'exhibition',
      title: 'Exhibition',
      eventDate: '2026-04-30',
      endDate: '2026-12-06',
    })
    const closing = eventSummary({
      slug: 'closing',
      title: 'Closing',
      eventDate: '2026-09-01',
      endDate: '2026-10-08',
    })
    const opening = eventSummary({
      slug: 'opening',
      title: 'Opening',
      eventDate: TODAY,
      endDate: '2026-11-30',
    })
    getMock.mockResolvedValue({
      content: [closing, opening, started],
      page: 0,
      totalPages: 1,
      totalElements: 3,
    })
    foldedMock.mockResolvedValueOnce({ content: [exhibition] })

    await mountAt('/en/events')

    // The BFF folds a paged list (#6906): the page leaves the run out, and one more request fills the block.
    const pageQuery = getMock.mock.calls.find(([path]) => path === '/api/events')?.[1].params.query
    expect(pageQuery).toMatchObject({ fold: TODAY })
    expect(foldedMock).toHaveBeenCalledWith(
      expect.objectContaining({ fold: TODAY, folded: true, page: 0, size: 100 }),
    )
    const folded = wrapper!.get('details').findAll('article')
    expect(folded.map((card) => card.attributes('data-slug'))).toEqual(['exhibition'])
    expect(slugs()).toEqual(['closing', 'opening', 'started', 'exhibition'])
  })

  it('does not fold a list that reads back through the years', async () => {
    const exhibition = eventSummary({
      slug: 'exhibition',
      eventDate: '2026-04-30',
      endDate: '2026-12-06',
    })
    getMock.mockResolvedValue({ content: [exhibition], page: 0, totalPages: 1, totalElements: 1 })

    await mountAt('/en/events?to=2026-10-10')

    expect(wrapper!.find('details').exists()).toBe(false)
    expect(slugs()).toEqual(['exhibition'])
    expect(foldedMock).not.toHaveBeenCalled()
  })

  it('folds a run of weeks that opened before the range into Also running', async () => {
    const exhibition = eventSummary({
      slug: 'exhibition',
      title: 'Exhibition',
      eventDate: '2026-10-03',
      endDate: '2026-10-25',
    })
    const weekender = eventSummary({
      slug: 'weekender',
      eventDate: '2026-10-09',
      endDate: '2026-10-12',
    })
    getMock.mockResolvedValue({ content: [weekender], page: 0, totalPages: 1, totalElements: 1 })
    foldedMock.mockResolvedValueOnce({ content: [exhibition] })

    await mountAt('/en/events?from=2026-10-10&to=2026-10-11')

    expect(foldedMock).toHaveBeenCalledWith(
      expect.objectContaining({ fold: '2026-10-10', folded: true }),
    )
    const folded = wrapper!.get('details').findAll('article')
    expect(folded.map((card) => card.attributes('data-slug'))).toEqual(['exhibition'])
    expect(slugs()).toEqual(['weekender', 'exhibition'])
  })
})

describe('EventsView lead', () => {
  beforeEach(() => {
    vi.useFakeTimers({ toFake: ['Date'] })
    vi.setSystemTime(new Date(NOW))
    getMock.mockReset()
    foldedMock.mockReset()
    foldedMock.mockResolvedValue({ content: [] })
  })

  afterEach(() => {
    wrapper?.unmount()
    wrapper = undefined
    vi.useRealTimers()
  })

  it('puts the pick first at lead size, and does not show it twice', async () => {
    getMock.mockResolvedValue({
      content: [started, later],
      page: 0,
      totalPages: 1,
      totalElements: 2,
      lead: later,
    })

    await mountAt('/en/events')

    expect(slugs()).toEqual(['later', 'started'])
    expect(wrapper!.get('[data-lead]').attributes('data-slug')).toBe('later')
  })

  it('leads with a pick from a later page as well', async () => {
    const pick = eventSummary({ slug: 'pick', eventDate: '2026-10-20' })
    getMock.mockResolvedValue({
      content: [started, later],
      page: 0,
      totalPages: 3,
      totalElements: 41,
      lead: pick,
    })

    await mountAt('/en/events')

    expect(slugs()).toEqual(['pick', 'started', 'later'])
  })

  it('keeps the grid even without a pick', async () => {
    getMock.mockResolvedValue({
      content: [started, later],
      page: 0,
      totalPages: 1,
      totalElements: 2,
    })

    await mountAt('/en/events')

    expect(slugs()).toEqual(['started', 'later'])
    expect(wrapper!.find('[data-lead]').exists()).toBe(false)
  })

  it('keeps the pick in its place in the compact view, and asks the rows to mark it (#3065)', async () => {
    const { toggle } = useCompactView()
    getMock.mockResolvedValue({
      content: [started, { ...later, featured: true }],
      page: 0,
      totalPages: 1,
      totalElements: 2,
      lead: { ...later, featured: true },
    })
    toggle()
    try {
      await mountAt('/en/events')

      expect(slugs()).toEqual(['started', 'later'])
      expect(wrapper!.find('[data-lead]').exists()).toBe(false)
      expect(wrapper!.findAll('[data-marks-pick]')).toHaveLength(2)
    } finally {
      toggle()
    }
  })
})

describe('EventsView sort', () => {
  beforeEach(() => {
    vi.useFakeTimers({ toFake: ['Date'] })
    vi.setSystemTime(new Date(NOW))
    getMock.mockReset()
    foldedMock.mockReset()
    foldedMock.mockResolvedValue({ content: [] })
    getMock.mockResolvedValue({ content: [later], page: 0, totalPages: 1, totalElements: 1 })
  })

  afterEach(() => {
    wrapper?.unmount()
    wrapper = undefined
    vi.useRealTimers()
  })

  function sortButtons(): string[] {
    return wrapper!
      .get('[role="group"]')
      .findAll('button')
      .map((button) => button.text())
  }

  function sentSort(): unknown {
    return (getMock.mock.lastCall![1].params.query as { sort?: unknown }).sort
  }

  function dateButton() {
    return wrapper!.get('[role="group"]').findAll('button')[0]!
  }

  it('offers newest added beside the date on the upcoming list, and sends it', async () => {
    await mountAt('/en/events?sort=createdAt,desc')

    expect(sortButtons()).toEqual(['Date', 'Newest added'])
    expect(sentSort()).toEqual(['createdAt,desc'])
  })

  it('drops newest added for a range into the past, where ended events show', async () => {
    await mountAt('/en/events?from=2026-09-01&sort=createdAt,desc')

    expect(sortButtons()).toEqual(['Date'])
    expect(dateButton().attributes('aria-label')).toBe('Date, earliest first')
    expect(sentSort()).toBeUndefined()
  })

  it('flips the date on a range into the past, and keeps the default out of the URL', async () => {
    await mountAt('/en/events?from=2026-09-01')

    await dateButton().trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.query.sort).toBe('eventDate,desc')
    expect(sentSort()).toEqual(['eventDate,desc'])
    expect(dateButton().attributes('aria-label')).toBe('Date, latest first')

    await dateButton().trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.query.sort).toBeUndefined()
  })

  it('reads a range wholly in the past latest first, and earliest first goes into the URL', async () => {
    await mountAt('/en/events?from=2026-09-01&to=2026-09-30')

    expect(dateButton().attributes('aria-label')).toBe('Date, latest first')
    await dateButton().trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.query.sort).toBe('eventDate,asc')
  })

  it('offers no sort on On now', async () => {
    getMock.mockResolvedValue([later])
    await mountAt('/en/events?now=1')

    expect(wrapper!.find('[role="group"]').exists()).toBe(false)
  })
})

describe('EventsView festival chips (#3273)', () => {
  const fete = { slug: 'fete', name: 'Fête', firstDay: TODAY, lastDay: '2026-10-09' }
  const jazz = { slug: 'jazz', name: 'Jazz', firstDay: '2026-10-01', lastDay: TODAY }
  const upcoming = {
    slug: 'upcoming',
    name: 'Upcoming',
    firstDay: '2026-10-08',
    lastDay: '2026-10-09',
  }

  beforeEach(() => {
    vi.useFakeTimers({ toFake: ['Date'] })
    vi.setSystemTime(new Date(NOW))
  })

  afterEach(() => {
    wrapper?.unmount()
    wrapper = undefined
    vi.useRealTimers()
  })

  async function chipsFor(current: unknown) {
    wrapper?.unmount()
    getMock.mockReset()
    foldedMock.mockReset()
    foldedMock.mockResolvedValue({ content: [] })
    getMock.mockImplementation((path) =>
      Promise.resolve(
        path === '/api/festivals/current'
          ? current
          : { content: [later], page: 0, totalPages: 1, totalElements: 1 },
      ),
    )
    await mountAt('/en/events')
    return wrapper!.findComponent({ name: 'EventFilterBar' }).props('festivals')
  }

  it('offers a festival while it runs, on its first and its last day', async () => {
    expect(await chipsFor([fete])).toEqual([fete])
    expect(await chipsFor([jazz])).toEqual([jazz])
  })

  it('offers one chip per running festival, in the order the BFF lists them', async () => {
    expect(await chipsFor([jazz, fete])).toEqual([jazz, fete])
  })

  it('offers nothing for a festival that starts later, or when there is none', async () => {
    expect(await chipsFor([fete, upcoming])).toEqual([fete])
    expect(await chipsFor([upcoming])).toEqual([])
    expect(await chipsFor([])).toEqual([])
    expect(await chipsFor(undefined)).toEqual([])
  })
})
