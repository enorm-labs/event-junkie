import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import { defineComponent, h } from 'vue'
import type { LineupEntry } from '@/api/types'
import { artistSummary, eventDetail, lineupEntry } from '@/test/fixtures'

const { fetchFollows, renderTimetableImage, shareOrDownloadFile } = vi.hoisted(() => ({
  fetchFollows: vi.fn<() => Promise<unknown[]>>(),
  renderTimetableImage: vi.fn<(...args: unknown[]) => Promise<Blob>>(),
  shareOrDownloadFile: vi.fn<() => Promise<string>>(),
}))
vi.mock('@/api/account', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@/api/account')>()),
  fetchFollows,
}))
vi.mock('@/lib/timetableImage', () => ({ renderTimetableImage }))
vi.mock('@/lib/saveFile', () => ({ shareOrDownloadFile }))
vi.mock('@/lib/outbound', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@/lib/outbound')>()),
  countFeature: vi.fn<() => void>(),
}))

const { setSession } = await import('@/composables/useSession')
const { default: EventLineup } = await import('@/components/EventLineup.vue')

const Page = defineComponent({ render: () => h('p') })
// The menu's portal and open state are reka-ui's; here the items render in place and a click selects.
const stubs = {
  DropdownMenu: { template: '<div><slot /></div>' },
  DropdownMenuTrigger: { template: '<div><slot /></div>' },
  DropdownMenuContent: { template: '<div role="menu"><slot /></div>' },
  DropdownMenuItem: {
    template: '<button role="menuitem" @click="$emit(\'select\')"><slot /></button>',
    emits: ['select'],
  },
}

const act = (name: string, stage: string, time: string, more: Partial<LineupEntry> = {}) =>
  lineupEntry({
    artist: artistSummary({ name, slug: name.toLowerCase() }),
    role: 'DJ',
    stage,
    setStart: `2099-06-${time < '06' ? '13' : '12'}T${time}:00+02:00`,
    ...more,
  })
const night = [
  act('Ada', 'Main', '22:00'),
  act('Berta', 'Main', '23:30', { slot: 1, slotJoin: 'B2B' }),
  act('Cleo', 'Main', '23:30', { slot: 1, slotJoin: 'B2B' }),
  act('Dora', 'Main', '01:00'),
  act('Emma', 'Bar', '23:00'),
]

let wrapper: VueWrapper | undefined

beforeEach(() => {
  setSession(null)
  fetchFollows.mockReset().mockResolvedValue([])
  renderTimetableImage.mockReset().mockResolvedValue(new Blob())
  shareOrDownloadFile.mockReset().mockResolvedValue('downloaded')
})

afterEach(() => {
  vi.useRealTimers()
  wrapper?.unmount()
  wrapper = undefined
})

async function mountLineup(lineup = night, event = {}): Promise<VueWrapper> {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [{ path: '/:rest(.*)', component: Page }],
  })
  const props = {
    event: eventDetail({ slug: 'a-night', eventDate: '2099-06-12', lineup, ...event }),
  }
  wrapper = mount(EventLineup, { props, global: { plugins: [router], stubs } })
  await flushPromises()
  return wrapper
}

const press = (view: VueWrapper, name: string) =>
  view
    .findAll('button')
    .find((button) => button.text() === name)!
    .trigger('click')
const saveButton = (view: VueWrapper) =>
  view.findAll('button').find((button) => button.text() === 'Save image')!
const boxes = (view: VueWrapper) => view.findAll<HTMLInputElement>('input[type="checkbox"]')
/** The checkbox whose label holds `name`. */
const box = (view: VueWrapper, name: string) =>
  view.get<HTMLInputElement>(
    `[id="${view
      .findAll('label')
      .find((label) => label.text().includes(name))!
      .attributes('for')}"]`,
  )
const picked = (view: VueWrapper) =>
  view
    .findAll('label')
    .filter(
      (label) => view.get<HTMLInputElement>(`[id="${label.attributes('for')}"]`).element.checked,
    )
    .map((label) =>
      label
        .text()
        .replace(/\u2060/g, '')
        .replace(/\s+/g, ' '),
    )

describe('picking sets for the timetable image (#7965)', () => {
  it('saves the whole timetable from the menu, with no set marked', async () => {
    const view = await mountLineup()
    expect(boxes(view)).toHaveLength(0)

    await press(view, 'Timetable without highlights')
    await vi.waitFor(() => expect(view.text()).toContain('Timetable saved as an image.'))
    expect(renderTimetableImage.mock.calls[0]![1]).toBeNull()
  })

  it('gives every set one checkbox, a b2b slot too, and leaves no link inside a row', async () => {
    const view = await mountLineup()
    await press(view, 'Highlight my sets in the timetable')

    expect(boxes(view)).toHaveLength(4)
    expect(view.findAll('li a')).toHaveLength(0)
    await box(view, 'Berta').setValue(true)
    expect(picked(view)).toEqual(['Berta b2b Cleo'])
    expect(view.text()).toContain('1 set highlighted')
  })

  it('keeps the picks across the views, a minute of the clock and a new reading of the event', async () => {
    vi.useFakeTimers()
    const view = await mountLineup()
    await press(view, 'Highlight my sets in the timetable')
    await box(view, 'Dora').setValue(true)

    await press(view, 'Timetable')
    expect(picked(view)).toEqual(['Dora'])
    await box(view, 'Emma').setValue(true)
    await vi.advanceTimersByTimeAsync(61_000)
    await view.setProps({
      event: eventDetail({ slug: 'a-night', lineup: night.map((entry) => ({ ...entry })) }),
    })

    await press(view, 'List')
    expect(picked(view)).toEqual(['Dora', 'Emma'])
  })

  it.each([
    ['downloaded', 'Timetable saved as an image.'],
    ['shared', ''],
  ])(
    'hands the picks to the image, and leaves the mode once it is %s',
    async (outcome, message) => {
      shareOrDownloadFile.mockResolvedValue(outcome)
      const view = await mountLineup()
      await press(view, 'Highlight my sets in the timetable')
      expect(saveButton(view).attributes('disabled')).toBeDefined()

      await box(view, 'Ada').setValue(true)
      await saveButton(view).trigger('click')
      await vi.waitFor(() => expect(boxes(view)).toHaveLength(0))
      await flushPromises()

      expect(view.get('[role="status"]').text()).toBe(message)
      expect(renderTimetableImage.mock.calls[0]![1]).toEqual(
        new Set(['Main|2099-06-12T22:00:00+02:00|ada']),
      )
    },
  )

  it('keeps the picks when the share sheet is closed', async () => {
    shareOrDownloadFile.mockResolvedValue('cancelled')
    const view = await mountLineup()
    await press(view, 'Highlight my sets in the timetable')
    await box(view, 'Ada').setValue(true)
    await saveButton(view).trigger('click')
    await vi.waitFor(() => expect(shareOrDownloadFile).toHaveBeenCalled())
    await flushPromises()

    expect(picked(view)).toEqual(['Ada'])
  })

  it('keeps the picks when the image fails, and says so', async () => {
    vi.spyOn(console, 'error').mockImplementation(() => {})
    renderTimetableImage.mockRejectedValue(new Error('no canvas'))
    const view = await mountLineup()
    await press(view, 'Highlight my sets in the timetable')
    await box(view, 'Ada').setValue(true)
    await saveButton(view).trigger('click')
    await vi.waitFor(() => expect(view.text()).toContain('The image could not be made.'))

    expect(picked(view)).toEqual(['Ada'])
  })

  it('leaves the page as before on Cancel, and starts empty the next time', async () => {
    const view = await mountLineup()
    const before = view.get('section').html()
    await press(view, 'Highlight my sets in the timetable')
    await box(view, 'Ada').setValue(true)
    await press(view, 'Cancel')

    expect(view.get('section').html()).toBe(before)
    await press(view, 'Highlight my sets in the timetable')
    expect(picked(view)).toEqual([])
  })

  it('unfolds a long night while picking, sets that are over included, and folds it again', async () => {
    vi.useFakeTimers({ now: new Date('2099-06-13T02:00:00+02:00'), toFake: ['Date'] })
    const lineup = Array.from({ length: 51 }, (_, index) =>
      act(`Act${index}`, `Floor ${index % 4}`, `${20 + (index % 4)}:${10 + (index % 40)}`),
    )
    const view = await mountLineup(lineup, { startTime: '20:00:00' })
    expect(view.findAll('li')).toHaveLength(8)

    await press(view, 'Highlight my sets in the timetable')
    expect(boxes(view)).toHaveLength(51)
    expect(view.find('[data-testid="lineup-show-all"]').exists()).toBe(false)

    await press(view, 'Cancel')
    expect(view.findAll('li')).toHaveLength(8)
  })

  it.each([{ status: 'CANCELLED' }, { eventDate: '2020-06-12' }])(
    'works on a night with %o',
    async (event) => {
      const view = await mountLineup(night.slice(0, 1), event)
      await press(view, 'Highlight my sets in the timetable')
      expect(boxes(view)).toHaveLength(1)
    },
  )

  it('adds the acts the account follows only on a press, and a slot with one of them', async () => {
    setSession({ email: 'ada@example.com' } as Parameters<typeof setSession>[0])
    fetchFollows.mockResolvedValue([
      { kind: 'artist', slug: 'cleo' },
      { kind: 'artist', slug: 'emma' },
      { kind: 'artist', slug: 'elsewhere' },
    ])
    const view = await mountLineup()
    await press(view, 'Highlight my sets in the timetable')
    await box(view, 'Ada').setValue(true)
    expect(picked(view)).toEqual(['Ada'])

    await press(view, 'Add the acts I follow')
    expect(picked(view)).toEqual([
      'Ada',
      'Berta b2b Cleo (you follow this act)',
      'Emma (you follow this act)',
    ])
  })

  it('offers no followed acts when none of them plays here', async () => {
    setSession({ email: 'berta@example.com' } as Parameters<typeof setSession>[0])
    fetchFollows.mockResolvedValue([{ kind: 'artist', slug: 'elsewhere' }])
    const view = await mountLineup()
    await press(view, 'Highlight my sets in the timetable')

    expect(view.text()).toContain('No set highlighted')
    expect(view.text()).not.toContain('Add the acts I follow')
  })
})
