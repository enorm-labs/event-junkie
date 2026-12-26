import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import { defineComponent, h } from 'vue'
import { setI18nLocale } from '@/i18n'
import type { TopicSlug } from '@/lib/topics'
import { eventSummary } from '@/test/fixtures'

const { getMock } = vi.hoisted(() => ({
  getMock: vi.fn<(path: string, init: { params: { query: unknown } }) => Promise<unknown>>(),
}))

vi.mock('@/api/client', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@/api/client')>()),
  api: { GET: getMock },
  unwrap: (promise: Promise<unknown>) => promise,
}))

const { default: TopicView } = await import('@/views/TopicView.vue')

const Page = defineComponent({ render: () => h('p') })

const stubs = {
  EventCard: { template: '<article :data-slug="event.slug" />', props: { event: Object } },
  EventRow: { template: '<article :data-slug="event.slug" />', props: { event: Object } },
}

let wrapper: VueWrapper | undefined

async function mountTopic(topic: TopicSlug, locale: 'en' | 'de' = 'en') {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [{ path: '/:locale(en|de)/:rest(.*)', component: Page }],
  })
  await router.push(`/${locale}/berlin/${topic}`)
  setI18nLocale(locale)
  wrapper = mount(TopicView, { props: { topic }, global: { plugins: [router], stubs } })
  await flushPromises()
  return wrapper
}

/** The query of each list request; the second request of a load fills the "Running for weeks" block. */
function listQueries() {
  return getMock.mock.calls
    .map(([, init]) => init.params.query as { folded?: boolean })
    .filter((query) => !query.folded)
}

function filterLink(view: VueWrapper) {
  return view
    .findAll('a')
    .find((a) => a.text() === 'Filter by day, district or price')
    ?.attributes('href')
}

describe('TopicView', () => {
  beforeEach(() => {
    getMock.mockReset()
    getMock.mockImplementation((_path, init) =>
      Promise.resolve(
        (init.params.query as { folded?: boolean }).folded
          ? { content: [] }
          : {
              content: [eventSummary({ slug: 'night', title: 'Night', eventDate: '2099-01-10' })],
              page: 0,
              totalPages: 1,
              totalElements: 1,
            },
      ),
    )
  })

  afterEach(() => {
    wrapper?.unmount()
    wrapper = undefined
    vi.useRealTimers()
    setI18nLocale('en')
  })

  it('lists the events of its topic, under the title a search result shows', async () => {
    const view = await mountTopic('techno', 'de')

    expect(listQueries()).toEqual([expect.objectContaining({ genre: ['techno'], page: 0 })])
    expect(view.get('h1').text()).toBe('Techno in Berlin')
    expect(view.text()).toContain('Technopartys')
    expect(view.findAll('article')).toHaveLength(1)
  })

  it('links the events list with the same filter', async () => {
    expect(filterLink(await mountTopic('concerts'))).toBe('/en/events?eventType=CONCERT')
    wrapper?.unmount()
    expect(filterLink(await mountTopic('free'))).toBe('/en/events?free=true')
    wrapper?.unmount()
    expect(filterLink(await mountTopic('open-stages'))).toBe('/en/events?feature=open-stage')
  })

  it('asks for the weekend, with what opened before it, and folds on its first day', async () => {
    vi.useFakeTimers({ now: new Date('2026-12-16T12:00:00Z'), toFake: ['Date'] })
    const view = await mountTopic('this-weekend')

    expect(listQueries()).toEqual([
      expect.objectContaining({
        from: '2026-12-18',
        to: '2026-12-20',
        running: true,
        fold: '2026-12-18',
      }),
    ])
    expect(filterLink(view)).toBe('/en/events?from=2026-12-18&to=2026-12-20')
  })

  it('starts over when the visitor goes from one topic to another', async () => {
    const view = await mountTopic('techno')
    await view.setProps({ topic: 'jazz' })
    await flushPromises()

    expect(listQueries()).toEqual([
      expect.objectContaining({ genre: ['techno'] }),
      expect.objectContaining({ genre: ['jazz'] }),
    ])
    expect(view.get('h1').text()).toBe('Jazz in Berlin')
  })

  it('says so when nothing is listed, and offers every event instead', async () => {
    getMock.mockResolvedValue({ content: [], page: 0, totalPages: 0, totalElements: 0 })
    const view = await mountTopic('indie')

    expect(view.text()).toContain('Nothing is listed here right now.')
    expect(view.get('a[href="/en/events"]').text()).toBe('All events')
  })
})
