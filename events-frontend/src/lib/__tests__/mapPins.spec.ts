import { describe, expect, it } from 'vitest'

import type { EventSummary, VenueSummary } from '@/api/types'
import {
  coreBounds,
  eventPlace,
  groupByVenue,
  nearby,
  overlapGroups,
  radiusFromQuery,
  radiusQuery,
  strongestRsvp,
  venuePin,
} from '@/lib/mapPins'
import { eventSummary, venueSummary } from '@/test/fixtures'

const ASTRA = venueSummary({
  slug: 'astra',
  name: 'Astra',
  latitude: 52.507242,
  longitude: 13.451803,
})
const LIDO = venueSummary({ slug: 'lido', name: 'Lido', latitude: 52.499, longitude: 13.444 })
const NOWHERE = venueSummary({ slug: 'nowhere', name: 'Nowhere', latitude: null, longitude: null })

function event(slug: string, venue: VenueSummary): EventSummary {
  return eventSummary({ slug, title: slug, eventDate: '2026-10-01', venue })
}

describe('groupByVenue', () => {
  it('puts the busiest venue first, then sorts by name', () => {
    const groups = groupByVenue([
      event('a', LIDO),
      event('b', ASTRA),
      event('c', LIDO),
      event('d', { ...ASTRA, slug: 'zukunft', name: 'Zukunft' }),
    ])
    expect(groups.map((group) => [group.venue.slug, group.events.length])).toEqual([
      ['lido', 2],
      ['astra', 1],
      ['zukunft', 1],
    ])
  })

  it('leaves out a venue without a coordinate, which cannot be pinned', () => {
    expect(groupByVenue([event('a', NOWHERE), event('b', ASTRA)]).map((g) => g.venue.slug)).toEqual(
      ['astra'],
    )
  })

  it('keeps a coordinate of zero, which is a value and not a missing one', () => {
    const zero = { ...ASTRA, latitude: 0, longitude: 0 }
    expect(groupByVenue([event('a', zero)])).toHaveLength(1)
  })
})

describe('eventPlace', () => {
  const movedTo = {
    venueName: 'Astra Kulturhaus',
    venueSlug: 'astra',
    eventSlug: null,
    address: 'Revaler Str. 99',
    city: 'Berlin',
    latitude: 52.507242,
    longitude: 13.451803,
  }

  it('is the venue of a night that did not move', () => {
    expect(eventPlace(event('a', LIDO))).toBe(LIDO)
  })

  it('is the house a relocated night moved to, when we list it', () => {
    expect(eventPlace({ ...event('a', LIDO), status: 'RELOCATED', movedTo })).toEqual({
      slug: 'astra',
      name: 'Astra Kulturhaus',
      address: 'Revaler Str. 99',
      city: 'Berlin',
      latitude: 52.507242,
      longitude: 13.451803,
    })
  })

  it('is nothing for a relocated night whose new house we do not list', () => {
    expect(eventPlace({ ...event('a', LIDO), status: 'RELOCATED' })).toBeUndefined()
  })

  it('pins a relocated night at its new house, and leaves out one we cannot place', () => {
    const groups = groupByVenue([
      { ...event('moved', LIDO), status: 'RELOCATED', movedTo },
      { ...event('unknown', LIDO), status: 'RELOCATED', relocatedTo: 'rbb Sendesaal' },
      event('b', ASTRA),
    ])
    expect(groups.map((g) => [g.venue.slug, g.events.map((e) => e.slug)])).toEqual([
      ['astra', ['moved', 'b']],
    ])
  })
})

describe('venuePin', () => {
  it('carries the venue name, and the label and the badge the view chose', () => {
    expect(venuePin(ASTRA, 'Astra: 3 events', '3')).toEqual({
      slug: 'astra',
      latitude: 52.507242,
      longitude: 13.451803,
      name: 'Astra',
      label: 'Astra: 3 events',
      badge: '3',
    })
  })

  it('is null for a venue without a coordinate', () => {
    expect(venuePin(NOWHERE, 'Nowhere')).toBeNull()
  })
})

describe('nearby', () => {
  // Astra and Lido are about 1.06 km apart in Friedrichshain-Kreuzberg; the origin sits on Lido.
  const origin = { latitude: LIDO.latitude!, longitude: LIDO.longitude! }

  it('keeps the venues within the radius, nearest first, with the distance', () => {
    const groups = groupByVenue([event('a', ASTRA), event('b', LIDO)])
    const result = nearby(groups, origin, 2)
    expect(result.map((group) => group.venue.slug)).toEqual(['lido', 'astra'])
    expect(result[0]!.distanceKm).toBe(0)
    expect(result[1]!.distanceKm).toBeCloseTo(1.06, 2)
  })

  it('leaves out a venue beyond the radius', () => {
    const groups = groupByVenue([event('a', ASTRA), event('b', LIDO)])
    expect(nearby(groups, origin, 1).map((group) => group.venue.slug)).toEqual(['lido'])
  })

  it('takes bare venues too, and drops one without a coordinate', () => {
    const venues = [ASTRA, NOWHERE, LIDO].map((venue) => ({ venue }))
    expect(nearby(venues, origin, 2).map((item) => item.venue.slug)).toEqual(['lido', 'astra'])
  })
})

describe('radiusFromQuery', () => {
  it('keeps an offered radius and falls back to the default for anything else', () => {
    expect(radiusFromQuery('5')).toBe(5)
    expect(radiusFromQuery('3')).toBe(2)
    expect(radiusFromQuery('')).toBe(2)
  })
})

describe('radiusQuery', () => {
  it('leaves the default radius out of the URL and writes any other', () => {
    expect(radiusQuery(2)).toBeUndefined()
    expect(radiusQuery(5)).toBe('5')
    expect(radiusFromQuery(radiusQuery(1) ?? '')).toBe(1)
  })
})

describe('overlapGroups', () => {
  it('groups points within the radius of the first free one, and leaves the rest alone', () => {
    const points = [
      { x: 0, y: 0 },
      { x: 100, y: 0 },
      { x: 0, y: 20 },
      { x: 0, y: 0 },
    ]
    expect(overlapGroups(points, 24)).toEqual([[0, 2, 3], [1]])
  })

  it('measures from the seed, so a chain of near points does not merge across a street', () => {
    const points = [
      { x: 0, y: 0 },
      { x: 20, y: 0 },
      { x: 40, y: 0 },
    ]
    expect(overlapGroups(points, 24)).toEqual([[0, 1], [2]])
  })

  it('keeps every point on its own when none overlap', () => {
    expect(
      overlapGroups(
        [
          { x: 0, y: 0 },
          { x: 30, y: 0 },
        ],
        24,
      ),
    ).toEqual([[0], [1]])
  })
})

describe('coreBounds', () => {
  const at = (longitude: number, latitude: number) => ({ longitude, latitude })

  it('frames every pin when there are few', () => {
    expect(coreBounds([at(13.4, 52.5), at(13.2, 52.75), at(13.5, 52.4)])).toEqual([
      [13.2, 52.4],
      [13.5, 52.75],
    ])
  })

  it('leaves the outliers of many pins outside the frame', () => {
    const city = Array.from({ length: 18 }, (_, i) => at((1330 + i) / 100, (5245 + i) / 100))
    // Oranienburg in the north, Potsdam in the south-west.
    const pins = [...city, at(13.24, 52.75), at(13.06, 52.39)]
    expect(coreBounds(pins)).toEqual([
      [13.24, 52.45],
      [13.46, 52.62],
    ])
  })

  it('has no frame without pins', () => {
    expect(coreBounds([])).toBeNull()
  })
})

describe('strongestRsvp', () => {
  it('prefers Going over Interested, and has none without a plan', () => {
    expect(strongestRsvp(['interested', undefined, 'going'])).toBe('going')
    expect(strongestRsvp([undefined, 'interested'])).toBe('interested')
    expect(strongestRsvp([undefined])).toBeUndefined()
    expect(strongestRsvp([])).toBeUndefined()
  })

  it('reaches the pin through venuePin', () => {
    const venue = { slug: 'kater', name: 'Kater Blau', latitude: 52.5, longitude: 13.4 }
    expect(venuePin(venue, 'Kater Blau', '', { rsvp: 'going' })?.rsvp).toBe('going')
  })
})
