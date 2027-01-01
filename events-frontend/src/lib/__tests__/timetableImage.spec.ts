import { describe, expect, it } from 'vitest'

import { runningOrder } from '@/lib/runningOrder'
import { layoutTimetableImage, type TimetableImageText } from '@/lib/timetableImage'
import { artistSummary, lineupEntry } from '@/test/fixtures'

const text: TimetableImageText = {
  title: 'Long Night',
  subtitle: 'Fri, 1 Jan 2027 · Club',
  site: 'example.de',
  asOf: 'As of 1 Jan 2027',
  credit: null,
  weekday: (day) => day,
  floor: (stage) => stage ?? '',
  acts: (set) => set.entries.map((entry) => entry.artist?.name).join(' b2b '),
}

/** A floor of four-hour sets from Friday 01:00. */
const floor = (stage: string, size: number) =>
  Array.from({ length: size }, (_, index) => {
    const at = (hours: number) =>
      new Date(Date.UTC(2027, 0, 1, hours)).toISOString().replace('.000Z', '+01:00')
    return lineupEntry({
      artist: artistSummary({ name: `${stage}-${index}` }),
      stage,
      setStart: at(1 + index * 4),
      setEnd: at(5 + index * 4),
    })
  })
const layout = (lineup: Parameters<typeof runningOrder>[0], words = text) =>
  layoutTimetableImage(runningOrder(lineup)!, words, (value) => value.length * 9)

describe('layoutTimetableImage', () => {
  it('holds every set of every floor, inside the picture and never on top of another', () => {
    const lineup = ['A', 'B', 'C', 'D'].flatMap((stage) => floor(stage, 13))
    const image = layout(lineup)

    const names = image.texts.filter(({ text: value }) => /^[A-D]-\d+$/.test(value))
    expect(names).toHaveLength(52)
    for (const name of names) {
      expect(name.x + name.text.length * 9).toBeLessThan(image.width)
      expect(name.y).toBeLessThan(image.height)
    }
    const column = names.filter(({ text: value }) => value.startsWith('A-')).map(({ y }) => y)
    column.slice(1).forEach((y, index) => expect(y - column[index]!).toBeGreaterThanOrEqual(40))
  })

  it('puts sets that start together at one height', () => {
    const { texts } = layout([...floor('A', 3), ...floor('B', 3)])
    const y = (name: string) => texts.find(({ text: value }) => value === name)!.y
    expect(y('A-2')).toBe(y('B-2'))
  })

  it('draws one line per day across all floors, and no text on it', () => {
    const { lines, texts, width } = layout([...floor('A', 8), ...floor('B', 8)])
    expect(lines).toHaveLength(2)
    for (const { x1, x2, y } of lines) {
      expect([x1, x2]).toEqual([40, width - 40])
      expect(texts.filter((entry) => entry.y < y && entry.y + 18 > y)).toEqual([])
    }
  })

  it('names each calendar day beside its line', () => {
    const { texts } = layout(floor('A', 8))
    const days = texts.map(({ text: value }) => value).filter((value) => value.startsWith('2027-'))
    expect(days).toEqual(['2027-01-01', '2027-01-02'])
  })

  it('carries the site, the day it was made, and the credit when there is one', () => {
    const values = (words = text) => layout(floor('A', 2), words).texts.map((entry) => entry.text)
    expect(values()).toEqual(expect.arrayContaining(['example.de', 'As of 1 Jan 2027']))
    expect(values({ ...text, credit: 'Lineup from fan.example' })).toContain(
      'Lineup from fan.example',
    )
  })

  it('breaks a long set name into lines of its column', () => {
    const long = lineupEntry({
      artist: artistSummary({ name: 'The Very Long Named Orchestra Of Upper Somewhere' }),
      stage: 'A',
      setStart: '2027-01-01T01:00:00+01:00',
    })
    const lines = layout([...floor('B', 1), ...floor('C', 1), long]).texts.filter(
      ({ text: value }) => /Long|Orchestra|Somewhere/.test(value),
    )
    expect(lines.length).toBeGreaterThan(1)
  })
})
