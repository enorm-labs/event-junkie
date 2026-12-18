import { afterEach, describe, expect, it, vi } from 'vitest'

import type { EventSummary } from '@/api/types'
import { spansDays, toCalendarInput } from '@/lib/calendarEvent'

function summary(overrides: Partial<EventSummary>): EventSummary {
  return {
    id: 1,
    slug: 'astra-night',
    title: 'Astra Night',
    eventType: 'CONCERT',
    status: 'SCHEDULED',
    eventDate: '2026-09-18',
    venue: { id: 1, slug: 'astra', name: 'Astra', city: 'Berlin' },
    ...overrides,
  } as EventSummary
}

/** The calendar as a German visitor sees it: every link carries the page's locale. */
const toInput = (event: EventSummary) => toCalendarInput(event, (path) => `/de${path}`)

describe('toCalendarInput', () => {
  afterEach(() => vi.useRealTimers())

  it('maps a single day with a start to a timed entry without an end', () => {
    const input = toInput(summary({ startTime: '20:00:00' }))
    expect(input.start).toBe('2026-09-18T20:00:00')
    expect(input).not.toHaveProperty('end')
    expect(input.url).toBe('/de/events/astra-night')
    expect(input.extendedProps).toEqual({
      slug: 'astra-night',
      venue: 'Astra',
      eventType: 'CONCERT',
      multiDay: 0,
    })
  })

  it('starts at the doors time when the venue publishes no start', () => {
    expect(toInput(summary({ doorsTime: '20:00:00' })).start).toBe('2026-09-18T20:00:00')
    const block = toInput(
      summary({ doorsTime: '20:00:00', endDate: '2026-09-18', endTime: '23:00:00' }),
    )
    expect(block.start).toBe('2026-09-18T20:00:00')
    expect(block.end).toBe('2026-09-18T23:00:00')
    expect(toInput(summary({ startTime: '21:00:00', doorsTime: '20:00:00' })).start).toBe(
      '2026-09-18T21:00:00',
    )
  })

  it('falls back to the assumed slot last, and marks only that start as estimated', () => {
    const assumed = toInput(summary({ assumedStartTime: '20:00:00' }))
    expect(assumed.start).toBe('2026-09-18T20:00:00')
    expect(assumed.extendedProps).toEqual({
      slug: 'astra-night',
      venue: 'Astra',
      eventType: 'CONCERT',
      multiDay: 0,
      estimated: true,
    })
    const doors = toInput(summary({ doorsTime: '19:00:00', assumedStartTime: '20:00:00' }))
    expect(doors.start).toBe('2026-09-18T19:00:00')
    expect(doors.extendedProps).not.toHaveProperty('estimated')
  })

  it('keeps a run without times all-day, with no guessed hour on its bar', () => {
    const run = toInput(
      summary({ eventType: 'EXHIBITION', endDate: '2026-10-31', assumedStartTime: '09:00:00' }),
    )
    expect(run.start).toBe('2026-09-18')
    expect(run.end).toBe('2026-11-01')
    expect(run.extendedProps).not.toHaveProperty('estimated')
  })

  it('maps a timeless single day to an all-day entry', () => {
    const input = toInput(summary({}))
    expect(input.start).toBe('2026-09-18')
    expect(input).not.toHaveProperty('end')
  })

  it('ends a timed event at its stated end, on the same day or the next', () => {
    const sameDay = toInput(
      summary({ startTime: '19:00:00', endDate: '2026-09-18', endTime: '22:00:00' }),
    )
    expect(sameDay.end).toBe('2026-09-18T22:00:00')

    const overnight = toInput(
      summary({ startTime: '23:00:00', endDate: '2026-09-19', endTime: '06:00:00' }),
    )
    expect(overnight.start).toBe('2026-09-18T23:00:00')
    expect(overnight.end).toBe('2026-09-19T06:00:00')
  })

  it('draws a run without times as an all-day bar through its closing day', () => {
    // FullCalendar's all-day `end` is exclusive, so the closing day needs the day after it.
    const run = toInput(summary({ eventType: 'EXHIBITION', endDate: '2026-10-31' }))
    expect(run.start).toBe('2026-09-18')
    expect(run.end).toBe('2026-11-01')
  })

  it('keeps a run with a start but no end time all-day, so the bar covers every day', () => {
    const run = toInput(summary({ startTime: '10:00:00', endDate: '2026-09-20' }))
    expect(run.start).toBe('2026-09-18T10:00:00')
    expect(run.end).toBe('2026-09-21')
  })

  it('marks what is on now live, and a run past once it has closed', () => {
    // 14:00 in Berlin on Friday 25 September.
    vi.useFakeTimers()
    vi.setSystemTime(new Date('2026-09-25T12:00:00Z'))
    expect(toInput(summary({ eventDate: '2026-09-24', endDate: '2026-09-27' })).className).toBe(
      'fc-event-live',
    )
    expect(toInput(summary({ endDate: '2026-09-20' })).className).toBe('fc-event-past')
    expect(toInput(summary({ eventDate: '2026-09-25', startTime: '12:00:00' })).className).toBe(
      'fc-event-live',
    )
    expect(
      toInput(summary({ eventDate: '2026-09-25', startTime: '20:00:00' })).className,
    ).toBeUndefined()
    expect(toInput(summary({ eventDate: '2026-09-30' })).className).toBeUndefined()
  })

  it('gives a run of weeks no live mark', () => {
    vi.useFakeTimers()
    vi.setSystemTime(new Date('2026-09-25T12:00:00Z'))
    expect(toInput(summary({ endDate: '2026-10-31' })).className).toBeUndefined()
  })
})

/** A bar is ordered after the day's own events, so what counts as a bar must match the drawing (#4655). */
describe('spansDays', () => {
  const day = { eventDate: '2026-11-07' }

  it('is false for a single day', () => {
    expect(spansDays({ ...day, endDate: null, endTime: null })).toBe(false)
    expect(spansDays({ ...day, endDate: '2026-11-07', endTime: '23:00:00' })).toBe(false)
  })

  it('is false for a night that ends before 09:00 the next morning', () => {
    expect(spansDays({ ...day, endDate: '2026-11-08', endTime: '06:00:00' })).toBe(false)
  })

  it('is true for a weekender, an exhibition and an all-day run', () => {
    expect(spansDays({ ...day, endDate: '2026-11-08', endTime: '14:00:00' })).toBe(true)
    expect(spansDays({ ...day, endDate: '2026-12-06', endTime: '18:00:00' })).toBe(true)
    expect(spansDays({ ...day, endDate: '2026-11-08', endTime: null })).toBe(true)
  })
})
