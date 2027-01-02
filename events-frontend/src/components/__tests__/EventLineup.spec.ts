import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import { defineComponent, h } from 'vue'
import type { LineupEntry } from '@/api/types'
import { i18n } from '@/i18n'
import { artistSummary, eventDetail, lineupEntry } from '@/test/fixtures'

const { fetchFollows } = vi.hoisted(() => ({ fetchFollows: vi.fn<() => Promise<unknown[]>>() }))
vi.mock('@/api/account', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@/api/account')>()),
  fetchFollows,
}))

const { setSession } = await import('@/composables/useSession')
const { default: EventLineup } = await import('@/components/EventLineup.vue')

const Page = defineComponent({ render: () => h('p') })
const me = { email: 'ada@example.com' } as Parameters<typeof setSession>[0]
const TICK = '[data-testid="followed-act"]'

const act = (name: string, more: Partial<LineupEntry> = {}) =>
  lineupEntry({
    artist: artistSummary({ name, slug: name.toLowerCase() }),
    role: 'DJ',
    ...more,
  })
const at = (stage: string, time: string) => ({
  stage,
  setStart: `2099-06-12T${time}:00+02:00`,
})

let wrapper: VueWrapper | undefined

beforeEach(() => {
  setSession(me)
  fetchFollows.mockReset()
  fetchFollows.mockResolvedValue([
    { kind: 'artist', slug: 'ada' },
    { kind: 'venue', slug: 'berta' },
  ])
})

afterEach(() => {
  i18n.global.locale.value = 'en'
  wrapper?.unmount()
  wrapper = undefined
  window.history.replaceState(null, '')
})

async function mountLineup(lineup: LineupEntry[]) {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [{ path: '/:rest(.*)', component: Page }],
  })
  wrapper = mount(EventLineup, {
    props: { event: eventDetail({ slug: 'a-night', eventDate: '2099-06-12', lineup }) },
    global: { plugins: [router] },
  })
  await flushPromises()
  return wrapper
}

/** The names of the links that carry the tick. */
const ticked = (view: VueWrapper) =>
  view
    .findAll('a')
    .filter((link) => link.find(TICK).exists())
    .map((link) => link.attributes('href')?.split('/').pop())

describe('the tick on a followed act (#7964)', () => {
  it('stands in the plain line-up, with its words for a screen reader', async () => {
    const view = await mountLineup([act('Ada'), act('Berta')])

    expect(ticked(view)).toEqual(['ada'])
    expect(view.get('a[href$="/artists/ada"] .sr-only').text()).toBe('(you follow this act)')
  })

  it('says it in German', async () => {
    i18n.global.locale.value = 'de'
    const view = await mountLineup([act('Ada')])

    expect(view.get('a .sr-only').text()).toBe('(du folgst diesem Act)')
  })

  it('stands in the running order, as a list and as a timetable', async () => {
    const view = await mountLineup([
      act('Ada', at('Main', '20:00')),
      act('Berta', at('Bar', '20:00')),
    ])
    expect(ticked(view)).toEqual(['ada'])

    await view
      .findAll('button')
      .find((button) => button.text() === 'Timetable')!
      .trigger('click')
    expect(view.find('[data-testid="timetable"]').exists()).toBe(true)
    expect(ticked(view)).toEqual(['ada'])
  })

  it('stands on one of two acts in a b2b slot', async () => {
    const view = await mountLineup([
      act('Berta', { slot: 1, slotJoin: 'B2B' }),
      act('Ada', { slot: 1, slotJoin: 'B2B' }),
    ])

    expect(view.findAll('li')).toHaveLength(1)
    expect(ticked(view)).toEqual(['ada'])
  })

  it('leaves the line-up as it is after a failed request', async () => {
    fetchFollows.mockRejectedValue(new Error('503'))
    const view = await mountLineup([act('Ada')])

    expect(view.find(TICK).exists()).toBe(false)
    expect(view.get('li').text()).toContain('Ada')
  })

  it('asks for the follows only when signed in and the event has a line-up', async () => {
    await mountLineup([])
    expect(fetchFollows).not.toHaveBeenCalled()
    wrapper!.unmount()

    setSession(null)
    const view = await mountLineup([act('Ada')])
    expect(fetchFollows).not.toHaveBeenCalled()
    expect(view.find(TICK).exists()).toBe(false)
  })
})

describe('on Back from an act', () => {
  const bill = [
    ...Array.from({ length: 11 }, (_, index) =>
      act(`Main${index}`, at('Main', `${10 + index}:00`)),
    ),
    act('Cleo', at('Bar', '20:00')),
  ]
  const button = (view: VueWrapper, name: string) =>
    view.findAll('button').find((candidate) => candidate.text() === name)!

  it('shows the timetable and the floor the visitor left', async () => {
    window.history.replaceState({ position: 3 }, '')
    const left = await mountLineup(bill)
    await button(left, 'Timetable').trigger('click')
    await button(left, 'Bar').trigger('click')
    expect(window.history.state).toMatchObject({ position: 3 })
    left.unmount()

    const back = await mountLineup(bill)
    expect(button(back, 'Timetable').attributes('aria-pressed')).toBe('true')
    expect(button(back, 'Bar').attributes('aria-pressed')).toBe('true')
  })

  it('keeps the lineup unfolded', async () => {
    const left = await mountLineup(bill)
    expect(left.findAll('li')).toHaveLength(8)
    await button(left, 'Show all 12 artists').trigger('click')
    left.unmount()

    expect((await mountLineup(bill)).findAll('li')).toHaveLength(12)
  })

  it('shows the first floor when the one the visitor left is gone', async () => {
    window.history.replaceState({ timetableChosen: true, timetableFloor: 5 }, '')
    const back = await mountLineup(bill)
    expect(button(back, 'Main').attributes('aria-pressed')).toBe('true')
  })

  it('starts with the folded list on a fresh visit', async () => {
    const view = await mountLineup(bill)
    expect(button(view, 'List').attributes('aria-pressed')).toBe('true')
    expect(view.findAll('li')).toHaveLength(8)
  })
})
