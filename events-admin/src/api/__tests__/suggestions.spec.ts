import { afterEach, describe, expect, it, vi } from 'vitest'

import type { AdminEvent } from '../events'
import {
  applySuggestion,
  applyToShowDates,
  cannotApply,
  fetchSuggestions,
  listItems,
  type Suggestion,
  suggestionsUrl,
} from '../suggestions'
import { json, unchangedRequest } from '@/test/fixtures'

// Every field the PUT carries holds a value, so a field the round trip drops fails a test.
const stored: AdminEvent = {
  id: 7,
  venueId: 3,
  title: 'Ash Rivers - Nova Lane',
  subtitle: 'Tour 2026',
  description: 'Einlass 19 Uhr, Beginn 20 Uhr. VVK 18 €.',
  eventType: 'OTHER',
  status: 'SCHEDULED',
  slug: '2026-10-24-ash-rivers',
  eventDate: '2026-10-24',
  doorsTime: '19:00:00',
  startTime: null,
  imageUrl: 'https://img.example/a.jpg',
  sourceUrl: 'https://venue.example/a',
  sourceId: 'venue:a',
  ticketUrl: 'https://tickets.example/a',
  facebookEventUrl: 'https://facebook.example/a',
  genre: ' Rock ',
  genreTags: ['Rock'],
  pricePresale: null,
  priceBoxOffice: 22,
  priceCurrency: 'EUR',
  priceNote: 'zzgl. Gebühren',
  soldOut: false,
  free: false,
  artists: [
    {
      artistId: 11,
      role: 'HEADLINER',
      billingOrder: 0,
      stage: 'Hall',
      setStart: null,
      setEnd: null,
      slot: null,
      slotJoin: null,
    },
  ],
  promoterIds: [5],
  pinnedFields: [],
  endDate: null,
  endTime: null,
  createdAt: null,
  updatedAt: null,
  featuredUntil: null,
  festivalId: null,
  relocatedTo: null,
  relocatedOn: null,
  spokenLanguages: ['en'],
  extraEventTypes: [],
}

function suggestion(overrides: Partial<Suggestion> = {}): Suggestion {
  return {
    id: 1,
    eventId: 7,
    eventTitle: stored.title,
    eventSlug: stored.slug,
    eventDate: stored.eventDate,
    venueName: 'Funkloch',
    field: 'startTime',
    storedValue: null,
    proposedValue: '20:00',
    evidence: 'Beginn 20 Uhr',
    confidence: 0.92,
    checkName: 'event-classification',
    model: 'claude-haiku-5-5',
    status: 'OPEN',
    createdAt: '2026-10-14T08:00:00Z',
    showEventIds: [],
    ...overrides,
  }
}

/** A fake importer: [event], two artists, and a PUT that pins what changed. */
function importer(pins: (body: Record<string, unknown>) => string[], event: AdminEvent = stored) {
  return vi.fn<typeof fetch>(async (input, init) => {
    const url = String(input)
    const method = init?.method ?? 'GET'
    if (method === 'GET' && url === '/api/admin/events/7') return json(event)
    if (method === 'GET' && url === '/api/admin/artists/11') {
      return json({ id: 11, name: 'Ash Rivers', slug: 'ash-rivers' })
    }
    if (method === 'GET' && url.startsWith('/api/admin/artists?')) {
      const name = new URL(url, 'http://x').searchParams.get('name')
      // A part-of-the-name match comes first, so only the exact one may be taken.
      const rows =
        name === 'Nova Lane'
          ? [
              { id: 20, name: 'Nova Lane Trio', slug: 'nova-lane-trio' },
              { id: 21, name: 'nova lane', slug: 'nova-lane' },
            ]
          : []
      return json({ content: rows, totalElements: rows.length })
    }
    if (method === 'POST' && url === '/api/admin/artists') {
      return json({ id: 30, name: JSON.parse(String(init?.body)).name, slug: 'x' }, 201)
    }
    if (method === 'PUT' && url === '/api/admin/events/7') {
      const body = JSON.parse(String(init?.body))
      return json({ ...event, ...body, pinnedFields: pins(body) })
    }
    if (method === 'POST' && url === '/api/admin/data-quality/suggestions/1/accept') {
      return json(suggestion({ status: 'ACCEPTED' }))
    }
    return json({ detail: `unexpected ${method} ${url}` }, 404)
  })
}

function putBody(fetchFn: ReturnType<typeof importer>) {
  const puts = fetchFn.mock.calls.filter(([, init]) => init?.method === 'PUT')
  expect(puts).toHaveLength(1)
  return JSON.parse(String(puts[0]![1]!.body))
}

function calls(fetchFn: ReturnType<typeof importer>) {
  return fetchFn.mock.calls.map(([input, init]) => `${init?.method ?? 'GET'} ${String(input)}`)
}

afterEach(() => vi.restoreAllMocks())

describe('suggestionsUrl', () => {
  it('asks for the open suggestions of one page, and the check when one is picked', () => {
    expect(suggestionsUrl({})).toBe(
      '/api/admin/data-quality/suggestions?status=OPEN&page=0&size=20',
    )
    expect(suggestionsUrl({ page: 2, checkName: 'event-classification' })).toBe(
      '/api/admin/data-quality/suggestions?status=OPEN&page=2&size=20&checkName=event-classification',
    )
  })

  it('reports the status and the detail of a refused list', async () => {
    const fetchFn = vi.fn<typeof fetch>(async () => json({ detail: 'Unknown status' }, 400))
    await expect(fetchSuggestions({}, fetchFn)).rejects.toThrow('HTTP 400 — Unknown status')
  })
})

describe('cannotApply', () => {
  it('accepts features and the fields the PUT takes, and nothing else', () => {
    expect(cannotApply('genre')).toContain('cannot apply')
    for (const field of [
      'features',
      'eventType',
      'extraEventTypes',
      'artists',
      'startTime',
      'doorsTime',
      'pricePresale',
      'priceBoxOffice',
    ]) {
      expect(cannotApply(field)).toBeNull()
    }
  })

  it('reads an empty list value as none', () => {
    expect(listItems('')).toEqual([])
    expect(listItems('Ash Rivers; Nova Lane')).toEqual(['Ash Rivers', 'Nova Lane'])
  })
})

describe('applySuggestion', () => {
  it('PUTs the event with only the proposed field changed, then accepts', async () => {
    const fetchFn = importer(() => ['startTime'])

    const saved = await applySuggestion(suggestion(), fetchFn)

    expect(putBody(fetchFn)).toEqual({ ...unchangedRequest(stored), startTime: '20:00' })
    expect((saved as AdminEvent).pinnedFields).toContain('startTime')
    expect(calls(fetchFn).slice(-1)[0]).toBe('POST /api/admin/data-quality/suggestions/1/accept')
  })

  it('sets and pins a doors time, and refuses a malformed one without a PUT', async () => {
    const doors = suggestion({ field: 'doorsTime', proposedValue: '19:00' })
    const fetchFn = importer(() => ['doorsTime'], { ...stored, doorsTime: null })

    const saved = await applySuggestion(doors, fetchFn)

    expect(putBody(fetchFn).doorsTime).toBe('19:00')
    expect(putBody(fetchFn).startTime).toBe(stored.startTime)
    expect((saved as AdminEvent).pinnedFields).toContain('doorsTime')
    expect(calls(fetchFn).slice(-1)[0]).toBe('POST /api/admin/data-quality/suggestions/1/accept')

    const malformed = importer(() => ['doorsTime'])
    await expect(applySuggestion({ ...doors, proposedValue: '7 pm' }, malformed)).rejects.toThrow(
      'is no time',
    )
    expect(calls(malformed).some((c) => c.startsWith('PUT'))).toBe(false)
  })

  it('sends a price as a number and a type as a type', async () => {
    const price = importer(() => ['pricePresale'])
    await applySuggestion(suggestion({ field: 'pricePresale', proposedValue: '18.00' }), price)
    expect(putBody(price).pricePresale).toBe(18)

    const type = importer(() => ['eventType'])
    await applySuggestion(suggestion({ field: 'eventType', proposedValue: 'CONCERT' }), type)
    expect(putBody(type).eventType).toBe('CONCERT')
  })

  it('PUTs the full set of extra types, which pins them, then accepts', async () => {
    const fetchFn = importer(() => ['extraEventTypes'], { ...stored, extraEventTypes: ['READING'] })

    const saved = await applySuggestion(
      suggestion({
        field: 'extraEventTypes',
        storedValue: 'READING',
        proposedValue: 'COMEDY; READING',
      }),
      fetchFn,
    )

    expect(putBody(fetchFn)).toEqual({
      ...unchangedRequest(stored),
      extraEventTypes: ['COMEDY', 'READING'],
    })
    expect((saved as AdminEvent).pinnedFields).toContain('extraEventTypes')
    expect(calls(fetchFn).slice(-1)[0]).toBe('POST /api/admin/data-quality/suggestions/1/accept')
  })

  it('refuses extra types without a PUT when the stored set changed, or a type is unknown', async () => {
    const extra = suggestion({
      field: 'extraEventTypes',
      storedValue: null,
      proposedValue: 'COMEDY',
    })

    const changed = importer(() => ['extraEventTypes'], { ...stored, extraEventTypes: ['READING'] })
    await expect(applySuggestion(extra, changed)).rejects.toThrow('changed since the check ran')
    expect(calls(changed).some((c) => c.startsWith('PUT'))).toBe(false)

    const unknown = importer(() => ['extraEventTypes'])
    await expect(applySuggestion({ ...extra, proposedValue: 'STANDUP' }, unknown)).rejects.toThrow(
      'is no event type',
    )
    expect(calls(unknown).some((c) => c.startsWith('PUT'))).toBe(false)
  })

  it('keeps a billed act, takes the exact name match, and creates an unknown act', async () => {
    const fetchFn = importer(() => ['lineup'])

    await applySuggestion(
      suggestion({ field: 'artists', proposedValue: 'Ash Rivers; Nova Lane; Mira Kett' }),
      fetchFn,
    )

    expect(putBody(fetchFn).artists).toEqual([
      { artistId: 11, role: 'HEADLINER', billingOrder: 0, stage: 'Hall' },
      { artistId: 21, role: 'SUPPORT', billingOrder: 1, stage: null },
      { artistId: 30, role: 'SUPPORT', billingOrder: 2, stage: null },
    ])
    expect(calls(fetchFn)).toContain('POST /api/admin/artists')
  })

  it.each([
    ['PARTY', ['DJ', 'DJ']],
    ['CONCERT', ['HEADLINER', 'SUPPORT']],
  ] as const)('gives the new acts of a %s the roles %j', async (eventType, roles) => {
    const fetchFn = importer(() => ['lineup'], { ...stored, eventType })

    await applySuggestion(
      suggestion({ field: 'artists', proposedValue: 'Nova Lane; Mira Kett' }),
      fetchFn,
    )

    expect(putBody(fetchFn).artists).toEqual([
      { artistId: 21, role: roles[0], billingOrder: 0, stage: null },
      { artistId: 30, role: roles[1], billingOrder: 1, stage: null },
    ])
  })

  it('keeps the role of an act a party already bills', async () => {
    const fetchFn = importer(() => ['lineup'], {
      ...stored,
      eventType: 'PARTY',
      artists: [
        {
          artistId: 11,
          role: 'LIVE',
          billingOrder: 0,
          stage: 'Hall',
          setStart: null,
          setEnd: null,
          slot: null,
          slotJoin: null,
        },
      ],
    })

    await applySuggestion(
      suggestion({ field: 'artists', proposedValue: 'Nova Lane; Ash Rivers' }),
      fetchFn,
    )

    expect(putBody(fetchFn).artists).toEqual([
      { artistId: 21, role: 'DJ', billingOrder: 0, stage: null },
      { artistId: 11, role: 'LIVE', billingOrder: 1, stage: 'Hall' },
    ])
  })

  it('empties the lineup for an empty artists value', async () => {
    const fetchFn = importer(() => ['lineup'])
    await applySuggestion(suggestion({ field: 'artists', proposedValue: '' }), fetchFn)
    expect(putBody(fetchFn).artists).toEqual([])
  })

  it('leaves the suggestion open when the PUT pins nothing', async () => {
    const fetchFn = importer(() => [])

    await expect(applySuggestion(suggestion(), fetchFn)).rejects.toThrow('pinned no "startTime"')
    expect(calls(fetchFn).some((c) => c.endsWith('/accept'))).toBe(false)
  })

  it('refuses a malformed time without a PUT', async () => {
    const fetchFn = importer(() => ['startTime'])
    await expect(applySuggestion(suggestion({ proposedValue: '8 pm' }), fetchFn)).rejects.toThrow(
      'is no time',
    )
    expect(calls(fetchFn).some((c) => c.startsWith('PUT'))).toBe(false)
  })
})

describe('applyToShowDates', () => {
  /** Event 8 holds the stored value, 9 another one, 10 cannot be read, and 12 bills Ash Rivers. */
  function showImporter() {
    const events: Record<string, AdminEvent> = {
      '8': { ...stored, id: 8 },
      '9': { ...stored, id: 9, startTime: '19:00:00' },
      '12': { ...stored, id: 12 },
    }
    return vi.fn<typeof fetch>(async (input, init) => {
      const url = String(input)
      const method = init?.method ?? 'GET'
      const id = url.match(/^\/api\/admin\/events\/(\d+)$/)?.[1]
      const event = id ? events[id] : undefined
      if (method === 'GET' && event) return json(event)
      if (method === 'GET' && url === '/api/admin/artists/11') {
        return json({ id: 11, name: 'Ash Rivers', slug: 'ash-rivers' })
      }
      if (method === 'PUT' && event) {
        const body = JSON.parse(String(init?.body))
        return json({ ...event, ...body, pinnedFields: ['startTime', 'doorsTime', 'lineup'] })
      }
      return json({ detail: `unexpected ${method} ${url}` }, 404)
    })
  }

  it('saves the dates that hold the stored value, skips the rest, and accepts nothing', async () => {
    const fetchFn = showImporter()

    const result = await applyToShowDates(suggestion({ showEventIds: [8, 9, 10] }), fetchFn)

    expect(result).toEqual({ saved: 1, skipped: 2 })
    const writes = calls(fetchFn).filter((c) => !c.startsWith('GET'))
    expect(writes).toEqual(['PUT /api/admin/events/8'])
  })

  it('saves a doors time only on the dates that hold the stored doors time', async () => {
    const doors = suggestion({ field: 'doorsTime', proposedValue: '18:30', showEventIds: [8] })

    expect(await applyToShowDates({ ...doors, storedValue: '19:00' }, showImporter())).toEqual({
      saved: 1,
      skipped: 0,
    })
    expect(await applyToShowDates(doors, showImporter())).toEqual({ saved: 0, skipped: 1 })
  })

  it('compares a lineup by the names of its acts', async () => {
    const fetchFn = showImporter()
    const artists = suggestion({
      field: 'artists',
      storedValue: 'Ash Rivers',
      proposedValue: 'Ash Rivers',
      showEventIds: [12],
    })

    expect(await applyToShowDates(artists, fetchFn)).toEqual({ saved: 1, skipped: 0 })
    expect(
      await applyToShowDates({ ...artists, storedValue: 'Nova Lane' }, showImporter()),
    ).toEqual({ saved: 0, skipped: 1 })
  })
})

describe('applySuggestion for features', () => {
  /** A fake importer whose event holds [stored] features. */
  function featureImporter(stored: string[]) {
    return vi.fn<typeof fetch>(async (input, init) => {
      const url = String(input)
      const method = init?.method ?? 'GET'
      if (url === '/api/admin/events/7/features') {
        const slugs = method === 'PUT' ? JSON.parse(String(init?.body)).features : stored
        const entries = slugs.map((feature: string) => ({ feature, phrase: '' }))
        return json({ eventId: 7, features: entries, uncertain: [], pinned: method === 'PUT' })
      }
      if (method === 'POST' && url === '/api/admin/data-quality/suggestions/1/accept') {
        return json(suggestion({ field: 'features', status: 'ACCEPTED' }))
      }
      return json({ detail: `unexpected ${method} ${url}` }, 404)
    })
  }

  function features(overrides: Partial<Suggestion>) {
    return suggestion({ field: 'features', storedValue: 'queer', ...overrides })
  }

  it('PUTs the proposed set, then accepts', async () => {
    const fetchFn = featureImporter(['queer'])

    await applySuggestion(features({ proposedValue: 'flinta-only; queer' }), fetchFn)

    expect(calls(fetchFn)).toEqual([
      'GET /api/admin/events/7/features',
      'PUT /api/admin/events/7/features',
      'POST /api/admin/data-quality/suggestions/1/accept',
    ])
    const put = fetchFn.mock.calls.find(([, init]) => init?.method === 'PUT')!
    expect(JSON.parse(String(put[1]!.body))).toEqual({ features: ['flinta-only', 'queer'] })
  })

  it('reads a null stored value as no features', async () => {
    const fetchFn = featureImporter([])
    await applySuggestion(features({ storedValue: null, proposedValue: 'open-end' }), fetchFn)
    expect(calls(fetchFn).slice(-1)[0]).toBe('POST /api/admin/data-quality/suggestions/1/accept')
  })

  it('leaves the suggestion open when the stored features changed', async () => {
    const fetchFn = featureImporter(['queer', 'day-party'])

    await expect(
      applySuggestion(features({ proposedValue: 'flinta-only; queer' }), fetchFn),
    ).rejects.toThrow('changed since the check ran')
    expect(calls(fetchFn)).toEqual(['GET /api/admin/events/7/features'])
  })

  it('refuses an unknown slug before it writes', async () => {
    const fetchFn = featureImporter(['queer'])

    await expect(
      applySuggestion(features({ proposedValue: 'queer; darkroom' }), fetchFn),
    ).rejects.toThrow('"darkroom" is no event feature')
    expect(calls(fetchFn).some((c) => !c.startsWith('GET'))).toBe(false)
  })
})
