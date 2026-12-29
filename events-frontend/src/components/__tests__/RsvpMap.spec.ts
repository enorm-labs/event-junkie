import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import { defineComponent, h } from 'vue'
import { todayIso } from '@/lib/format'
import type { MapPin } from '@/lib/mapPins'
import { eventSummary, venueSummary } from '@/test/fixtures'

const account = vi.hoisted(() => ({
  fetchSession: vi.fn<() => Promise<unknown>>(),
  fetchRsvps: vi.fn<() => Promise<Record<string, string>>>(),
  fetchRsvpCalendar: vi.fn<(from: string, to: string) => Promise<unknown[]>>(),
  prepareCsrf: vi.fn<() => Promise<void>>(),
  setRsvp: vi.fn<() => Promise<void>>(),
  withdrawRsvp: vi.fn<() => Promise<void>>(),
}))
vi.mock('@/api/account', () => account)

// MapLibre needs WebGL; the stub records the pins the view hands the map.
vi.mock('@/components/VenueMap.vue', () => ({
  default: defineComponent({
    name: 'VenueMap',
    props: {
      selected: { type: String, default: null },
      pins: { type: Array, default: () => [] },
    },
    setup:
      (_, { slots }) =>
      () =>
        h('div', { 'data-testid': 'venue-map' }, slots.default?.()),
  }),
  __esModule: true,
}))

const { default: RsvpMap } = await import('@/components/RsvpMap.vue')
const { setSession } = await import('@/composables/useSession')

const Page = defineComponent({ render: () => h('p') })
const kater = venueSummary({ slug: 'kater', name: 'Kater Blau', latitude: 52.51, longitude: 13.42 })
const nowhere = venueSummary({ slug: 'nowhere', name: 'Nowhere', latitude: null, longitude: null })
const later = (slug: string, venue = kater) =>
  eventSummary({ slug, title: slug, eventDate: todayIso(), startTime: '23:59:00', venue })

let wrapper: VueWrapper | undefined

beforeEach(() => {
  vi.resetAllMocks()
  account.fetchRsvps.mockResolvedValue({ one: 'interested', two: 'going' })
  setSession({ email: 'ada@example.com' } as never)
})
afterEach(() => {
  wrapper?.unmount()
  wrapper = undefined
})

async function mountMap() {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [{ path: '/:locale(en|de)/:rest(.*)', component: Page }],
  })
  await router.push('/en/my-calendar?view=map')
  wrapper = mount(RsvpMap, { global: { plugins: [router] } })
  await flushPromises()
  return wrapper
}

describe('RsvpMap', () => {
  it('pins the planned events by venue, Going over Interested, and says where it cannot', async () => {
    account.fetchRsvpCalendar.mockResolvedValue([
      later('one'),
      later('two'),
      later('three', nowhere),
    ])
    const view = await mountMap()
    const pins = view.getComponent({ name: 'VenueMap' }).props('pins') as MapPin[]

    expect(pins).toHaveLength(1)
    expect(pins[0]).toMatchObject({ slug: 'kater', badge: '2', rsvp: 'going' })
    expect(pins[0]?.label).toBe('Kater Blau: 2 events, you are going')
    expect(view.text()).toContain('1 more at a venue without a location')
  })

  it('asks for every upcoming day the calendar window holds, with no day filter', async () => {
    account.fetchRsvpCalendar.mockResolvedValue([])
    const view = await mountMap()
    const [from, to] = account.fetchRsvpCalendar.mock.lastCall ?? []

    expect(from).toBe(todayIso())
    expect(to).toMatch(/^\d{4}-\d{2}-\d{2}$/)
    expect(to).not.toBe(from)
    expect(view.findAll('button[aria-pressed]')).toHaveLength(0)
  })

  it('without a pinned plan, offers the public map instead of an empty one', async () => {
    account.fetchRsvpCalendar.mockResolvedValue([])
    const view = await mountMap()

    expect(view.find('[data-testid="venue-map"]').exists()).toBe(false)
    expect(view.get('a[href="/en/map"]').text()).toBe('Find something on the map')
  })
})
