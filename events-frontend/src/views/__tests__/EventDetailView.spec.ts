import { afterEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import { defineComponent, h } from 'vue'
import type { EventDetail, EventSummary } from '@/api/types'
import { i18n } from '@/i18n'
import {
  artistSummary,
  eventDetail,
  eventSummary,
  lineupEntry,
  venueSummary,
} from '@/test/fixtures'

const { getMock } = vi.hoisted(() => ({ getMock: vi.fn<(path: string) => Promise<unknown>>() }))

vi.mock('@/api/client', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@/api/client')>()),
  api: { GET: getMock },
  unwrap: (promise: Promise<unknown>) => promise,
}))

const { default: EventDetailView } = await import('@/views/EventDetailView.vue')
const { default: EventShareActions } = await import('@/components/EventShareActions.vue')
const { default: ActionStatusLine } = await import('@/components/ActionStatusLine.vue')

const Page = defineComponent({ render: () => h('p') })

const TAG = 'utm_source=event-junkie.de&utm_medium=referral'

const night = eventDetail({
  slug: 'a-night',
  title: 'A Night',
  eventDate: '2099-06-12',
  ticketUrl: 'https://tickets.example/a-night',
  sourceUrl: 'https://katerblau.de/programm?id=7',
  lineup: [
    lineupEntry({
      artist: artistSummary({
        slug: 'mock-artist',
        name: 'Mock Artist',
        bandcampUrl: 'https://mock-artist.bandcamp.com/',
      }),
      role: 'HEADLINER',
    }),
  ],
})

let wrapper: VueWrapper | undefined

afterEach(() => {
  i18n.global.locale.value = 'en'
  vi.useRealTimers()
  wrapper?.unmount()
  wrapper = undefined
  window.history.replaceState(null, '')
  getMock.mockReset()
})

async function mountEvent(
  event: EventDetail,
  locale: 'en' | 'de' = 'en',
  related: EventSummary[] = [],
  attachTo?: HTMLElement,
) {
  getMock.mockImplementation((path: string) =>
    Promise.resolve(
      path === '/api/events/{slug}' ? event : path.endsWith('/related') ? related : [],
    ),
  )
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/:locale(en|de)/events/:slug', component: EventDetailView },
      { path: '/:locale(en|de)/:rest(.*)', component: Page },
    ],
  })
  i18n.global.locale.value = locale
  await router.push(`/${locale}/events/${event.slug}`)
  wrapper = mount(EventDetailView, { attachTo, global: { plugins: [router] } })
  await flushPromises()
  return wrapper
}

describe('the action row status line (#6875)', () => {
  const THANKS = 'Thanks! We check reports within a few days.'

  function line(view: VueWrapper) {
    return view.getComponent(ActionStatusLine).get('[role="status"]')
  }

  async function withThanks() {
    const view = await mountEvent(night, 'en', [], document.body)
    view.findComponent(EventShareActions).vm.$emit('update:status', THANKS)
    await flushPromises()
    expect(line(view).text()).toBe(THANKS)
    return view
  }

  it('is cleared when the page moves to another event', async () => {
    const view = await withThanks()

    await view.vm.$router.push('/en/events/another-night')
    await flushPromises()

    expect(line(view).text()).toBe('')
  })

  it('is cleared by its close button, which then goes and hands focus back to Share', async () => {
    const view = await withThanks()

    const close = view.get('[data-testid="action-status-close"]')
    expect(close.attributes('aria-label')).toBe('Close')
    await close.trigger('click')

    expect(line(view).text()).toBe('')
    expect(view.find('[data-testid="action-status-close"]').exists()).toBe(false)
    expect(document.activeElement).toBe(view.get('button[aria-haspopup="menu"]').element)
  })
})

/** The link whose text a screen reader reads: "Buy tickets" also shows a short label that is aria-hidden. */
function hrefOf(view: VueWrapper, text: string): string | undefined {
  return view
    .findAll('a')
    .find((link) => {
      const read = [...link.element.childNodes].filter(
        (node) => !(node instanceof Element && node.getAttribute('aria-hidden') === 'true'),
      )
      return (
        read
          .map((node) => node.textContent)
          .join('')
          .trim() === text
      )
    })
    ?.attributes('href')
}

describe('EventDetailView', () => {
  it('links the festival to its events in both locales, and shows nothing without one (#3273)', async () => {
    const festival = { slug: 'fete-de-la-musique-2027', name: 'Fête de la Musique 2027' }
    const plain = await mountEvent(night)
    expect(plain.find('[data-testid="festival-link"]').exists()).toBe(false)
    plain.unmount()

    const en = await mountEvent({ ...night, festival })
    const link = en.get('[data-testid="festival-link"]')
    expect(link.text()).toBe('Fête de la Musique 2027')
    expect(link.attributes('href')).toBe('/en/events?festival=fete-de-la-musique-2027')
    expect(link.attributes('aria-label')).toBe('All events of Fête de la Musique 2027')
    en.unmount()

    const de = await mountEvent({ ...night, festival }, 'de')
    expect(de.get('[data-testid="festival-link"]').attributes('href')).toBe(
      '/de/events?festival=fete-de-la-musique-2027',
    )
  })

  it('puts our pick on the poster corner of a featured night only, in both locales (#3065)', async () => {
    const poster = { ...night, imageUrl: 'https://img.example/a.jpg' }
    const plain = await mountEvent(poster)
    expect(plain.find('[data-testid="pick-badge"]').exists()).toBe(false)
    plain.unmount()

    const en = await mountEvent({ ...poster, featured: true })
    const pill = en.get('[data-testid="pick-badge"]')
    expect(pill.text()).toBe('Our pick')
    expect(pill.classes()).toEqual(expect.arrayContaining(['absolute', 'top-3', 'left-3']))
    // A sibling of the image, inside the poster's box, not inside the picture.
    expect(pill.element.parentElement?.querySelector('img')).not.toBeNull()
    expect(pill.element.closest('picture')).toBeNull()
    en.unmount()

    const de = await mountEvent({ ...poster, featured: true }, 'de')
    expect(de.get('[data-testid="pick-badge"]').text()).toBe('Unser Tipp')
  })

  it('puts our pick in the header of a featured night with no poster (#3065)', async () => {
    const view = await mountEvent({ ...night, featured: true })
    const pill = view.get('[data-testid="pick-badge"]')

    expect(pill.element.closest('header')).not.toBeNull()
    expect(pill.classes()).not.toContain('absolute')
    expect(view.findAll('[data-testid="pick-badge"]')).toHaveLength(1)
  })

  it('keeps our pick on a cancelled featured night (#3065)', async () => {
    const view = await mountEvent({ ...night, featured: true, status: 'CANCELLED' })

    expect(view.find('[data-testid="pick-badge"]').exists()).toBe(true)
  })

  it('tags the ticket and source links as referrals from this site (#2770)', async () => {
    const view = await mountEvent(night)

    expect(hrefOf(view, 'Buy tickets')).toBe(`https://tickets.example/a-night?${TAG}`)
    expect(hrefOf(view, 'Event page')).toBe(`https://katerblau.de/programm?id=7&${TAG}`)
  })

  it('offers no tickets for a cancelled night, but keeps the source page for refunds (#2916)', async () => {
    const view = await mountEvent({ ...night, status: 'CANCELLED' })

    expect(hrefOf(view, 'Buy tickets')).toBeUndefined()
    expect(hrefOf(view, 'Event page')).toBeDefined()
  })

  it('strikes the date of a postponed night in the hero, drops its time, and names the new date in the pill (#3093)', async () => {
    const view = await mountEvent({
      ...night,
      status: 'POSTPONED',
      startTime: '20:00:00',
      postponedTo: { slug: '2100-05-08-a-night', eventDate: '2100-05-08' },
    })
    const hero = view.find('h1').element.parentElement!.textContent ?? ''

    expect(view.find('del').text()).toBe('Fri, 12 Jun 2099')
    expect(hero).toContain('Postponed to Sat, 8 May 2100')
    expect(hero).not.toContain('20:00')
  })

  it('names the house and the new date of a show that moved both in the pill (#3613)', async () => {
    const view = await mountEvent({
      ...night,
      status: 'RELOCATED',
      relocatedTo: 'Hole 44',
      relocatedOn: '2100-04-13',
    })
    const hero = view.find('h1').element.parentElement!.textContent ?? ''

    expect(hero).toContain('Moved to Hole 44, 13 April 2100')
  })

  const relocated = eventDetail({
    ...night,
    status: 'RELOCATED',
    relocatedTo: 'huxleys',
    venue: venueSummary({
      slug: 'columbiahalle',
      name: 'Columbiahalle',
      address: 'Columbiadamm 13-21',
      city: 'Berlin',
      latitude: 52.4839,
      longitude: 13.3911,
    }),
  })
  const huxleys = {
    venueName: 'Huxleys Neue Welt',
    venueSlug: 'huxleys-neue-welt',
    eventSlug: '2099-06-12-huxleys-neue-welt-a-night',
    address: 'Hasenheide 107-113',
    city: 'Berlin',
    latitude: 52.4862,
    longitude: 13.4206,
  }

  it('names the house by its own name and links its night under the venue', async () => {
    const view = await mountEvent({ ...relocated, movedTo: huxleys })
    const hero = view.find('h1').element.parentElement!.textContent ?? ''
    const movedTo = view.find('[data-testid="moved-to"]')

    expect(hero).toContain('Moved to Huxleys Neue Welt')
    expect(movedTo.text()).toBe('Moved to: Huxleys Neue Welt')
    expect(movedTo.find('a').attributes('href')).toBe(
      '/en/events/2099-06-12-huxleys-neue-welt-a-night',
    )
  })

  it('shows the new house and its address first, the old one muted below, and routes to the new one', async () => {
    const view = await mountEvent({ ...relocated, movedTo: huxleys })
    const text = view.text()
    const movedFrom = view.find('[data-testid="moved-from"]')

    expect(text).toContain('Hasenheide 107-113, Berlin')
    expect(text).not.toContain('Columbiadamm')
    expect(text.indexOf('Huxleys Neue Welt')).toBeLessThan(text.indexOf('Originally:'))
    expect(movedFrom.text()).toBe('Originally: Columbiahalle')
    expect(movedFrom.classes()).toContain('text-muted-foreground')
    expect(movedFrom.find('a').attributes('href')).toBe('/en/venues/columbiahalle')
    expect(view.find('[data-testid="venue-directions-link"]').attributes('href')).toContain(
      '52.4862,13.4206',
    )
  })

  const stops = [{ name: 'U Rathaus Neukölln', lines: ['U7'], walkingMetres: 300 }]

  it("lists the venue's nearest stations beside the route link", async () => {
    const view = await mountEvent({
      ...night,
      venue: venueSummary({ slug: 'huxleys', name: 'Huxleys Neue Welt' }),
      nearbyStops: stops,
    })

    expect(view.get('[data-testid="nearby-stops"]').text()).toBe(
      'U Rathaus Neukölln · U7 · 300 m on foot',
    )
  })

  it("lists no stations for a relocated night, because they are the old address's", async () => {
    const view = await mountEvent({ ...relocated, movedTo: huxleys, nearbyStops: stops })

    expect(view.find('[data-testid="nearby-stops"]').exists()).toBe(false)
  })

  it('says it in German too', async () => {
    const view = await mountEvent({ ...relocated, movedTo: huxleys }, 'de')

    expect(view.find('[data-testid="moved-to"]').text()).toBe('Verlegt nach: Huxleys Neue Welt')
    expect(view.find('[data-testid="moved-from"]').text()).toBe('Ursprünglich: Columbiahalle')
  })

  it("links the house's page when the house does not list the night", async () => {
    const view = await mountEvent({
      ...relocated,
      relocatedTo: 'Hole',
      movedTo: { venueName: 'Hole44', venueSlug: 'hole-44', eventSlug: null },
    })

    expect(view.find('[data-testid="moved-to"] a').attributes('href')).toBe('/en/venues/hole-44')
  })

  it('names a house we do not list as text, keeps the old address and offers no route', async () => {
    const view = await mountEvent({ ...relocated, relocatedTo: 'rbb Sendesaal' })
    const hero = view.find('h1').element.parentElement!.textContent ?? ''
    const movedTo = view.find('[data-testid="moved-to"]')

    expect(hero).toContain('Moved to rbb Sendesaal')
    expect(movedTo.text()).toBe('Moved to: rbb Sendesaal')
    expect(movedTo.find('a').exists()).toBe(false)
    expect(view.text()).toContain('Columbiadamm 13-21, Berlin')
    expect(view.find('[data-testid="venue-directions-link"]').exists()).toBe(false)
  })

  it('says the new house is not announced, and offers no route, when the note names none', async () => {
    const view = await mountEvent({ ...relocated, relocatedTo: null })

    expect(view.find('[data-testid="moved-unannounced"]').text()).toBe(
      'Moved. The new venue is not announced yet.',
    )
    expect(view.find('[data-testid="moved-to"]').exists()).toBe(false)
    expect(view.text()).toContain('Columbiahalle')
    expect(view.find('[data-testid="venue-directions-link"]').exists()).toBe(false)
  })

  it('routes a scheduled night to its own venue', async () => {
    const view = await mountEvent({ ...relocated, status: 'SCHEDULED', relocatedTo: null })

    expect(view.find('[data-testid="venue-directions-link"]').attributes('href')).toContain(
      '52.4839,13.3911',
    )
    expect(view.find('[data-testid="moved-unannounced"]').exists()).toBe(false)
  })

  it('strikes the date of a cancelled night in the hero and drops its time', async () => {
    const view = await mountEvent({ ...night, status: 'CANCELLED', startTime: '20:00:00' })
    const hero = view.find('h1').element.parentElement!.textContent ?? ''

    expect(view.find('del').text()).toBe('Fri, 12 Jun 2099')
    expect(hero).toContain('Cancelled')
    expect(hero).not.toContain('20:00')
  })

  // A postponed show's tickets usually stay valid for the new date.
  for (const status of ['SCHEDULED', 'POSTPONED'] as const) {
    it(`offers tickets for a ${status} night`, async () => {
      const view = await mountEvent({ ...night, status })

      expect(hrefOf(view, 'Buy tickets')).toBeDefined()
    })
  }

  const priced = eventDetail({ ...night, pricePresale: 18, priceCurrency: 'EUR' })

  it('shows no price block for a cancelled night (#2916)', async () => {
    const view = await mountEvent({ ...priced, status: 'CANCELLED' })

    expect(view.text()).not.toContain('Presale')
  })

  for (const status of ['SCHEDULED', 'POSTPONED'] as const) {
    it(`shows the price block for a ${status} night`, async () => {
      const view = await mountEvent({ ...priced, status })

      expect(view.text()).toContain('Presale')
    })
  }

  it('says the price is not announced when nothing is known (#2963)', async () => {
    const view = await mountEvent(night)

    expect(view.text()).toContain('Price not announced')
  })

  it('says free entry in the tickets block for a free night', async () => {
    const view = await mountEvent({ ...night, free: true })

    expect(view.text()).toContain('Free entry')
    expect(view.text()).not.toContain('Price not announced')
  })

  it('shows a price note alone without claiming the price is unknown', async () => {
    const view = await mountEvent({ ...night, priceNote: 'Pay what you can' })

    expect(view.text()).toContain('Pay what you can')
    expect(view.text()).not.toContain('Price not announced')
  })

  it('puts the ticket and share actions in the header, above the poster (#5290)', async () => {
    const view = await mountEvent({ ...night, imageUrl: 'https://img.example/a.jpg' })

    const header = view.get('article > header')
    expect(header.find('a[href^="https://tickets.example"]').exists()).toBe(true)
    expect(header.text()).toContain('Share')
    expect(view.findAll('a[href^="https://tickets.example"]')).toHaveLength(1)
    const html = view.html()
    expect(html.indexOf('tickets.example')).toBeLessThan(html.indexOf('img.example'))
  })

  it('orders poster, description, lineup, then facts', async () => {
    const view = await mountEvent({
      ...night,
      imageUrl: 'https://img.example/a.jpg',
      description: 'A long night of records.',
    })

    const html = view.html()
    // The facts' "Tickets" label; the header's phone label "Tickets" comes before it.
    const order = ['img.example', 'A long night of records.', 'Mock Artist', 'uppercase">Tickets']
    const positions = order.map((text) => html.indexOf(text))
    expect(positions.every((at) => at >= 0)).toBe(true)
    expect(positions).toEqual([...positions].sort((a, b) => a - b))
  })

  it('folds a lineup over ten acts to the first eight until the visitor asks for all', async () => {
    const lineup = Array.from({ length: 11 }, (_, index) =>
      lineupEntry({
        artist: artistSummary({ name: `Act ${index + 1}` }),
        role: 'DJ' as const,
      }),
    )
    const view = await mountEvent({ ...night, lineup })

    expect(view.text()).toContain('Act 8')
    expect(view.text()).not.toContain('Act 9')
    await view.get('[data-testid="lineup-show-all"]').trigger('click')
    expect(view.text()).toContain('Act 11')
    expect(view.find('[data-testid="lineup-show-all"]').exists()).toBe(false)
  })

  it('folds a running order evenly across its floors', async () => {
    const lineup = Array.from({ length: 11 }, (_, index) =>
      lineupEntry({
        artist: artistSummary({ name: `Act ${index + 1}` }),
        role: 'DJ' as const,
        stage: index < 6 ? 'Main' : 'Garden',
        setStart: `2099-06-12T${String(12 + index).padStart(2, '0')}:00:00+02:00`,
      }),
    )
    const view = await mountEvent({ ...night, lineup })

    const acts = () => view.text().match(/Act \d+/g)
    expect(view.text()).toContain('Garden')
    expect(acts()).toEqual([1, 2, 3, 4, 7, 8, 9, 10].map((n) => `Act ${n}`))
    await view.get('[data-testid="lineup-show-all"]').trigger('click')
    expect(acts()).toHaveLength(11)
  })

  it('starts a folded floor at the set playing now, with its weekday', async () => {
    vi.useFakeTimers({ toFake: ['Date'] })
    vi.setSystemTime(new Date('2027-01-02T03:00:00+01:00'))
    const start = Date.parse('2027-01-01T00:00:00Z')
    const lineup = Array.from({ length: 12 }, (_, index) =>
      lineupEntry({
        artist: artistSummary({ name: `Act ${index + 1}` }),
        role: 'DJ' as const,
        stage: 'Main',
        setStart: new Date(start + (index * 4 + 1) * 3_600_000)
          .toISOString()
          .replace('.000Z', '+01:00'),
      }),
    )
    const view = await mountEvent({
      ...night,
      eventDate: '2027-01-01',
      endDate: '2027-01-03',
      startTime: '01:00',
      lineup,
    })

    const rows = view.findAll('li').filter((li) => /Act \d/.test(li.text()))
    expect(rows).toHaveLength(8)
    // Act 7 plays now; with six sets left from it, the fold fills up from before.
    expect(rows[0]!.text()).toMatch(/^Fri 17:00.*Act 5/)
    expect(rows[2]!.text()).toMatch(/Sat 01:00.*Act 7/)
  })

  // #7952 — the floors side by side, on a night with set times on two of them.
  describe('the timetable', () => {
    const set = (name: string, stage: string, time?: string) =>
      lineupEntry({
        artist: artistSummary({ name, slug: name.toLowerCase() }),
        role: 'DJ',
        stage,
        setStart: time && `2099-06-12T${time}:00+02:00`,
      })
    const button = (view: VueWrapper, name: string) =>
      view.findAll('button').find((candidate) => candidate.text() === name)

    it('shows every set by floor once chosen, and the list again', async () => {
      const lineup = Array.from({ length: 12 }, (_, index) =>
        set(`Act ${index + 1}`, index % 2 ? 'Bar' : 'Main', `${10 + index}:00`),
      )
      const view = await mountEvent({ ...night, lineup: [...lineup, set('Guest', 'Bar')] })
      expect(view.find('[data-testid="timetable"]').exists()).toBe(false)

      await button(view, 'Timetable')!.trigger('click')
      expect(button(view, 'Timetable')!.attributes('aria-pressed')).toBe('true')
      const floors = view.findAll('[data-testid="timetable-floor"]')
      expect(floors.map((floor) => floor.get('h3').text())).toEqual(['Main', 'Bar'])
      expect(floors.map((floor) => floor.findAll('li').length)).toEqual([6, 7])
      expect(floors[1]!.findAll('li')[6]!.text()).toBe('Guest')
      expect(view.find('[data-testid="lineup-show-all"]').exists()).toBe(false)

      await button(view, 'List')!.trigger('click')
      expect(view.find('[data-testid="timetable"]').exists()).toBe(false)
    })

    it('picks the floor a phone shows', async () => {
      const view = await mountEvent({
        ...night,
        lineup: [set('A', 'Main', '20:00'), set('B', 'Bar', '20:00')],
      })
      await button(view, 'Timetable')!.trigger('click')
      const hidden = () =>
        view
          .findAll('[data-testid="timetable-floor"]')
          .map((floor) => floor.classes('max-md:hidden'))

      expect(hidden()).toEqual([false, true])
      await button(view, 'Bar')!.trigger('click')
      expect(hidden()).toEqual([true, false])
    })

    it('names the set playing now, and no other', async () => {
      vi.useFakeTimers({ toFake: ['Date'] })
      vi.setSystemTime(new Date('2099-06-12T21:30:00+02:00'))
      const view = await mountEvent({
        ...night,
        startTime: '20:00',
        lineup: [set('A', 'Main', '20:00'), set('B', 'Main', '21:00'), set('C', 'Bar', '22:00')],
      })
      await button(view, 'Timetable')!.trigger('click')

      const rows = view.get('[data-testid="timetable"]').findAll('li')
      expect(rows.map((row) => row.text().startsWith('Now ·'))).toEqual([false, true, false])
      expect(rows[1]!.classes()).toContain('border-l-primary')
    })

    it('is not offered with set times on one floor', async () => {
      const view = await mountEvent({
        ...night,
        lineup: [set('A', 'Main', '20:00'), set('B', 'Bar')],
      })
      expect(button(view, 'Timetable')).toBeUndefined()
    })
  })

  describe('the set playing now', () => {
    const tonight = eventDetail({
      ...night,
      eventDate: '2026-10-09',
      startTime: '20:00',
      lineup: [
        lineupEntry({
          artist: artistSummary({ name: 'Opener' }),
          role: 'DJ',
          setStart: '2026-10-09T20:00:00+02:00',
        }),
        lineupEntry({
          artist: artistSummary({ name: 'Peak' }),
          role: 'DJ',
          setStart: '2026-10-09T21:00:00+02:00',
        }),
        lineupEntry({
          artist: artistSummary({ name: 'Closer' }),
          role: 'DJ',
          setStart: '2026-10-09T22:00:00+02:00',
        }),
      ],
    })

    function row(view: VueWrapper, name: string) {
      return view.findAll('li').find((li) => li.text().includes(name))!
    }

    it('dots the set playing now, greys the ones over, and moves on with the clock', async () => {
      vi.useFakeTimers({ toFake: ['Date', 'setInterval', 'clearInterval'] })
      vi.setSystemTime(new Date('2026-10-09T21:30:00+02:00'))
      const view = await mountEvent(tonight)

      expect(row(view, 'Peak').text()).toContain('Playing now')
      expect(row(view, 'Opener').classes()).toContain('text-muted-foreground')
      expect(row(view, 'Closer').text()).not.toContain('Playing now')

      vi.advanceTimersByTime(60 * 60_000)
      await flushPromises()
      expect(row(view, 'Peak').text()).not.toContain('Playing now')
      expect(row(view, 'Closer').text()).toContain('Playing now')
    })

    it('starts to mark the sets on a page opened before the night', async () => {
      vi.useFakeTimers({ toFake: ['Date', 'setInterval', 'clearInterval'] })
      vi.setSystemTime(new Date('2026-10-09T19:30:00+02:00'))
      const view = await mountEvent(tonight)
      expect(view.text()).not.toContain('Playing now')

      vi.advanceTimersByTime(40 * 60_000)
      await flushPromises()
      expect(row(view, 'Opener').text()).toContain('Playing now')
    })

    it('keeps the last set live until the night ends', async () => {
      vi.useFakeTimers({ toFake: ['Date'] })
      vi.setSystemTime(new Date('2026-10-09T23:30:00+02:00'))
      const view = await mountEvent(tonight)

      expect(row(view, 'Closer').text()).toContain('Playing now')
    })

    it('reads published set times past the assumed end of a day party', async () => {
      vi.useFakeTimers({ toFake: ['Date'] })
      vi.setSystemTime(new Date('2026-10-09T21:30:00+02:00'))
      const view = await mountEvent({ ...tonight, startTime: '14:00', eventType: 'PARTY' })

      expect(row(view, 'Peak').text()).toContain('Playing now')
    })

    it('marks nothing on a cancelled night', async () => {
      vi.useFakeTimers({ toFake: ['Date'] })
      vi.setSystemTime(new Date('2026-10-09T21:30:00+02:00'))
      const view = await mountEvent({ ...tonight, status: 'CANCELLED' })

      expect(view.text()).not.toContain('Playing now')
      expect(row(view, 'Opener').classes()).not.toContain('text-muted-foreground')
    })
  })

  // #5975 — a co-bill's "Headliner" says nothing; the DJ beside it keeps its label (event 16917).
  it('drops the Headliner label of a co-bill and keeps the DJ label beside it', async () => {
    const view = await mountEvent({
      ...night,
      lineup: [
        lineupEntry({
          artist: artistSummary({ name: 'Hotaru' }),
          role: 'HEADLINER',
          billingOrder: 0,
        }),
        lineupEntry({
          artist: artistSummary({ name: 'Mirco Magnani' }),
          role: 'HEADLINER',
          billingOrder: 1,
        }),
        lineupEntry({
          artist: artistSummary({ name: 'Jurassique Parque' }),
          role: 'DJ',
          billingOrder: 2,
        }),
      ],
    })

    const rows = view.findAll('li').filter((li) => /Hotaru|Magnani|Jurassique/.test(li.text()))
    expect(rows.map((li) => li.text().includes('Headliner'))).toEqual([false, false, false])
    expect(rows[2]!.text()).toContain('DJ')
  })

  it('keeps the Headliner label of a single headliner above its support', async () => {
    const view = await mountEvent({
      ...night,
      lineup: [
        lineupEntry({
          artist: artistSummary({ name: 'Main Act' }),
          role: 'HEADLINER',
          billingOrder: 0,
        }),
        lineupEntry({
          artist: artistSummary({ name: 'Opener Band' }),
          role: 'SUPPORT',
          billingOrder: 1,
        }),
      ],
    })

    const rows = view.findAll('li').filter((li) => /Main Act|Opener Band/.test(li.text()))
    expect(rows[0]!.text()).toContain('Headliner')
    expect(rows[1]!.text()).toContain('Support')
    // Every act prints at one size, the headliner included.
    expect(rows.map((li) => li.find('span').classes('text-card-title'))).toEqual([true, true])
  })

  // #5745 — a b2b slot is one row, each DJ with its own link.
  it('prints the DJs of a b2b slot on one row in the plain lineup', async () => {
    const view = await mountEvent({
      ...night,
      lineup: [
        lineupEntry({ artist: artistSummary({ name: 'Mira', slug: 'mira' }), role: 'DJ', slot: 1 }),
        lineupEntry({
          artist: artistSummary({ name: 'Mora Mora', slug: 'mora-mora' }),
          role: 'DJ',
          slot: 1,
        }),
        lineupEntry({ artist: artistSummary({ name: 'Solo' }), role: 'DJ' }),
      ],
    })

    const rows = view.findAll('li').filter((li) => /Mira|Solo/.test(li.text()))
    expect(rows).toHaveLength(2)
    expect(rows[0]!.text()).toContain('Mira b2b Mora Mora')
    expect(rows[1]!.text()).not.toContain('b2b')
    expect(rows[0]!.findAll('a').map((a) => a.attributes('href'))).toEqual([
      '/en/artists/mira',
      '/en/artists/mora-mora',
    ])
  })

  it('names each DJ of a b2b slot before its own listen links', async () => {
    const view = await mountEvent({
      ...night,
      lineup: [
        lineupEntry({
          artist: artistSummary({ name: 'Mira', soundcloudUrl: 'https://example.de/mira' }),
          role: 'DJ',
          slot: 1,
        }),
        lineupEntry({
          artist: artistSummary({ name: 'Mora Mora', bandcampUrl: 'https://example.de/mora' }),
          role: 'DJ',
          slot: 1,
        }),
      ],
    })

    const row = view.findAll('li').find((li) => li.text().includes('Mira'))!
    const links = row.findAll('a[target="_blank"]')
    expect(links.map((a) => a.attributes('href'))).toEqual([
      'https://example.de/mira',
      'https://example.de/mora',
    ])
    expect(row.text()).toContain('MiraSoundCloud')
    expect(row.text()).toContain('Mora MoraBandcamp')
  })

  it('prints a b2b slot as one set of the running order', async () => {
    const view = await mountEvent({
      ...night,
      lineup: [
        lineupEntry({
          artist: artistSummary({ name: 'Mira' }),
          role: 'DJ',
          slot: 1,
          setStart: '2099-06-12T23:00:00+02:00',
        }),
        lineupEntry({
          artist: artistSummary({ name: 'Mora Mora' }),
          role: 'DJ',
          slot: 1,
          setStart: '2099-06-12T23:00:00+02:00',
        }),
        lineupEntry({
          artist: artistSummary({ name: 'Closer' }),
          role: 'DJ',
          setStart: '2099-06-13T02:00:00+02:00',
        }),
      ],
    })

    const rows = view.findAll('li').filter((li) => /Mira|Closer/.test(li.text()))
    expect(rows).toHaveLength(2)
    expect(rows[0]!.text()).toContain('23:00Mira b2b Mora Mora')
    expect(rows[1]!.text()).toContain('02:00Closer')
  })

  // #5751 — a featured guest shares its act's row, each with its own link, and the row takes no role label of its own.
  it('prints an act and its featured guests on one row in the plain lineup', async () => {
    const view = await mountEvent({
      ...night,
      eventType: 'CONCERT',
      lineup: [
        lineupEntry({ artist: artistSummary({ name: 'Anna' }), slot: 1, slotJoin: 'FEAT' }),
        lineupEntry({
          artist: artistSummary({ name: 'Berta' }),
          role: 'GUEST',
          slot: 1,
          slotJoin: 'FEAT',
        }),
        lineupEntry({
          artist: artistSummary({ name: 'Cleo' }),
          role: 'GUEST',
          slot: 1,
          slotJoin: 'FEAT',
        }),
      ],
    })

    const rows = view.findAll('li').filter((li) => li.text().includes('Anna'))
    expect(rows).toHaveLength(1)
    expect(rows[0]!.text()).toContain('Anna feat. Berta & Cleo')
    expect(rows[0]!.text()).not.toContain('Headliner')
    expect(rows[0]!.findAll('a').map((a) => a.attributes('href'))).toEqual([
      '/en/artists/anna',
      '/en/artists/berta',
      '/en/artists/cleo',
    ])
  })

  it('prints a featuring as one set of the running order', async () => {
    const view = await mountEvent({
      ...night,
      lineup: [
        lineupEntry({
          artist: artistSummary({ name: 'Mira' }),
          role: 'LIVE',
          slot: 1,
          slotJoin: 'FEAT',
          setStart: '2099-06-12T23:00:00+02:00',
        }),
        lineupEntry({
          artist: artistSummary({ name: 'Pam' }),
          role: 'LIVE',
          slot: 1,
          slotJoin: 'FEAT',
        }),
        lineupEntry({
          artist: artistSummary({ name: 'Closer' }),
          role: 'DJ',
          slot: 2,
          slotJoin: 'B2B',
          setStart: '2099-06-13T02:00:00+02:00',
        }),
        lineupEntry({
          artist: artistSummary({ name: 'Opener' }),
          role: 'DJ',
          slot: 2,
          slotJoin: 'B2B',
        }),
      ],
    })

    const rows = view.findAll('li').filter((li) => /Mira|Closer/.test(li.text()))
    expect(rows).toHaveLength(2)
    expect(rows[0]!.text()).toContain('23:00Mira feat. Pam')
    expect(rows[1]!.text()).toContain('02:00Closer b2b Opener')
  })

  it('shows a lineup of ten in full, with no toggle', async () => {
    const lineup = Array.from({ length: 10 }, (_, index) =>
      lineupEntry({
        artist: artistSummary({ name: `Act ${index + 1}` }),
        role: 'DJ' as const,
      }),
    )
    const view = await mountEvent({ ...night, lineup })

    expect(view.text()).toContain('Act 10')
    expect(view.find('[data-testid="lineup-show-all"]').exists()).toBe(false)
  })

  it('credits each source that filled a field, linked by its host, and no source on a plain event (#2593)', async () => {
    const view = await mountEvent({
      ...night,
      enrichmentSources: [
        { sourceUrl: 'https://puschen.example/alpha', fields: ['lineup'] },
        { sourceUrl: 'https://fans.example/alpha', fields: ['genre'] },
      ],
    })

    expect(view.text()).toContain('Further details from puschen.example, fans.example')
    expect(hrefOf(view, 'puschen.example')).toBe('https://puschen.example/alpha')
    expect(hrefOf(view, 'fans.example')).toBe('https://fans.example/alpha')
    view.unmount()

    expect((await mountEvent(night)).text()).not.toContain('Further details from')
  })

  it('shows the features in display order, each a link to the list filtered by it (#2631)', async () => {
    const view = await mountEvent({ ...night, features: ['open-end', 'flinta-only'] })

    const section = view.get('[data-testid="event-features"]')
    expect(section.findAll('a').map((link) => link.text())).toEqual(['FLINTA* only', 'Open end'])
    expect(hrefOf(view, 'FLINTA* only')).toBe('/en/events?feature=flinta-only')
    expect(section.text()).toContain("As the event's own text or the venue's page states it.")
  })

  it("links a market's pills to the markets page, and every other pill to the list (#5019)", async () => {
    const view = await mountEvent(
      { ...night, features: ['christmas-market', 'christmas-market-craft', 'queer'] },
      'de',
    )

    expect(hrefOf(view, 'Weihnachtsmarkt')).toBe('/de/christmas-markets')
    expect(hrefOf(view, 'Kunsthandwerk & Design')).toBe('/de/christmas-markets?kind=craft')
    expect(hrefOf(view, 'Queer')).toBe('/de/events?feature=queer')
  })

  it("links the children's pill to the children's page (#5079)", async () => {
    const view = await mountEvent({ ...night, features: ['for-children', 'open-stage'] }, 'de')

    expect(hrefOf(view, 'Für Kinder')).toBe('/de/for-children')
    expect(hrefOf(view, 'Offene Bühne')).toBe('/de/events?feature=open-stage')
  })

  it('shows the type and the genre tags under the date and venue line', async () => {
    const view = await mountEvent({
      ...night,
      eventType: 'CONCERT',
      genreTags: ['Soul', 'Afrobeats'],
    })

    const taxonomy = view.find('[data-testid="event-taxonomy"]')
    expect(taxonomy.text().replace(/\s+/g, ' ')).toBe('Concert · Soul · Afrobeats')
    expect(taxonomy.element.previousElementSibling?.textContent).toContain('2099')
  })

  it('shows the type alone when the event has no genre tags, in German', async () => {
    const view = await mountEvent({ ...night, eventType: 'PARTY', genreTags: [] }, 'de')

    expect(view.find('[data-testid="event-taxonomy"]').text()).toBe('Party')
  })

  it('shows each extra type after the primary, in German too, and never OTHER (#6762)', async () => {
    const view = await mountEvent(
      { ...night, eventType: 'SHOW', extraEventTypes: ['QUIZ', 'OTHER'], genreTags: ['Jazz'] },
      'de',
    )

    const taxonomy = view.find('[data-testid="event-taxonomy"]')
    expect(taxonomy.text().replace(/\s+/g, ' ')).toBe('Theater & Show · Quiz & Spiele · Jazz')
  })

  it('shows the genre tags alone for an OTHER event, and no line when there is nothing', async () => {
    const tags = await mountEvent({ ...night, eventType: 'OTHER', genreTags: ['Jazz'] })
    expect(tags.find('[data-testid="event-taxonomy"]').text()).toBe('Jazz')
    tags.unmount()

    const bare = await mountEvent({ ...night, eventType: 'OTHER' })
    expect(bare.find('[data-testid="event-taxonomy"]').exists()).toBe(false)
  })

  it('marks a derived genre with where it comes from, and leaves a source genre plain', async () => {
    const view = await mountEvent({
      ...night,
      eventType: 'OTHER',
      genreTags: ['Jazz', 'Punk', 'Ska', 'Schlager'],
      derivedGenreTags: { Punk: 'ARTIST', Ska: 'DESCRIPTION', Schlager: 'WIKIDATA' },
    })

    const derived = view.findAll('[data-meta-derived]')
    expect(derived.map((d) => d.find('.sr-only').text())).toEqual([
      "(Genre from the acts' other events)",
      '(Genre from the event description)',
      '(Genre of the acts from Wikidata)',
    ])
    expect(derived.every((d) => d.element.tagName === 'BUTTON')).toBe(true)
    expect(view.find('[data-testid="event-taxonomy"]').text()).toContain('Jazz')
  })

  it('shows no feature section for a night that states none', async () => {
    const view = await mountEvent({ ...night, features: [] })

    expect(view.find('[data-testid="event-features"]').exists()).toBe(false)
  })

  it("leaves an artist's Bandcamp link untagged", async () => {
    const view = await mountEvent(night)

    expect(hrefOf(view, 'Bandcamp')).toBe('https://mock-artist.bandcamp.com/')
  })

  it('says the end was not announced in the When block, not under the buttons', async () => {
    const view = await mountEvent({ ...night, startTime: '23:00:00' })

    expect(view.text()).toContain('End not announced')
    expect(view.text()).not.toContain('the calendar entry ends at our estimate')
  })

  it('marks an estimated start in the When block only, with no note under the buttons', async () => {
    const view = await mountEvent({ ...night, assumedStartTime: '23:00:00' })

    const when = view.findAll('p').map((p) => p.text())
    expect(when).toContain('Start ~23:00 · our estimate')
    expect(view.text()).not.toContain('The start time is our estimate.')
    expect(view.text()).not.toContain('the calendar entry ends at our estimate')
  })

  describe('venue change (#2725)', () => {
    const moved = eventDetail({
      ...night,
      venue: venueSummary({ slug: 'festsaal-kreuzberg', name: 'Festsaal Kreuzberg' }),
      changes: [
        { field: 'START_TIME', from: '22:00', to: '23:00', seenAt: '2026-10-08T03:10:00+02:00' },
        {
          field: 'VENUE',
          from: 'Lido',
          to: 'Festsaal Kreuzberg',
          seenAt: '2026-10-01T03:10:00+02:00',
        },
      ],
    })

    /** The fact block whose label is `label`, as text. */
    function block(view: VueWrapper, label: string): string {
      const found = view.findAll('section > div').find((div) => div.text().startsWith(label))
      expect(found).toBeDefined()
      return found!.text()
    }

    for (const [locale, venue, when, line] of [
      ['en', 'Venue', 'When', 'Moved from Lido to Festsaal Kreuzberg · 8 days ago'],
      ['de', 'Location', 'Wann', 'Verlegt von Lido nach Festsaal Kreuzberg · vor 8 Tagen'],
    ] as const) {
      it(`shows the move under the venue's name, not in the When block (${locale})`, async () => {
        vi.useFakeTimers({ toFake: ['Date'] })
        vi.setSystemTime(new Date('2026-10-09T12:00:00+02:00'))
        const view = await mountEvent(moved, locale)

        expect(block(view, venue)).toContain(`Festsaal Kreuzberg${line}`)
        expect(block(view, when)).not.toContain('Lido')
        expect(block(view, when)).toContain('22:00')
      })
    }
  })

  describe('related events heading (#3337)', () => {
    const festsaal = venueSummary({ slug: 'festsaal-kreuzberg', name: 'Festsaal Kreuzberg' })
    const show = eventDetail({ ...night, venue: festsaal, genreTags: ['Indie'] })
    const sameVenue = eventSummary({ slug: 'next-show', title: 'Next Show', venue: festsaal })

    function heading(view: VueWrapper): string {
      return view.find('[data-testid="related-events"] h2').text()
    }

    for (const [locale, text] of [
      ['en', 'Also at Festsaal Kreuzberg'],
      ['de', 'Weitere Events bei Festsaal Kreuzberg'],
    ] as const) {
      it(`names the venue when it is the only match (${locale})`, async () => {
        const view = await mountEvent(show, locale, [
          sameVenue,
          { ...sameVenue, slug: 'other-show', genreTags: ['Techno'], artistNames: ['Someone'] },
        ])

        expect(heading(view)).toBe(text)
      })
    }

    const mixed: [string, EventSummary][] = [
      ['shares a genre tag', { ...sameVenue, slug: 'indie-night', genreTags: ['Indie'] }],
      ['shares an act', { ...sameVenue, slug: 'mock-night', artistNames: ['Mock Artist'] }],
      [
        'is at another venue',
        { ...sameVenue, slug: 'elsewhere', venue: venueSummary({ slug: 'lido', name: 'Lido' }) },
      ],
    ]
    for (const [match, other] of mixed) {
      it(`says "More like this" when one suggestion ${match}`, async () => {
        const view = await mountEvent(show, 'en', [sameVenue, other])

        expect(heading(view)).toBe('More like this')
      })
    }
  })
})

describe('EventDetailView set-times call (#4631)', () => {
  const act = (slug: string, setStart?: string) =>
    lineupEntry({
      artist: artistSummary({ slug, name: slug }),
      role: 'DJ' as const,
      ...(setStart ? { setStart } : {}),
    })
  const party = eventDetail({
    ...night,
    eventType: 'PARTY',
    lineup: [act('rafon'), act('gnmr')],
  })
  const call = (view: VueWrapper) => view.find('[data-testid="set-times-call"]')

  it('asks an upcoming party of two untimed acts for its set times, by a mail naming the event', async () => {
    const view = await mountEvent(party)

    expect(call(view).text()).toContain('Know the set times?')
    const href = call(view).get('a').attributes('href') ?? ''
    expect(href.startsWith('mailto:hello@event-junkie.de?')).toBe(true)
    const params = new URLSearchParams(href.split('?')[1])
    expect(params.get('subject')).toBe('Set times: A Night')
    expect(params.get('body')).toContain('/en/events/a-night')
  })

  it.each([
    ['a concert', { ...party, eventType: 'CONCERT' as const }],
    ['a party of one act', { ...party, lineup: [act('rafon')] }],
    [
      'a party with a timed act',
      { ...party, lineup: [act('rafon', '2099-06-12T21:00:00Z'), act('gnmr')] },
    ],
    ['a past party', { ...party, eventDate: '2020-06-12' }],
    ['a cancelled party', { ...party, status: 'CANCELLED' as const }],
  ])('does not ask %s', async (_, event) => {
    const view = await mountEvent(event)

    expect(call(view).exists()).toBe(false)
  })
})

describe('EventDetailView past notice (#7662)', () => {
  const TAKEN_PLACE = 'This event has already taken place.'
  const CANCELLED = 'This event was cancelled.'
  const past = eventDetail({ ...night, eventDate: '2020-06-12', ticketUrl: undefined })

  it.each([
    ['en', CANCELLED, 'See what is coming up at'],
    ['de', 'Dieses Event wurde abgesagt.', 'Schau, was bei'],
  ] as const)(
    'says a past cancelled event was cancelled in %s, with the same onward link',
    async (locale, sentence, onward) => {
      const view = await mountEvent({ ...past, status: 'CANCELLED' }, locale)

      expect(view.text()).toContain(sentence)
      expect(view.text()).not.toContain(TAKEN_PLACE)
      expect(view.text()).not.toContain('Dieses Event hat bereits stattgefunden.')
      expect(view.text()).toContain(onward)
    },
  )

  it.each(['SCHEDULED', 'POSTPONED', 'RELOCATED'] as const)(
    'keeps the taken-place sentence for a past %s event',
    async (status) => {
      const view = await mountEvent({ ...past, status })

      expect(view.text()).toContain(TAKEN_PLACE)
      expect(view.text()).not.toContain(CANCELLED)
    },
  )

  it.each(['SCHEDULED', 'POSTPONED', 'RELOCATED', 'CANCELLED'] as const)(
    'shows neither sentence for an upcoming %s event',
    async (status) => {
      const view = await mountEvent({ ...night, status })

      expect(view.text()).not.toContain(TAKEN_PLACE)
      expect(view.text()).not.toContain(CANCELLED)
    },
  )

  it('keeps the sentence whole under a long title', async () => {
    const view = await mountEvent({
      ...past,
      status: 'CANCELLED',
      title: 'A Very Long Night '.repeat(12).trim(),
    })

    expect(view.text()).toContain(CANCELLED)
  })

  describe('at the edge of the date', () => {
    it('waits for a cancelled night over midnight to be over the next morning', async () => {
      vi.useFakeTimers({ toFake: ['Date'] })
      vi.setSystemTime(new Date('2026-10-10T02:00:00+02:00'))
      const lateNight = { ...past, status: 'CANCELLED' as const, eventDate: '2026-10-09' }

      const during = await mountEvent({ ...lateNight, startTime: '23:00' })
      expect(during.text()).not.toContain(CANCELLED)
      during.unmount()

      vi.setSystemTime(new Date('2026-10-10T12:00:00+02:00'))
      const after = await mountEvent({ ...lateNight, startTime: '23:00' })
      expect(after.text()).toContain(CANCELLED)
    })

    it('waits for the last day of a cancelled event over several days', async () => {
      vi.useFakeTimers({ toFake: ['Date'] })
      vi.setSystemTime(new Date('2026-10-10T12:00:00+02:00'))
      const weekender = {
        ...past,
        status: 'CANCELLED' as const,
        eventDate: '2026-10-08',
        endDate: '2026-10-11',
      }

      const running = await mountEvent(weekender)
      expect(running.text()).not.toContain(CANCELLED)
      running.unmount()

      const over = await mountEvent({ ...weekender, endDate: '2026-10-09' })
      expect(over.text()).toContain(CANCELLED)
    })
  })
})
