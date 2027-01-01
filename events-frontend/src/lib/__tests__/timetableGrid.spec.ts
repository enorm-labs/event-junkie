import { describe, expect, it } from 'vitest'

import { runningOrder } from '@/lib/runningOrder'
import { hasTimetableGrid, timetableGrid } from '@/lib/timetableGrid'
import { artistSummary, lineupEntry } from '@/test/fixtures'

function entry(name: string, stage: string | null, setStart?: string, setEnd?: string) {
  return lineupEntry({ artist: artistSummary({ name, slug: name }), stage, setStart, setEnd })
}

const grid = (...entries: ReturnType<typeof entry>[]) => timetableGrid(runningOrder(entries)!)
const cells = (floor: ReturnType<typeof timetableGrid>['floors'][number]) =>
  floor.cells.map(({ set, from, to }) => [set.entry.artist?.name, from, to])

describe('hasTimetableGrid', () => {
  it('needs set times on two floors', () => {
    const main = entry('A', 'Main', '2026-09-26T23:00:00+02:00')
    expect(hasTimetableGrid(null)).toBe(false)
    expect(hasTimetableGrid(runningOrder([main]))).toBe(false)
    expect(hasTimetableGrid(runningOrder([main, entry('B', 'Bar')]))).toBe(false)
    expect(
      hasTimetableGrid(runningOrder([main, entry('B', 'Bar', '2026-09-26T23:00:00+02:00')])),
    ).toBe(true)
  })
})

describe('timetableGrid', () => {
  it('puts every floor on one axis, with a line at each start and end', () => {
    const { rows, days, floors } = grid(
      entry('A', 'Main', '2026-09-26T20:00:00+02:00', '2026-09-26T22:00:00+02:00'),
      entry('B', 'Main', '2026-09-26T22:00:00+02:00', '2026-09-26T23:00:00+02:00'),
      entry('C', 'Bar', '2026-09-26T21:00:00+02:00', '2026-09-26T23:00:00+02:00'),
    )
    expect(rows).toEqual([60, 60, 60])
    expect(days).toEqual([])
    expect(cells(floors[0]!)).toEqual([
      ['A', 0, 2],
      ['B', 2, 3],
    ])
    expect(cells(floors[1]!)).toEqual([['C', 1, 3]])
  })

  it('runs a set without an end to the next start on its floor, and the last one for an hour', () => {
    const { rows, floors } = grid(
      entry('A', 'Main', '2026-09-26T20:00:00+02:00'),
      entry('B', 'Main', '2026-09-26T22:00:00+02:00'),
      entry('Untimed', 'Main'),
    )
    expect(rows).toEqual([120, 60])
    expect(cells(floors[0]!)).toEqual([
      ['A', 0, 1],
      ['B', 1, 2],
    ])
    expect(floors[0]!.untimed.map((set) => set.entry.artist?.name)).toEqual(['Untimed'])
  })

  it('draws a set without an end for six hours at most, before a floor opens again', () => {
    const { rows, floors } = grid(
      entry('A', 'Extra', '2027-01-01T04:30:00+01:00'),
      entry('B', 'Extra', '2027-01-01T22:30:00+01:00'),
    )
    expect(rows).toEqual([360, 720, 60])
    expect(cells(floors[0]!)).toEqual([
      ['A', 0, 1],
      ['B', 2, 3],
    ])
  })

  it('starts a day at midnight on a bill across several nights, and keeps a set above that line', () => {
    const { rows, days, floors } = grid(
      entry('A', 'Main', '2027-01-01T01:00:00+01:00', '2027-01-01T22:00:00+01:00'),
      entry('B', 'Main', '2027-01-01T22:00:00+01:00', '2027-01-02T03:00:00+01:00'),
      entry('C', 'Main', '2027-01-02T03:00:00+01:00', '2027-01-02T07:00:00+01:00'),
    )
    expect(rows).toEqual([21 * 60, 120, 180, 240])
    expect(days).toEqual([
      { day: '2027-01-01', line: 0 },
      { day: '2027-01-02', line: 2 },
    ])
    expect(cells(floors[0]!)).toEqual([
      ['A', 0, 1],
      ['B', 1, 2],
      ['C', 3, 4],
    ])
  })

  it('names no day on which sets only end', () => {
    const { days } = grid(
      entry('A', 'Main', '2027-01-01T01:00:00+01:00', '2027-01-01T22:00:00+01:00'),
      entry('B', 'Main', '2027-01-01T22:00:00+01:00', '2027-01-02T03:00:00+01:00'),
    )
    expect(days.map(({ day }) => day)).toEqual(['2027-01-01'])
  })

  it('finds midnight on both sides of the night the clock goes back', () => {
    const { rows, days } = grid(
      entry('A', 'Main', '2026-10-24T22:00:00+02:00', '2026-10-25T12:00:00+01:00'),
      entry('B', 'Main', '2026-10-25T12:00:00+01:00', '2026-10-26T02:00:00+01:00'),
    )
    expect(days.map(({ day }) => day)).toEqual(['2026-10-24', '2026-10-25'])
    expect(rows).toEqual([120, 13 * 60, 12 * 60, 120])
  })
})
