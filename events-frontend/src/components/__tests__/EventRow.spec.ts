import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import { mount } from '@vue/test-utils'
import EventRow from '@/components/EventRow.vue'
import { todayIso } from '@/lib/format'
import { i18n } from '@/i18n'
import { eventSummary, venueSummary } from '@/test/fixtures'

/**
 * The compact row carries the card's text and none of its picture. "None" is the assertion that
 * matters: a row that rendered a hidden image would still cost the visitor the bytes (#1371).
 */

const event = eventSummary({
  slug: 'tonight-show',
  title: 'Tonight Show',
  eventDate: '2026-06-30',
  startTime: '20:00',
  soldOut: true,
  priceCurrency: 'EUR',
  pricePresale: 25,
  eventType: 'PARTY',
  genreTags: ['Punk'],
  imageUrl: '/api/images/abc/192.jpg',
  imageSources: [{ type: 'image/avif', srcset: '/api/images/abc/192.avif 192w' }],
  venue: venueSummary({ slug: 'lido', name: 'Lido', city: 'Berlin' }),
})

const stubs = {
  RouterLink: { template: '<a :href="to"><slot /></a>', props: ['to'] },
}

describe('EventRow', () => {
  beforeEach(() => {
    vi.useFakeTimers()
    vi.setSystemTime(new Date('2026-06-15T12:00:00Z'))
  })

  afterEach(() => {
    vi.useRealTimers()
  })

  it('renders no image at all, even when the event has one', () => {
    const wrapper = mount(EventRow, { props: { event }, global: { stubs } })

    expect(wrapper.find('img').exists()).toBe(false)
    expect(wrapper.find('picture').exists()).toBe(false)
    expect(wrapper.find('source').exists()).toBe(false)
  })

  it('carries the title, the venue, the time and the price', () => {
    const wrapper = mount(EventRow, { props: { event }, global: { stubs } })

    expect(wrapper.text()).toContain('Tonight Show')
    expect(wrapper.text()).toContain('Lido')
    expect(wrapper.text()).toContain('20:00')
    expect(wrapper.text()).toContain('25')
  })

  it('places the date in a column when wide and on the second line when narrow, never both', () => {
    const wrapper = mount(EventRow, { props: { event }, global: { stubs } })

    // The row is its own container, so the map's narrow panel keeps the narrow layout on a wide screen.
    expect(wrapper.find('a').classes()).toContain('@container')
    const column = wrapper.find('a > span')
    expect(column.classes()).toEqual(expect.arrayContaining(['hidden', '@lg:inline']))
    expect(column.text()).toContain('20:00')
    const line = wrapper.find('p > span.\\@lg\\:hidden')
    expect(line.text()).toContain('20:00')
    // The title line holds no time, so a narrow row gives the title the whole first line.
    expect(wrapper.find('a > div > div').text()).not.toContain('20:00')
  })

  it('names the spoken language beside the type, and nothing when the venue did not say (#2523)', () => {
    const english = mount(EventRow, {
      props: { event: { ...event, eventType: 'COMEDY', spokenLanguages: ['en'] } },
      global: { stubs },
    })
    expect(english.text()).toContain('Comedy · English · Punk')

    const unsaid = mount(EventRow, { props: { event }, global: { stubs } })
    expect(unsaid.text()).not.toContain('English')
  })

  it('shows each extra type after the primary, as the card does (#6762)', () => {
    const wrapper = mount(EventRow, {
      props: { event: { ...event, eventType: 'SHOW', extraEventTypes: ['COMEDY'] } },
      global: { stubs },
    })
    expect(wrapper.text()).toContain('Theatre & shows · Comedy · Punk')
  })

  it('shows a distance only when the page measured one (#5010)', () => {
    const near = mount(EventRow, { props: { event, distance: '1,2 km' }, global: { stubs } })
    expect(near.text()).toContain('1,2 km')
    const plain = mount(EventRow, { props: { event }, global: { stubs } })
    expect(plain.text()).not.toContain(' km')
  })

  it('sets the date without the year, which the title needs the room for', () => {
    const wrapper = mount(EventRow, { props: { event }, global: { stubs } })

    expect(wrapper.text()).toContain('Tue 30 Jun')
    expect(wrapper.text()).not.toContain('30 Jun 2026')
  })

  it('links to the event detail route, locale-prefixed', () => {
    const wrapper = mount(EventRow, { props: { event }, global: { stubs } })

    expect(wrapper.get('a').attributes('href')).toBe('/en/events/tonight-show')
  })

  it('shows the same one state word as the card, with past winning', () => {
    const soldOut = mount(EventRow, { props: { event }, global: { stubs } })
    expect(soldOut.text()).toContain('Sold out')

    const past = mount(EventRow, {
      props: { event: { ...event, eventDate: '2026-06-14' } },
      global: { stubs },
    })
    expect(past.text()).toContain('Past')
    expect(past.text()).not.toContain('Sold out')
  })

  it('shows the status over Sold out, and Past over the status (#1550)', () => {
    const cancelled = mount(EventRow, {
      props: { event: { ...event, status: 'CANCELLED' } },
      global: { stubs },
    })
    expect(cancelled.text()).toContain('Cancelled')
    expect(cancelled.text()).not.toContain('Sold out')

    const past = mount(EventRow, {
      props: { event: { ...event, status: 'CANCELLED', eventDate: '2026-06-14' } },
      global: { stubs },
    })
    expect(past.text()).toContain('Past')
    expect(past.text()).not.toContain('Cancelled')
  })

  it('marks an event as live once it has started', () => {
    const wrapper = mount(EventRow, {
      props: { event: { ...event, eventDate: todayIso(), startTime: '10:00' } },
      global: { stubs },
    })

    expect(wrapper.text()).toContain('On now')
  })

  it('titles the row h3 by default and honours an overridden level', () => {
    const wrapper = mount(EventRow, { props: { event }, global: { stubs } })
    expect(wrapper.get('h3').text()).toBe('Tonight Show')

    const onList = mount(EventRow, { props: { event, as: 'h2' }, global: { stubs } })
    expect(onList.get('h2').text()).toBe('Tonight Show')
  })

  // The row takes the same fallback as the card (#1383).
  it('shows doors when there is no start, and a note when there is neither', () => {
    const doors = mount(EventRow, {
      props: { event: { ...event, startTime: null, doorsTime: '19:00:00' } },
      global: { stubs },
    })
    expect(doors.text()).toContain('Doors 19:00')

    const neither = mount(EventRow, {
      props: { event: { ...event, startTime: null, doorsTime: null } },
      global: { stubs },
    })
    expect(neither.text()).toContain('Time not announced')
  })

  // A Christmas market's hours are opening hours; the row shows only the first day, so it says the last (#4987).
  it('shows a run without a time by its last day', () => {
    const run = { ...event, startTime: null, eventDate: '2026-11-23', endDate: '2026-12-31' }
    const wrapper = mount(EventRow, { props: { event: run }, global: { stubs } })

    expect(wrapper.text()).toContain('Until Thu 31 Dec')
    expect(wrapper.text()).not.toContain('Time not announced')
  })

  it('marks an assumed start as a guess (#1384)', () => {
    const wrapper = mount(EventRow, {
      props: {
        event: { ...event, startTime: null, doorsTime: null, assumedStartTime: '23:00:00' },
      },
      global: { stubs },
    })
    expect(wrapper.text()).toContain('~23:00')
    expect(wrapper.get('[title]').attributes('title')).toBe(
      'Not announced, estimated from the event type',
    )
  })

  it('marks a weekender in its second night as running (ADR-029)', () => {
    const wrapper = mount(EventRow, {
      props: { event: { ...event, eventDate: '2026-06-12', endDate: '2026-06-16' } },
      global: { stubs },
    })
    expect(wrapper.text()).toContain('Running since Fri')
  })

  it('names the festival beside the title, and nothing without one (#3273)', () => {
    const plain = mount(EventRow, { props: { event }, global: { stubs } })
    expect(plain.find('[data-testid="festival-badge"]').exists()).toBe(false)

    const linked = mount(EventRow, {
      props: { event: { ...event, festival: { slug: 'fete', name: 'Fête de la Musique 2027' } } },
      global: { stubs },
    })
    expect(linked.get('[data-testid="festival-badge"]').text()).toBe('Fête de la Musique 2027')
  })

  it('marks a featured event as our pick before the title, only where the page asks (#3065)', () => {
    const featured = { ...event, featured: true }
    const row = mount(EventRow, { props: { event: featured, marksPick: true }, global: { stubs } })

    const pill = row.get('[data-testid="pick-badge"]')
    expect(pill.text()).toBe('Our pick')
    expect(pill.get('svg').attributes('aria-hidden')).toBe('true')
    // Before the title, in the same line, and not a heading of its own.
    expect(pill.element.nextElementSibling?.tagName).toBe('H3')
    expect(row.findAll('h1, h2, h3, h4')).toHaveLength(1)

    const unpicked = mount(EventRow, { props: { event, marksPick: true }, global: { stubs } })
    expect(unpicked.find('[data-testid="pick-badge"]').exists()).toBe(false)
    // The home page, the map and the calendar leave the prop off.
    const elsewhere = mount(EventRow, { props: { event: featured }, global: { stubs } })
    expect(elsewhere.find('[data-testid="pick-badge"]').exists()).toBe(false)
  })

  it('says our pick in German too (#3065)', () => {
    i18n.global.locale.value = 'de'
    try {
      const row = mount(EventRow, {
        props: { event: { ...event, featured: true }, marksPick: true },
        global: { stubs },
      })
      expect(row.get('[data-testid="pick-badge"]').text()).toBe('Unser Tipp')
    } finally {
      i18n.global.locale.value = 'en'
    }
  })

  it('keeps the pill beside the state word of a cancelled pick (#3065)', () => {
    const row = mount(EventRow, {
      props: { event: { ...event, featured: true, status: 'CANCELLED' }, marksPick: true },
      global: { stubs },
    })
    expect(row.find('[data-testid="pick-badge"]').exists()).toBe(true)
    expect(row.text()).toContain('Cancelled')
  })

  it('shows no marker by default, and a marker in place of the state word (#5006)', () => {
    const running = { ...event, soldOut: false, eventDate: '2026-06-12', endDate: '2026-06-16' }
    const plain = mount(EventRow, { props: { event: running }, global: { stubs } })
    expect(plain.text()).toContain('Running since Fri')
    expect(plain.find('.text-primary').text()).toBe('Running since Fri')

    const marked = mount(EventRow, {
      props: { event: running, marker: 'Until Tuesday only' },
      global: { stubs },
    })
    expect(marked.find('.text-primary').text()).toBe('Until Tuesday only')
    expect(marked.text()).not.toContain('Running since')
  })

  it('keeps a cancelled or a past state over the marker (#5006)', () => {
    const cancelled = mount(EventRow, {
      props: { event: { ...event, status: 'CANCELLED' }, marker: 'Last day' },
      global: { stubs },
    })
    expect(cancelled.text()).toContain('Cancelled')
    expect(cancelled.text()).not.toContain('Last day')

    const past = mount(EventRow, {
      props: { event: { ...event, eventDate: '2026-06-14' }, marker: 'Last day' },
      global: { stubs },
    })
    expect(past.text()).toContain('Past')
    expect(past.text()).not.toContain('Last day')
  })

  // A free event says "Free" once, in the state word or in the price slot, and never "0,00 €" (#7663).
  describe('the price slot of a free event', () => {
    const free = { ...event, soldOut: false, free: true, pricePresale: 0 }
    const count = (text: string) => text.split('Free').length - 1
    const slot = '.shrink-0.text-meta.font-medium'
    const row = (props: Partial<typeof event>, marker?: string) =>
      mount(EventRow, { props: { event: { ...free, ...props }, marker }, global: { stubs } })

    it('spends the state word on "Free" and leaves the price slot empty', () => {
      const wrapper = row({})
      expect(wrapper.text()).not.toContain('0,00')
      expect(count(wrapper.text())).toBe(1)
      expect(wrapper.find(slot).exists()).toBe(false)
    })

    it('says "Free" in the price slot when a run takes the state word', () => {
      const wrapper = row({ startTime: null, eventDate: '2026-06-01', endDate: '2026-07-01' })
      expect(wrapper.text()).toContain('Until Wed 1 Jul')
      expect(count(wrapper.text())).toBe(1)
      expect(wrapper.get(slot).text()).toBe('Free')
      expect(wrapper.get(slot).classes()).toContain('text-success')
    })

    it('says "Free" in the price slot when a marker takes the state word', () => {
      const wrapper = row({}, 'Last day')
      expect(wrapper.text()).toContain('Last day')
      expect(count(wrapper.text())).toBe(1)
      expect(wrapper.get(slot).text()).toBe('Free')
    })

    it('treats a presale price of 0 as free when the flag is not set', () => {
      const wrapper = row({ free: false })
      expect(wrapper.text()).not.toContain('0,00')
      expect(wrapper.get(slot).text()).toBe('Free')
    })

    const cases: Partial<typeof event>[] = [
      { soldOut: true },
      { status: 'CANCELLED' },
      { status: 'POSTPONED' },
      { status: 'RELOCATED', relocatedTo: 'Hole 44' },
      { eventDate: '2026-06-14' },
      { eventDate: '2026-06-15', startTime: '10:00' },
      { eventDate: '2026-06-12', endDate: '2026-06-16' },
      { endDate: '2026-07-01', endTime: '06:00:00' },
      { title: 'A very long title '.repeat(12) },
    ]

    it.each(cases)('says "Free" once and no number: %o', (props) => {
      const wrapper = row(props)
      expect(wrapper.text()).not.toContain('0,00')
      expect(count(wrapper.text())).toBe(1)
    })

    it('prints the price of a paid event and no "Free"', () => {
      const wrapper = row({ free: false, pricePresale: 25 })
      expect(wrapper.get(slot).text()).toMatch(/^25,00\s€$/)
      expect(wrapper.text()).not.toContain('Free')
    })
  })
})
