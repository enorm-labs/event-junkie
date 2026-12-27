import { afterEach, describe, expect, it, vi } from 'vitest'

import FullCalendar from '@fullcalendar/vue3'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import EventCalendar from '@/components/EventCalendar.vue'
import { i18n } from '@/i18n'
import { addDays, formatLongDate, todayIso } from '@/lib/format'

/** The calendar's chrome follows the page locale, and its times use the 24-hour clock (#2658). */

const tonight = [
  { title: 'A Night', start: `${todayIso()}T18:00:00`, extendedProps: { slug: 'a-night' } },
]

/** The month grid by default; a month cell draws no time, so a test of the times opens the week grid. */
async function render(locale: 'en' | 'de', initialView?: string) {
  i18n.global.locale.value = locale
  const wrapper = mount(EventCalendar, {
    props: { events: tonight, initialView },
    attachTo: document.body,
  })
  await flushPromises()
  return wrapper
}

describe('EventCalendar', () => {
  afterEach(() => {
    i18n.global.locale.value = 'en'
    document.body.innerHTML = ''
    vi.unstubAllGlobals()
  })

  it('labels the today button in German on a German page', async () => {
    const wrapper = await render('de')

    const buttons = wrapper.findAll('button').map((button) => button.text())
    expect(buttons).toContain('Heute')
    expect(buttons).not.toContain('Today')
  })

  it.each(['en', 'de'] as const)(
    'names every %s toolbar button by its visible words',
    async (locale) => {
      const wrapper = await render(locale)

      // axe's label-content-name-mismatch matches whole words, so "Monatsansicht" does not name "Monat".
      const labelled = wrapper.findAll('button').filter((button) => button.text() !== '')
      expect(labelled.length).toBeGreaterThan(1)
      for (const button of labelled) {
        const words = (button.attributes('aria-label') ?? '').split(/\s+/)
        expect(words).toEqual(expect.arrayContaining(button.text().split(/\s+/)))
      }
    },
  )

  it('keeps the English view names the e2e suite selects by', async () => {
    const wrapper = await render('en')

    const names = wrapper.findAll('button').map((button) => button.attributes('aria-label'))
    expect(names).toEqual(expect.arrayContaining(['Today', 'Month view', 'Week view', 'List view']))
  })

  it('shows an event time on the 24-hour clock', async () => {
    const wrapper = await render('de', 'dayGridWeek')

    expect(wrapper.text()).toContain('18:00')
    expect(wrapper.text()).not.toMatch(/\b6p\b/)
  })

  it.each(['dayGridMonth', 'dayGridWeek'])(
    'hooks a %s title, a night and a run alike, for the ellipsis at its cell edge (#7468, #7479)',
    async (initialView) => {
      const day = todayIso()
      const events = [
        ...tonight,
        { title: 'A Run', start: day, end: addDays(day, 3), allDay: true },
      ]
      const wrapper = mount(EventCalendar, {
        props: { events, initialView },
        attachTo: document.body,
      })
      await flushPromises()

      const titles = wrapper.findAll('.ej-grid-title').map((title) => title.text())
      expect(titles).toEqual(expect.arrayContaining(['A Night', 'A Run']))
    },
  )

  it.each([
    ['en', '+4 more on'],
    ['de', '+4 weitere am'],
  ] as const)('names the %s "+N more" link by its day (#4746)', async (locale, words) => {
    i18n.global.locale.value = locale
    const day = todayIso()
    const crowded = Array.from({ length: 8 }, (_, i) => ({
      title: `Night ${i}`,
      start: `${day}T${String(10 + i)}:00:00`,
    }))
    const wrapper = mount(EventCalendar, { props: { events: crowded }, attachTo: document.body })
    await flushPromises()

    const more = wrapper.findAll('[aria-label]').find((el) => el.text().startsWith('+'))!
    expect(more.attributes('aria-label')).toBe(`${words} ${formatLongDate(day, locale)}`)
    expect(more.attributes('aria-haspopup')).toBeUndefined()
  })

  it('opens the day\'s events list from "+N more", not a popover', async () => {
    const day = todayIso()
    const crowded = Array.from({ length: 8 }, (_, i) => ({
      title: `Night ${i}`,
      start: `${day}T${String(10 + i)}:00:00`,
    }))
    const wrapper = mount(EventCalendar, { props: { events: crowded }, attachTo: document.body })
    await flushPromises()

    await wrapper
      .findAll('[aria-label]')
      .find((el) => el.text().startsWith('+'))!
      .trigger('click')
    await flushPromises()

    expect(wrapper.emitted('dayClick')).toEqual([[day]])
    expect(document.querySelector('[role="dialog"]')).toBeNull()
  })

  it("opens the day's events list from its folded runs' row", async () => {
    const day = todayIso()
    const folded = {
      title: '13 more running for weeks',
      start: day,
      allDay: true,
      url: `/en/events?from=${day}&to=${day}`,
      className: 'ej-fold',
      extendedProps: { foldDay: day, multiDay: 2 },
    }
    const wrapper = mount(EventCalendar, {
      props: { events: [folded], initialView: 'listWeek' },
      attachTo: document.body,
    })
    await flushPromises()

    await wrapper.get('a.ej-fold').trigger('click')

    expect(wrapper.emitted('dayClick')).toEqual([[day]])
    expect(wrapper.emitted('eventClick')).toBeUndefined()
  })

  it('announces the new month, not the first one (#4747)', async () => {
    const wrapper = await render('en')
    const status = wrapper.get('[role="status"]')
    expect(status.text()).toBe('')

    wrapper.findComponent(FullCalendar).vm.getApi().next()
    await flushPromises()

    expect(status.text()).toBe(wrapper.findComponent(FullCalendar).vm.getApi().view.title)
    expect(status.text()).not.toBe('')
  })

  it('draws an estimated start apart from a stated one, and says why', async () => {
    const day = todayIso()
    const events = [
      { title: 'Stated', start: `${day}T19:00:00`, extendedProps: { slug: 'stated' } },
      {
        title: 'Guessed',
        start: `${day}T20:00:00`,
        extendedProps: { slug: 'guessed', estimated: true },
      },
    ]
    const wrapper = mount(EventCalendar, {
      props: { events, initialView: 'dayGridWeek' },
      attachTo: document.body,
    })
    await flushPromises()

    const marked = wrapper.findAll('.ej-estimated')
    expect(marked.map((time) => time.text())).toEqual(['20:00'])
    const guessed = wrapper.findAll('.ej-event').find((el) => el.text().includes('Guessed'))
    expect(guessed?.attributes('title')).toContain('Not announced, estimated from the event type')
    expect(guessed?.find('.sr-only').text()).toBe('Not announced, estimated from the event type')
  })

  it.each([
    ['en', 'Ongoing'],
    ['de', 'Läuft'],
  ] as const)('labels a %s list day of a run as ongoing, not all-day', async (locale, words) => {
    i18n.global.locale.value = locale
    const events = [
      {
        title: 'Run',
        start: addDays(todayIso(), -3),
        end: addDays(todayIso(), 4),
        extendedProps: { slug: 'run' },
      },
    ]
    const wrapper = mount(EventCalendar, {
      props: { events, initialView: 'listWeek' },
      attachTo: document.body,
    })
    await flushPromises()

    expect(wrapper.text()).toContain(words)
    expect(wrapper.text()).not.toMatch(/all-day|ganztägig/i)
  })

  it('uses the 24-hour clock on an English page too', async () => {
    const wrapper = await render('en', 'dayGridWeek')

    expect(wrapper.findAll('button').map((button) => button.text())).toContain('Today')
    expect(wrapper.text()).toContain('18:00')
  })

  /** A Monday, so a run over several days stays inside the list week. */
  const monday = '2030-01-07'

  /** The list rows' time lines of the week of {@link monday}; no venue or type, so nothing is appended. */
  async function listTimes(locale: 'en' | 'de', events: object[]) {
    i18n.global.locale.value = locale
    const wrapper = mount(EventCalendar, {
      props: { events, initialView: 'listWeek', initialDate: monday },
      attachTo: document.body,
    })
    await flushPromises()
    return wrapper.findAll('.ej-list-time').map((time) => time.text())
  }

  it.each(['en', 'de'] as const)(
    'writes a %s list range as EventRow does, without "Uhr" (#7470)',
    async (locale) => {
      const day = monday
      const times = await listTimes(locale, [
        { title: 'Ranged', start: `${day}T15:00:00`, end: `${day}T17:20:00` },
        { title: 'Open', start: `${day}T16:00:00` },
        {
          title: 'Guessed',
          start: `${day}T19:00:00`,
          end: `${day}T22:00:00`,
          extendedProps: { estimated: true },
        },
      ])

      expect(times).toEqual(['15:00 – 17:20', '16:00', '19:00 – 22:00'])
      expect(times.join(' ')).not.toMatch(/Uhr/)
    },
  )

  it('writes a night over midnight as its start and its end the next morning', async () => {
    const day = monday
    const times = await listTimes('de', [
      { title: 'Night', start: `${day}T23:00:00`, end: `${addDays(day, 1)}T06:00:00` },
    ])

    expect(times).toEqual(['23:00 – 06:00'])
  })

  it('writes each day of a timed run over several days without "Uhr"', async () => {
    const day = monday
    const times = await listTimes('de', [
      { title: 'Weekender', start: `${day}T22:00:00`, end: `${addDays(day, 2)}T10:00:00` },
    ])

    // FullCalendar cuts the run at midnight, as it did before #7470; only the "Uhr" goes.
    expect(times).toEqual(['22:00 – 00:00', 'Läuft', '00:00 – 10:00'])
  })
})

/** A `matchMedia` whose one query starts at `matches` and can be flipped, as a resize would. */
function stubNarrow(matches: boolean) {
  const listeners: ((event: { matches: boolean }) => void)[] = []
  vi.stubGlobal(
    'matchMedia',
    vi.fn(() => ({
      matches,
      addEventListener: (_: string, listener: (event: { matches: boolean }) => void) =>
        listeners.push(listener),
      removeEventListener: () => {},
    })),
  )
  return (next: boolean) => listeners.forEach((listener) => listener({ matches: next }))
}

function viewType(wrapper: VueWrapper) {
  return wrapper.findComponent(FullCalendar).vm.getApi().view.type
}

async function openWeek(wrapper: VueWrapper) {
  const week = wrapper.findAll('[role="tab"]').find((tab) => tab.text() === 'Week')
  await week!.trigger('click')
  await flushPromises()
}

/** The week shows fifteen events a day as a grid from `md` up, and every event as a day list below it (#2693). */
describe('EventCalendar week view', () => {
  afterEach(() => {
    document.body.innerHTML = ''
    vi.unstubAllGlobals()
  })

  it("places a day's own events before the runs that span it (#4655)", async () => {
    const wrapper = await render('en')

    expect(wrapper.findComponent(FullCalendar).props('options')!.eventOrder).toBe(
      'multiDay,start,title',
    )
  })

  it('folds a week column after fifteen events, and a month cell after four, without a time', async () => {
    const wrapper = await render('en')

    const views = wrapper.findComponent(FullCalendar).props('options')!.views!
    expect(views.dayGridWeek!.dayMaxEvents).toBe(15)
    expect(views.dayGridMonth).toMatchObject({ dayMaxEvents: 4, displayEventTime: false })
  })

  it('opens the week grid from the Week button on a wide screen', async () => {
    stubNarrow(false)
    const wrapper = await render('en')

    await openWeek(wrapper)

    expect(viewType(wrapper)).toBe('dayGridWeek')
  })

  it('opens the week as a day list from the Week button below md', async () => {
    stubNarrow(true)
    const wrapper = await render('en')

    await openWeek(wrapper)

    expect(viewType(wrapper)).toBe('listWeekNarrow')
    // List would open the same day list a second time.
    expect(wrapper.findAll('[role="tab"]').map((tab) => tab.text())).toEqual(['Month', 'Week'])
  })

  it('opens on the month from md up', async () => {
    stubNarrow(false)
    const wrapper = await render('en')

    expect(viewType(wrapper)).toBe('dayGridMonth')
  })

  it('opens on the week list below md, with the month a tab away (#4657)', async () => {
    stubNarrow(true)
    const wrapper = await render('en')

    expect(viewType(wrapper)).toBe('listWeekNarrow')
    expect(wrapper.findAll('[role="tab"]').map((tab) => tab.text())).toContain('Month')
  })

  it('swaps an open week between grid and list when the width crosses md', async () => {
    const setNarrow = stubNarrow(false)
    const wrapper = await render('en')
    await openWeek(wrapper)

    setNarrow(true)
    await flushPromises()
    expect(viewType(wrapper)).toBe('listWeekNarrow')

    setNarrow(false)
    await flushPromises()
    expect(viewType(wrapper)).toBe('dayGridWeek')
  })

  it('moves an open list onto the Week button below md, where List is not offered', async () => {
    const setNarrow = stubNarrow(false)
    const wrapper = mount(EventCalendar, {
      props: { events: [], initialView: 'listWeek' },
      attachTo: document.body,
    })
    await flushPromises()

    setNarrow(true)
    await flushPromises()

    expect(viewType(wrapper)).toBe('listWeekNarrow')
  })
})

/** Back from an event reopens the view and the date the visitor left (useCalendarReturn). */
describe('EventCalendar return', () => {
  afterEach(() => {
    document.body.innerHTML = ''
    vi.unstubAllGlobals()
  })

  const monday = (iso: string) => {
    const date = new Date(`${iso}T12:00:00`)
    date.setDate(date.getDate() - ((date.getDay() + 6) % 7))
    return date.toISOString().slice(0, 10)
  }

  it('opens on the view and the date it is given, and reports both', async () => {
    stubNarrow(false)
    const date = monday(addDays(todayIso(), 21))
    const wrapper = mount(EventCalendar, {
      props: { events: [], initialView: 'listWeek', initialDate: date },
      attachTo: document.body,
    })
    await flushPromises()

    expect(viewType(wrapper)).toBe('listWeek')
    const reported = wrapper.emitted('datesSet')!
    expect(reported[reported.length - 1]![0]).toMatchObject({ view: 'listWeek', date })
  })

  it('keeps a returning visitor on the month below md', async () => {
    stubNarrow(true)
    const wrapper = mount(EventCalendar, {
      props: { events: [], initialView: 'dayGridMonth' },
      attachTo: document.body,
    })
    await flushPromises()

    expect(viewType(wrapper)).toBe('dayGridMonth')
  })

  it('reopens a week left on a wide screen as the day list below md', async () => {
    stubNarrow(true)
    const wrapper = mount(EventCalendar, {
      props: { events: [], initialView: 'dayGridWeek' },
      attachTo: document.body,
    })
    await flushPromises()

    expect(viewType(wrapper)).toBe('listWeekNarrow')
  })
})
