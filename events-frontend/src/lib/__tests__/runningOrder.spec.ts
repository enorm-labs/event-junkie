import { describe, expect, it } from 'vitest'

import type { LineupEntry } from '@/api/types'
import { foldFloors, runningOrder, setStates, slotRows } from '@/lib/runningOrder'
import { artistSummary, lineupEntry } from '@/test/fixtures'

function entry(
  name: string,
  stage: string | null,
  setStart?: string,
  setEnd?: string,
): LineupEntry {
  return lineupEntry({
    artist: artistSummary({ name, slug: name.toLowerCase() }),
    role: 'DJ',
    billingOrder: 0,
    stage,
    setStart,
    setEnd,
  })
}

describe('runningOrder', () => {
  it('is null for a lineup without a single set time', () => {
    expect(runningOrder([entry('A', 'Berghain'), entry('B', null)])).toBeNull()
  })

  it('groups by floor in lineup order and sorts each floor by start, untimed sets last', () => {
    const floors = runningOrder([
      entry('Late', 'Berghain', '2026-09-27T04:30:00+02:00', '2026-09-27T08:30:00+02:00'),
      entry('Bar', 'Panorama Bar', '2026-09-26T23:59:00+02:00'),
      entry('Unscheduled', 'Berghain'),
      entry('Opener', 'Berghain', '2026-09-26T23:59:00+02:00', '2026-09-27T04:30:00+02:00'),
    ])!

    expect(floors.map((floor) => floor.stage)).toEqual(['Berghain', 'Panorama Bar'])
    expect(floors[0]!.sets.map((set) => set.entry.artist?.name)).toEqual([
      'Opener',
      'Late',
      'Unscheduled',
    ])
    expect(floors[0]!.sets[0]).toMatchObject({ start: '23:59', end: '04:30' })
    expect(floors[1]!.sets[0]).toMatchObject({ start: '23:59', end: null })
  })

  it("keeps the venue's clock, whatever the offset", () => {
    const floors = runningOrder([entry('Winter', null, '2026-12-05T23:00:00+01:00')])!
    expect(floors[0]!.sets[0]!.start).toBe('23:00')
  })

  it('gives no day on a one-night bill, even past midnight', () => {
    const floors = runningOrder([
      entry('A', null, '2026-09-24T22:00:00+02:00'),
      entry('B', null, '2026-09-25T02:30:00+02:00'),
    ])!
    expect(floors[0]!.sets.map((set) => set.day)).toEqual([null, null])
  })

  it('gives each set its calendar day on a bill that runs for days', () => {
    const floors = runningOrder([
      entry('Sat', 'Berghain', '2026-09-26T23:59:00+02:00'),
      entry('Sat late', 'Berghain', '2026-09-27T04:30:00+02:00'),
      entry('Sun', 'Berghain', '2026-09-27T08:30:00+02:00'),
      entry('Sun late', 'Berghain', '2026-09-28T00:30:00+02:00'),
    ])!
    expect(floors[0]!.sets.map((set) => set.day)).toEqual([
      '2026-09-26',
      '2026-09-27',
      '2026-09-27',
      '2026-09-28',
    ])
  })

  it('gives a 01:00 opening its own day, not the day before', () => {
    const floors = runningOrder([
      entry('Opener', 'Main', '2027-01-01T01:00:00+01:00'),
      entry('Noon', 'Main', '2027-01-01T12:00:00+01:00'),
      entry('Late', 'Main', '2027-01-02T02:30:00+01:00'),
      entry('Untimed', 'Main'),
    ])!
    expect(floors[0]!.sets.map((set) => set.day)).toEqual([
      '2027-01-01',
      '2027-01-01',
      '2027-01-02',
      null,
    ])
  })
})

describe('foldFloors', () => {
  /** One floor per size, a set an hour from 12:00, named `<floor><number>`. */
  const bill = (...sizes: number[]) =>
    runningOrder(
      sizes.flatMap((size, floor) =>
        Array.from({ length: size }, (_, index) =>
          entry(`${floor}-${index}`, `Floor ${floor}`, `2026-09-26T${12 + index}:00:00+02:00`),
        ),
      ),
    )!
  const shown = (floors: ReturnType<typeof bill>, time?: string) =>
    foldFloors(
      floors,
      8,
      time ? setStates(floors, Date.parse(`2026-09-26T${time}:00+02:00`)) : null,
    ).map((floor) => floor.sets.map((set) => set.entry.artist?.name))

  it('deals the sets round the floors', () => {
    expect(shown(bill(5, 5, 5, 5))).toEqual([
      ['0-0', '0-1'],
      ['1-0', '1-1'],
      ['2-0', '2-1'],
      ['3-0', '3-1'],
    ])
  })

  it("gives a short floor's share to the longer ones, and one floor all of them", () => {
    expect(shown(bill(10, 1, 10)).map((sets) => sets.length)).toEqual([4, 1, 3])
    expect(shown(bill(11)).map((sets) => sets.length)).toEqual([8])
  })

  it('shows one set of each floor when there are more floors than sets to deal', () => {
    expect(shown(bill(2, 2, 2, 2, 2, 2, 2, 2, 2)).map((sets) => sets.length)).toEqual(
      Array(9).fill(1),
    )
  })

  it('starts a floor at the set playing now, and fills up from before near its end', () => {
    expect(shown(bill(8, 4, 2, 8), '15:30')).toEqual([
      ['0-3', '0-4'],
      ['1-2', '1-3'],
      ['2-0', '2-1'],
      ['3-3', '3-4'],
    ])
  })

  it('shows the last sets of a floor that is over', () => {
    const floors = runningOrder([
      entry('A', 'Bar', '2026-09-26T12:00:00+02:00', '2026-09-26T13:00:00+02:00'),
      entry('B', 'Bar', '2026-09-26T13:00:00+02:00', '2026-09-26T14:00:00+02:00'),
      ...Array.from({ length: 9 }, (_, index) =>
        entry(`M${index}`, 'Main', `2026-09-26T${12 + index}:00:00+02:00`),
      ),
    ])!
    const folded = foldFloors(floors, 3, setStates(floors, Date.parse('2026-09-26T16:30:00+02:00')))
    expect(folded.map((floor) => floor.sets.map((set) => set.entry.artist?.name))).toEqual([
      ['A', 'B'],
      ['M4'],
    ])
  })
})

describe('setStates', () => {
  const at = (iso: string) => Date.parse(iso)
  const names = (floors: ReturnType<typeof runningOrder>, now: number) => {
    const states = setStates(floors!, now)
    return Object.fromEntries(
      floors!.flatMap((floor) =>
        floor.sets.map((set) => [set.entry.artist?.name, states.get(set) ?? null]),
      ),
    )
  }

  it('marks the set playing now live, the earlier ones past and the later ones upcoming', () => {
    const floors = runningOrder([
      entry('Opener', 'Berghain', '2026-09-26T23:59:00+02:00', '2026-09-27T04:30:00+02:00'),
      entry('Peak', 'Berghain', '2026-09-27T04:30:00+02:00', '2026-09-27T08:30:00+02:00'),
      entry('Closer', 'Berghain', '2026-09-27T08:30:00+02:00', '2026-09-27T12:00:00+02:00'),
      entry('Untimed', 'Berghain'),
    ])

    expect(names(floors, at('2026-09-27T05:00:00+02:00'))).toEqual({
      Opener: 'past',
      Peak: 'live',
      Closer: 'upcoming',
      Untimed: null,
    })
  })

  it('ends a set at its end time even before the next one starts', () => {
    const floors = runningOrder([
      entry('A', null, '2026-09-26T20:00:00+02:00', '2026-09-26T20:45:00+02:00'),
      entry('B', null, '2026-09-26T21:30:00+02:00', '2026-09-26T22:30:00+02:00'),
    ])

    expect(names(floors, at('2026-09-26T21:00:00+02:00'))).toEqual({ A: 'past', B: 'upcoming' })
  })

  it('runs a set without an end until the next later start on its floor', () => {
    const floors = runningOrder([
      entry('A', null, '2026-09-26T20:00:00+02:00'),
      entry('B', null, '2026-09-26T20:00:00+02:00'),
      entry('C', null, '2026-09-26T21:00:00+02:00'),
    ])

    expect(names(floors, at('2026-09-26T20:30:00+02:00'))).toEqual({
      A: 'live',
      B: 'live',
      C: 'upcoming',
    })
    expect(names(floors, at('2026-09-26T21:00:00+02:00'))).toEqual({
      A: 'past',
      B: 'past',
      C: 'live',
    })
  })

  it('ends a set without an end after six hours, when its floor closes until the next night', () => {
    const floors = runningOrder([
      entry('Closing', 'Extra', '2027-01-01T04:30:00+01:00'),
      entry('Next night', 'Extra', '2027-01-01T23:59:00+01:00'),
    ])

    expect(names(floors, at('2027-01-01T10:29:00+01:00'))).toMatchObject({ Closing: 'live' })
    expect(names(floors, at('2027-01-01T10:30:00+01:00'))).toEqual({
      Closing: 'past',
      'Next night': 'upcoming',
    })
  })

  it('ends the last set of a floor after six hours too', () => {
    const floors = runningOrder([entry('Last', null, '2026-09-26T23:00:00+02:00')])

    expect(names(floors, at('2026-09-27T04:59:00+02:00'))).toEqual({ Last: 'live' })
    expect(names(floors, at('2026-09-27T05:00:00+02:00'))).toEqual({ Last: 'past' })
  })

  it('keeps a set live for as long as the venue states', () => {
    const floors = runningOrder([
      entry('Long', null, '2026-09-26T23:00:00+02:00', '2026-09-27T09:00:00+02:00'),
    ])

    expect(names(floors, at('2026-09-27T08:00:00+02:00'))).toEqual({ Long: 'live' })
  })

  it('reads each floor on its own clock', () => {
    const floors = runningOrder([
      entry('Main', 'Berghain', '2026-09-26T23:59:00+02:00', '2026-09-27T04:30:00+02:00'),
      entry('Bar', 'Panorama Bar', '2026-09-27T02:00:00+02:00'),
      entry('Bar late', 'Panorama Bar', '2026-09-27T06:00:00+02:00'),
    ])

    expect(names(floors, at('2026-09-27T03:00:00+02:00'))).toEqual({
      Main: 'live',
      Bar: 'live',
      'Bar late': 'upcoming',
    })
  })
})

describe('slotRows', () => {
  const dj = (name: string, slot?: number): LineupEntry => ({ ...entry(name, null), slot })

  it('joins the consecutive entries of one b2b slot into a row', () => {
    const rows = slotRows([dj('A', 1), dj('B', 1), dj('C'), dj('D', 2), dj('E', 2), dj('F', 2)])

    expect(rows.map((row) => row.map((e) => e.artist?.name))).toEqual([
      ['A', 'B'],
      ['C'],
      ['D', 'E', 'F'],
    ])
  })

  it('keeps two slots apart, and an entry without a slot alone', () => {
    expect(slotRows([dj('A', 1), dj('B', 2), dj('C'), dj('D')]).map((row) => row.length)).toEqual([
      1, 1, 1, 1,
    ])
  })
})

describe('runningOrder with b2b slots', () => {
  it('makes the DJs of one slot one set, timed by the first of them with a time', () => {
    const floors = runningOrder([
      { ...entry('Closer', 'Main', '2026-09-27T02:00:00+02:00') },
      { ...entry('A', 'Main'), slot: 1 },
      { ...entry('B', 'Main', '2026-09-26T23:00:00+02:00'), slot: 1 },
    ])!

    expect(floors[0]!.sets.map((set) => set.entries.map((e) => e.artist?.name))).toEqual([
      ['A', 'B'],
      ['Closer'],
    ])
    expect(floors[0]!.sets[0]!.start).toBe('23:00')
  })
})
