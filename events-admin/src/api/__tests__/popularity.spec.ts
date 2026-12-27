import { describe, expect, it, vi } from 'vitest'

import { describeTopAct, fetchTopActs } from '../popularity'

describe('fetchTopActs', () => {
  it('asks for the range and keys each act by its event id', async () => {
    const fetchFn = vi.fn<typeof fetch>(
      async () =>
        new Response(
          JSON.stringify([
            { eventId: 7, eventSlug: 'night', artistName: 'Efdemin', listeners: 17797 },
          ]),
        ),
    )

    const acts = await fetchTopActs('2026-12-27', '2027-04-26', fetchFn)

    expect(String(fetchFn.mock.calls[0]?.[0])).toBe(
      '/api/admin/artist-popularity/events?from=2026-12-27&to=2027-04-26',
    )
    expect(acts.get(7)?.artistName).toBe('Efdemin')
  })

  it('fails on an error status', async () => {
    const fetchFn = vi.fn<typeof fetch>(async () => new Response('{}', { status: 502 }))

    await expect(fetchTopActs('2026-12-27', '2027-01-26', fetchFn)).rejects.toThrow('502')
  })
})

describe('describeTopAct', () => {
  it('names the act with its listener count', () => {
    expect(
      describeTopAct({ eventId: 1, eventSlug: 's', artistName: 'Efdemin', listeners: 17797 }),
    ).toBe('Efdemin · 17,797 listeners')
  })
})
