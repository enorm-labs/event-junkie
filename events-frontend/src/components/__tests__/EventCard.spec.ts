import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import { mount } from '@vue/test-utils'
import EventCard from '@/components/EventCard.vue'
import { todayIso } from '@/lib/format'
import { eventSummary, lacking, venueSummary } from '@/test/fixtures'

const event = eventSummary({
  slug: 'tonight-show',
  title: 'Tonight Show',
  subtitle: 'with support',
  eventDate: '2026-06-30',
  startTime: '20:00',
  soldOut: true,
  priceCurrency: 'EUR',
  pricePresale: 25,
  eventType: 'PARTY',
  genreTags: ['Punk'],
  venue: venueSummary({ slug: 'lido', name: 'Lido', city: 'Berlin' }),
})

// Stub RouterLink to a plain anchor so we can assert the target without a full router.
const stubs = {
  RouterLink: { template: '<a :href="to"><slot /></a>', props: ['to'] },
}

describe('EventCard', () => {
  // The card reads its date against the clock, so the fixture needs a fixed one.
  beforeEach(() => {
    vi.useFakeTimers()
    vi.setSystemTime(new Date('2026-06-15T12:00:00Z'))
  })

  afterEach(() => {
    vi.useRealTimers()
  })

  it('renders the event title and venue name', () => {
    const wrapper = mount(EventCard, { props: { event }, global: { stubs } })
    expect(wrapper.text()).toContain('Tonight Show')
    expect(wrapper.text()).toContain('Lido')
  })

  it('offers the cached formats the API returned for the poster', () => {
    // The wiring is what breaks silently: a card that dropped `imageSources` still renders a good
    // <img>, and every visitor downloads JPEG instead of AVIF (ADR-019).
    const wrapper = mount(EventCard, {
      props: {
        event: {
          ...event,
          imageUrl: '/api/images/abc/192.jpg',
          imageSources: [{ type: 'image/avif', srcset: '/api/images/abc/192.avif 192w' }],
        },
      },
      global: { stubs },
    })

    expect(wrapper.get('source').attributes('type')).toBe('image/avif')
    // The slot the card draws: the whole viewport below `sm`, about 474 px in the two-column grid
    // above it. Without this the browser reads the srcset widths against the wrong number.
    expect(wrapper.get('source').attributes('sizes')).toBe('(min-width: 640px) 474px, 100vw')
    // The box is reserved before the bytes arrive, so a portrait flyer does not push the text (#1245).
    expect(wrapper.get('picture').classes()).toContain('aspect-poster')
  })

  it('hands its priority to the poster, and is lazy without one', () => {
    const withImage = { ...event, imageUrl: '/api/images/abc/192.jpg' }
    const first = mount(EventCard, {
      props: { event: withImage, priority: true },
      global: { stubs },
    })
    const rest = mount(EventCard, { props: { event: withImage }, global: { stubs } })

    expect(first.get('img').attributes('fetchpriority')).toBe('high')
    expect(rest.get('img').attributes('loading')).toBe('lazy')
  })

  it('draws the title as the poster when the event has no image', () => {
    // One upcoming event in nine has no flyer, so this is a normal card, not a fallback.
    const wrapper = mount(EventCard, {
      props: { event: { ...event, imageUrl: null, imageSources: [] } },
      global: { stubs },
    })

    expect(wrapper.find('picture').exists()).toBe(false)
    expect(wrapper.get('[aria-hidden="true"]').text()).toContain('Tonight Show')
  })

  it('puts the languages in the meta line, spoken first, then the subtitles (#2523)', () => {
    const wrapper = mount(EventCard, {
      props: {
        event: {
          ...event,
          eventType: 'SCREENING',
          spokenLanguages: ['de', 'en'],
          subtitleLanguage: 'en',
        },
      },
      global: { stubs },
    })

    expect(wrapper.text()).toContain('Screening · German & English · English subtitles · Punk')
  })

  it('links to the event detail route', () => {
    const wrapper = mount(EventCard, { props: { event }, global: { stubs } })
    // Locale-prefixed: every in-app link carries the active locale (ADR-013 §Decision 2).
    expect(wrapper.get('a').attributes('href')).toBe('/en/events/tonight-show')
  })

  it('titles the card h3 by default and honours an overridden level', () => {
    // h3 suits a grid under a section h2; /events has no section heading, so it asks for h2 (axe
    // `heading-order`).
    const byDefault = mount(EventCard, { props: { event }, global: { stubs } })
    expect(byDefault.get('h3').text()).toBe('Tonight Show')

    const onAListPage = mount(EventCard, {
      props: { event, as: 'h2' },
      global: { stubs },
    })
    expect(onAListPage.get('h2').text()).toBe('Tonight Show')
    expect(onAListPage.find('h3').exists()).toBe(false)
  })

  it('shows a sold-out badge when the event is sold out', () => {
    const wrapper = mount(EventCard, { props: { event }, global: { stubs } })
    expect(wrapper.text()).toContain('Sold out')
  })

  it('spells the clipped title and subtitle out as tooltips', () => {
    const wrapper = mount(EventCard, { props: { event }, global: { stubs } })
    expect(wrapper.get('h3').attributes('title')).toBe('Tonight Show @ Lido')
    expect(wrapper.get('p').attributes('title')).toBe('with support')
  })

  it('falls back to the bare title when the event has no venue', () => {
    const wrapper = mount(EventCard, {
      props: { event: lacking(event, 'venue') },
      global: { stubs },
    })
    expect(wrapper.get('h3').attributes('title')).toBe('Tonight Show')
  })

  it('marks an event as live once it has started, not from the morning', () => {
    // The clock is 14:00 in Berlin: a 10:00 start is on, tonight's 20:00 gig is not yet.
    const started = mount(EventCard, {
      props: { event: { ...event, eventDate: todayIso(), startTime: '10:00' } },
      global: { stubs },
    })
    expect(started.text()).toContain('On now')

    const tonight = mount(EventCard, {
      props: { event: { ...event, eventDate: todayIso() } },
      global: { stubs },
    })
    expect(tonight.text()).not.toContain('On now')
  })

  it('reads its title and "On now" once to a screen reader (#4744)', () => {
    const wrapper = mount(EventCard, {
      props: {
        event: {
          ...event,
          eventDate: todayIso(),
          startTime: '10:00',
          imageUrl: '/api/images/abc/192.jpg',
        },
      },
      global: { stubs },
    })

    expect(wrapper.get('img').attributes('alt')).toBe('')
    expect(wrapper.text().match(/On now/g)).toHaveLength(1)
  })

  it('shows the event type as a readable pill alongside the genres', () => {
    const wrapper = mount(EventCard, { props: { event }, global: { stubs } })
    expect(wrapper.text()).toContain('Party')
    expect(wrapper.text()).toContain('Punk')
  })

  it('omits the catch-all OTHER type rather than spending a pill on it', () => {
    const wrapper = mount(EventCard, {
      props: { event: { ...event, eventType: 'OTHER' } },
      global: { stubs },
    })
    expect(wrapper.text()).not.toContain('Other')
  })

  it('shows each extra type after the primary, and nothing more for an OTHER extra (#6762)', () => {
    const extras = mount(EventCard, {
      props: { event: { ...event, eventType: 'SHOW', extraEventTypes: ['READING', 'COMEDY'] } },
      global: { stubs },
    })
    expect(extras.text()).toContain('Theatre & shows · Comedy · Talks & readings · Punk')

    const other = mount(EventCard, {
      props: { event: { ...event, eventType: 'SHOW', extraEventTypes: ['OTHER'] } },
      global: { stubs },
    })
    expect(other.text()).toContain('Theatre & shows · Punk')
    expect(other.text()).not.toContain('Other')
  })

  it('marks an event that has already happened as past', () => {
    const wrapper = mount(EventCard, {
      props: { event: { ...event, eventDate: '2026-06-14' } },
      global: { stubs },
    })
    expect(wrapper.text()).toContain('Past')
  })

  it("does not call today's event past — it may still be running", () => {
    const wrapper = mount(EventCard, {
      props: { event: { ...event, eventDate: todayIso() } },
      global: { stubs },
    })
    expect(wrapper.text()).not.toContain('Past')
  })

  it('shows the status over Sold out, and Past over the status (#1550)', () => {
    // A cancelled night is not for sale, whatever the sell-out flag says.
    const cancelled = mount(EventCard, {
      props: { event: { ...event, status: 'CANCELLED', soldOut: true } },
      global: { stubs },
    })
    expect(cancelled.text()).toContain('Cancelled')
    expect(cancelled.text()).not.toContain('Sold out')

    // The status beats the live dot too: a relocated show is not on here.
    const relocated = mount(EventCard, {
      props: {
        event: { ...event, status: 'RELOCATED', eventDate: todayIso(), startTime: '10:00' },
      },
      global: { stubs },
    })
    expect(relocated.text()).toContain('Relocated')
    expect(relocated.text()).not.toContain('On now')

    // A relocated event that knows where it went says so.
    const moved = mount(EventCard, {
      props: { event: { ...event, status: 'RELOCATED', relocatedTo: 'Hole44' } },
      global: { stubs },
    })
    expect(moved.text()).toContain('Moved to Hole44')
    expect(moved.text()).not.toContain('Relocated')
    // A house we list goes by its own name, not the note's spelling.
    const listed = mount(EventCard, {
      props: {
        event: {
          ...event,
          status: 'RELOCATED',
          relocatedTo: 'huxleys',
          movedTo: { venueName: 'Huxleys Neue Welt', venueSlug: 'huxleys-neue-welt' },
        },
      },
      global: { stubs },
    })
    expect(listed.text()).toContain('Moved to Huxleys Neue Welt')
    // And when it went, where the note says (#3613).
    const movedOn = mount(EventCard, {
      props: {
        event: { ...event, status: 'RELOCATED', relocatedTo: 'Hole 44', relocatedOn: '2027-04-13' },
      },
      global: { stubs },
    })
    expect(movedOn.text()).toContain('Moved to Hole 44, 13 April 2027')
    // A postponed one names the date its note gave (#4334).
    const postponedOn = mount(EventCard, {
      props: { event: { ...event, status: 'POSTPONED', relocatedOn: '2027-11-04' } },
      global: { stubs },
    })
    expect(postponedOn.text()).toContain('Postponed to Thu, 4 Nov 2027')

    // Scheduled says nothing; past says only that.
    const scheduled = mount(EventCard, {
      props: { event: { ...event, status: 'SCHEDULED' } },
      global: { stubs },
    })
    expect(scheduled.text()).toContain('Sold out')
    const past = mount(EventCard, {
      props: { event: { ...event, status: 'POSTPONED', eventDate: '2026-06-14' } },
      global: { stubs },
    })
    expect(past.text()).toContain('Past')
    expect(past.text()).not.toContain('Postponed')
  })

  it('shows Past instead of Sold out once the event has happened', () => {
    // One badge slot: "Sold out" on a past gig is stale, not informative.
    const wrapper = mount(EventCard, {
      props: { event: { ...event, eventDate: '2026-06-14', soldOut: true, free: false } },
      global: { stubs },
    })
    expect(wrapper.text()).toContain('Past')
    expect(wrapper.text()).not.toContain('Sold out')
  })

  it('does not mark an event on another day as live', () => {
    const wrapper = mount(EventCard, {
      props: { event: { ...event, eventDate: '2099-12-31' } },
      global: { stubs },
    })
    expect(wrapper.text()).not.toContain('On now')
  })

  it('bleeds the poster to both edges below sm, and keeps the text inset', () => {
    // The page shell is `p-4 sm:p-8`, so `-mx-4` reaches the viewport edge on a phone and does
    // nothing from `sm` up. Only the poster box moves.
    const wrapper = mount(EventCard, {
      props: { event: { ...event, imageUrl: '/api/images/abc/192.jpg' } },
      global: { stubs },
    })

    const poster = wrapper.get('picture').element.parentElement
    expect(poster?.className).toContain('-mx-4')
    expect(poster?.className).toContain('sm:mx-0')
    // The named group the touch reveal hangs off — see `useViewportFocus`.
    expect(poster?.className).toContain('group/poster')
  })

  it('bleeds a title poster the same way, and hands it the reveal group', () => {
    // A title poster is a normal card: the same edge, and the same scroll reveal on its hairline and
    // title.
    const wrapper = mount(EventCard, { props: { event }, global: { stubs } })

    const poster = wrapper.get('[aria-hidden="true"]').element.parentElement
    expect(poster?.className).toContain('group/poster')
    expect(poster?.className).toContain('-mx-4')
    expect(poster?.className).toContain('sm:mx-0')
  })

  // One event in ten has no start time on staging. The slot still says something: doors when they
  // exist, labelled, otherwise that nothing was announced; an empty slot reads as our bug (#1383).
  it('shows the doors time, labelled, when there is no start time', () => {
    const wrapper = mount(EventCard, {
      props: { event: { ...event, startTime: null, doorsTime: '19:00:00' } },
      global: { stubs },
    })
    expect(wrapper.text()).toContain('Doors 19:00')
  })

  it('says the time was not announced when there is neither', () => {
    const wrapper = mount(EventCard, {
      props: { event: { ...event, startTime: null, doorsTime: null } },
      global: { stubs },
    })
    expect(wrapper.text()).toContain('Time not announced')
  })

  // The date range already spans the run; a note beside it would read as a defect (#4987).
  it('shows a run without a time by its dates alone', () => {
    const run = { ...event, startTime: null, eventDate: '2026-11-23', endDate: '2026-12-31' }
    const wrapper = mount(EventCard, { props: { event: run }, global: { stubs } })

    const line = wrapper.findAll('p').find((p) => p.text().includes('2026 –'))
    expect(line?.text().replace(/\s+/g, ' ')).toBe('Mon, 23 Nov 2026 – Thu, 31 Dec 2026 · Lido')
  })

  it('shows the start alone when both are published', () => {
    const wrapper = mount(EventCard, {
      props: { event: { ...event, doorsTime: '19:00:00' } },
      global: { stubs },
    })
    expect(wrapper.text()).toContain('20:00')
    expect(wrapper.text()).not.toContain('Doors')
  })

  // The BFF's guess when the venue published nothing: the number the list sorted by, marked as a
  // guess, said in words for a screen reader (#1384).
  it('marks an assumed start as a guess and explains it', () => {
    const wrapper = mount(EventCard, {
      props: {
        event: { ...event, startTime: null, doorsTime: null, assumedStartTime: '23:00:00' },
      },
      global: { stubs },
    })
    expect(wrapper.text()).toContain('~23:00')
    expect(wrapper.text()).toContain('Not announced, estimated from the event type')
    expect(wrapper.get('[title="Not announced, estimated from the event type"]').text()).toContain(
      '~23:00',
    )
  })

  it('shows doors, not the guess, when both are sent', () => {
    const wrapper = mount(EventCard, {
      props: {
        event: { ...event, startTime: null, doorsTime: '19:00:00', assumedStartTime: '23:00:00' },
      },
      global: { stubs },
    })
    expect(wrapper.text()).toContain('Doors 19:00')
    expect(wrapper.text()).not.toContain('~')
    expect(wrapper.find('[title="Not announced, estimated from the event type"]').exists()).toBe(
      false,
    )
  })

  // ADR-029: the end the venue stated, and the state a weekender is in on its second night.
  it('shows the end beside the start, in the words that fit how far away it is', () => {
    const night = mount(EventCard, {
      props: { event: { ...event, endDate: '2026-07-01', endTime: '06:00:00' } },
      global: { stubs },
    })
    expect(night.text()).toContain('20:00 – 06:00')

    const weekender = mount(EventCard, {
      props: { event: { ...event, endDate: '2026-07-03', endTime: '10:00:00' } },
      global: { stubs },
    })
    // A Tuesday-to-Friday span in the fixture's June 2026.
    expect(weekender.text()).toContain('Tue 20:00 – Fri 10:00')
  })

  it('shows a run as a date range when there is an end date but no end time', () => {
    const run = mount(EventCard, {
      props: { event: { ...event, startTime: null, endDate: '2026-07-31', endTime: null } },
      global: { stubs },
    })
    expect(run.text()).toContain('Tue, 30 Jun 2026 – Fri, 31 Jul 2026')
  })

  it('marks a weekender in its second night as running, and live', () => {
    // The clock is 2026-06-15; a Friday 12 June start that ends on Tuesday 16 June is mid-run.
    const wrapper = mount(EventCard, {
      props: { event: { ...event, eventDate: '2026-06-12', endDate: '2026-06-16', soldOut: true } },
      global: { stubs },
    })
    expect(wrapper.text()).toContain('Running since Fri')
    expect(wrapper.text()).not.toContain('Sold out')
    expect(wrapper.text()).toContain('On now')
  })

  it('names the last day of a run of weeks, and gives it no live dot', () => {
    // The clock is Monday 15 June; a run from 1 June to 1 July is mid-run, weeks from its end.
    const wrapper = mount(EventCard, {
      props: { event: { ...event, eventDate: '2026-06-01', endDate: '2026-07-01' } },
      global: { stubs },
    })
    expect(wrapper.text()).toContain('Until Wed 1 Jul')
    expect(wrapper.text()).not.toContain('Running since')
    expect(wrapper.text()).not.toContain('On now')
  })

  it('says when a run of weeks closes in its last three days', () => {
    // The clock is Monday 15 June; a run from 1 June that ends Wednesday 17 June is in its last days.
    const wrapper = mount(EventCard, {
      props: { event: { ...event, eventDate: '2026-06-01', endDate: '2026-06-17' } },
      global: { stubs },
    })
    expect(wrapper.text()).toContain('Closes Wed')
    expect(wrapper.text()).not.toContain('Running since')
  })

  it('treats a weekender as past only after its end date', () => {
    const wrapper = mount(EventCard, {
      props: { event: { ...event, eventDate: '2026-06-12', endDate: '2026-06-14' } },
      global: { stubs },
    })
    expect(wrapper.text()).toContain('Past')
  })

  it('spans both columns as the lead, with a 2:1 poster and the same heading level', () => {
    const withImage = {
      ...event,
      imageUrl: '/api/images/abc/192.jpg',
      imageSources: [{ type: 'image/avif', srcset: '/api/images/abc/768.avif 768w' }],
    }
    const lead = mount(EventCard, {
      props: { event: withImage, lead: true, as: 'h2' },
      global: { stubs },
    })
    const card = mount(EventCard, { props: { event: withImage, as: 'h2' }, global: { stubs } })

    // Twice the width: both columns of the two-column grid, from `sm` where the grid has two.
    expect(lead.get('a').classes()).toContain('sm:col-span-2')
    expect(card.get('a').classes()).not.toContain('sm:col-span-2')
    expect(lead.get('picture').classes()).toContain('aspect-lead')
    expect(lead.get('source').attributes('sizes')).toBe('(min-width: 640px) 960px, 100vw')
    // A bigger tile is not a higher rank: axe's `heading-order` reads the element, not its size.
    expect(lead.findAll('h2')).toHaveLength(1)
    expect(lead.find('h1').exists()).toBe(false)
    expect(lead.get('h2').classes()).toContain('text-section')
  })

  it('labels only the lead card as our pick', () => {
    const lead = mount(EventCard, { props: { event, lead: true, as: 'h2' }, global: { stubs } })
    const card = mount(EventCard, { props: { event, as: 'h2' }, global: { stubs } })

    expect(lead.text()).toContain('Our pick')
    expect(card.text()).not.toContain('Our pick')
    // The label is a pill, not a heading: the card keeps exactly one, at the page's level.
    expect(lead.findAll('h1, h2, h3, h4')).toHaveLength(1)
    // A pill on the poster box, beside the image rather than inside it, so it keeps its colour
    // while the image is grey. It stays inside the link, so the link's name still says it.
    const poster = lead.get('a > div.relative')
    const corner = poster.get('div.absolute')
    expect(corner.classes()).toEqual(expect.arrayContaining(['absolute', 'top-3', 'left-3']))
    expect(corner.classes()).not.toContain('grayscale')
    const pill = corner.get('span.bg-primary')
    expect(pill.text()).toBe('Our pick')
    expect(pill.get('svg').attributes('aria-hidden')).toBe('true')
    expect(card.find('span.absolute.bg-primary').exists()).toBe(false)
  })

  it('draws the lead poster 2:1 when the event has no image', () => {
    const wrapper = mount(EventCard, { props: { event, lead: true }, global: { stubs } })

    expect(wrapper.get('[aria-hidden="true"]').classes()).toContain('aspect-lead')
  })

  it('names the festival on the poster, beside the lead pill, and nothing without one (#3273)', () => {
    const festival = { slug: 'fete-de-la-musique-2027', name: 'Fête de la Musique 2027' }
    const plain = mount(EventCard, { props: { event }, global: { stubs } })
    expect(plain.find('[data-testid="festival-badge"]').exists()).toBe(false)

    const linked = mount(EventCard, {
      props: { event: { ...event, festival }, lead: true },
      global: { stubs },
    })
    const badge = linked.get('[data-testid="festival-badge"]')
    expect(badge.text()).toBe('Fête de la Musique 2027')
    expect(badge.attributes('title')).toBe('Part of Fête de la Musique 2027')
    expect(linked.text()).toContain('Our pick')
  })

  // A free event says "Free" once, in the state word or in the price slot, and never "0,00 €" (#7663).
  describe('the price slot of a free event', () => {
    const free = { ...event, soldOut: false, free: true, pricePresale: 0 }
    const count = (text: string) => text.split('Free').length - 1
    const card = (props: Partial<typeof event>) =>
      mount(EventCard, { props: { event: { ...free, ...props } }, global: { stubs } })

    it('spends the state word on "Free" and leaves the price slot empty', () => {
      const wrapper = card({})
      expect(wrapper.text()).not.toContain('0,00')
      expect(count(wrapper.text())).toBe(1)
      expect(wrapper.find('.ml-auto').exists()).toBe(false)
    })

    it('says "Free" in the price slot when a run takes the state word', () => {
      const wrapper = card({ startTime: null, eventDate: '2026-06-01', endDate: '2026-07-01' })
      expect(wrapper.text()).toContain('Until Wed 1 Jul')
      expect(wrapper.text()).not.toContain('0,00')
      expect(count(wrapper.text())).toBe(1)
      expect(wrapper.get('.ml-auto').text()).toBe('Free')
      expect(wrapper.get('.ml-auto').classes()).toContain('text-success')
    })

    it('treats a presale price of 0 as free when the flag is not set', () => {
      const wrapper = card({ free: false, soldOut: true })
      expect(wrapper.text()).toContain('Sold out')
      expect(wrapper.text()).not.toContain('0,00')
      expect(wrapper.get('.ml-auto').text()).toBe('Free')
    })

    it('prints no number for a free event that names a price', () => {
      const wrapper = card({ pricePresale: 12 })
      expect(wrapper.text()).not.toContain('12,00')
      expect(count(wrapper.text())).toBe(1)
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
      const wrapper = card(props)
      expect(wrapper.text()).not.toContain('0,00')
      expect(count(wrapper.text())).toBe(1)
    })

    it('prints the price of a paid event and no "Free"', () => {
      const wrapper = card({ free: false, pricePresale: 25 })
      expect(wrapper.get('.ml-auto').text()).toMatch(/^25,00\s€$/)
      expect(wrapper.text()).not.toContain('Free')
    })
  })
})
