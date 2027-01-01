import { describe, expect, it } from 'vitest'

import { runningOrder, setKey } from '@/lib/runningOrder'
import { layoutTimetableImage, type TimetableImageText } from '@/lib/timetableImage'
import { artistSummary, lineupEntry } from '@/test/fixtures'

const text: TimetableImageText = {
  title: 'Long Night',
  subtitle: 'Fri, 1 Jan 2027 · Club',
  site: 'example.de',
  asOf: 'As of 1 Jan 2027',
  credit: null,
  url: 'https://example.de/de/events/2027-01-01-berghain-panorama-bar-silvester-klubnacht',
  weekday: (day) => day.slice(5),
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
    const days = texts.map(({ text: value }) => value).filter((value) => /^\d\d-\d\d$/.test(value))
    expect(days).toEqual(['01-01', '01-02'])
  })

  it('carries the site, the day it was made, and the credit when there is one', () => {
    const values = (words = text) => layout(floor('A', 2), words).texts.map((entry) => entry.text)
    expect(values()).toEqual(expect.arrayContaining(['example.de', 'As of 1 Jan 2027']))
    expect(values({ ...text, credit: 'Lineup from fan.example' })).toContain(
      'Lineup from fan.example',
    )
  })

  it.each([1, 4])(
    'puts the QR code bottom right, clear of every text, on %i floor(s)',
    (floors) => {
      const lineup = ['A', 'B', 'C', 'D'].slice(0, floors).flatMap((stage) => floor(stage, 13))
      const { code, logo, texts, width, height } = layout(lineup, {
        ...text,
        credit: 'Lineup and set times from a-long-host.fan.example',
      })

      expect([code.x + code.size, code.y + code.size]).toEqual([width - 40, height - 40])
      expect(logo.x + logo.size).toBeLessThan(code.x)
      const overlapping = texts.filter(
        ({ text: value, x, y }) =>
          x + value.length * 9 > code.x &&
          x < code.x + code.size &&
          y + 36 > code.y &&
          y < code.y + code.size,
      )
      expect(overlapping).toEqual([])
    },
  )

  it('keeps the QR code on whole pixels, with four light modules on every side', () => {
    const { code } = layout(floor('A', 3))
    const { modules } = code
    expect([code.x, code.y, code.size / modules.length].every(Number.isInteger)).toBe(true)

    const dark = modules.flatMap((row, y) => row.flatMap((on, x) => (on ? [{ x, y }] : [])))
    const edge = modules.length - 5
    expect(Math.min(...dark.map(({ x }) => x))).toBe(4)
    expect(Math.min(...dark.map(({ y }) => y))).toBe(4)
    expect(Math.max(...dark.map(({ x }) => x))).toBe(edge)
    expect(Math.max(...dark.map(({ y }) => y))).toBe(edge)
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

  it('breaks a word that is wider than its column, and loses no letter', () => {
    const word = 'Donaudampfschifffahrtsgesellschaft'
    const long = lineupEntry({
      artist: artistSummary({ name: word }),
      stage: 'A',
      setStart: '2027-01-01T01:00:00+01:00',
    })
    const parts = layout([long, ...floor('B', 1), ...floor('C', 1)]).texts.filter(
      ({ text: value }) => value.length > 1 && word.includes(value),
    )
    expect(parts.length).toBeGreaterThan(1)
    expect(parts.map(({ text: value }) => value).join('')).toBe(word)
    for (const { text: value } of parts) expect(value.length * 9).toBeLessThanOrEqual(210)
  })

  describe('with picked sets (#7965)', () => {
    const floors = runningOrder([...floor('A', 3), ...floor('B', 3)])!
    const draw = (picks?: ReadonlySet<string>) =>
      layoutTimetableImage(floors, text, (value) => value.length * 9, picks)
    const inkOf = ({ texts }: ReturnType<typeof draw>, name: string) =>
      texts.find(({ text: value }) => value === name)!.ink

    it('puts a picked set on a block and mutes the others, and still holds every set', () => {
      const image = draw(new Set([setKey(floors[0]!.sets[1]!)]))
      const name = image.texts.find(({ text: value }) => value === 'A-1')!

      expect(image.blocks).toHaveLength(1)
      const block = image.blocks[0]!
      const inside = image.texts.filter(
        ({ x, y }) =>
          x > block.x && x < block.x + block.width && y > block.y && y < block.y + block.height,
      )
      expect(inside.map(({ text: value }) => value)).toEqual(['05:00–09:00', 'A-1'])
      expect(inside.map(({ ink }) => ink)).toEqual(['background', 'background'])
      expect(name.y + 22).toBeLessThan(block.y + block.height)
      for (const other of ['A-0', 'A-2', 'B-0', 'B-1', 'B-2'])
        expect(inkOf(image, other)).toBe('muted-foreground')
    })

    it('keeps the blocks of picked sets apart, side by side and one after the other', () => {
      const { blocks, lines } = draw(
        new Set(floors.flatMap(({ sets }) => sets.map((set) => setKey(set)))),
      )
      expect(blocks).toHaveLength(6)
      for (const [index, a] of blocks.entries()) {
        for (const b of blocks.slice(index + 1))
          expect(
            a.x + a.width < b.x ||
              b.x + b.width < a.x ||
              a.y + a.height < b.y ||
              b.y + b.height < a.y,
          ).toBe(true)
        for (const { y } of lines) expect(y <= a.y || y >= a.y + a.height).toBe(true)
      }
    })

    it('draws no block and mutes no name without picks', () => {
      const image = draw()
      expect(image.blocks).toEqual([])
      expect(inkOf(image, 'A-1')).toBe('foreground')
    })

    it('wraps the name of a picked set without a time before the bookmark, and grows its block', () => {
      const act = (name: string) =>
        lineupEntry({ artist: artistSummary({ name }), stage: 'A', setStart: undefined })
      const narrow = runningOrder([
        ...floor('A', 1),
        act('Aaaaaaaa Bbbbbbbb'),
        act('Next'),
        ...floor('B', 1),
      ])!
      const untimed = narrow[0]!.sets.find(({ entries }) =>
        entries[0]!.artist?.name?.startsWith('Aaaaaaaa'),
      )!
      // The name fits the column with two pixels to spare, so only the bookmark breaks it.
      const column = (640 - 80 - 16) / 2
      const image = layoutTimetableImage(
        narrow,
        text,
        (value) => (value.length * (column - 2)) / 17,
        new Set([setKey(untimed)]),
      )
      const y = (name: string) => image.texts.find(({ text: value }) => value === name)!.y
      expect(y('Bbbbbbbb') - y('Aaaaaaaa')).toBe(22)
      const block = image.blocks[0]!
      expect(block.y + block.height).toBeGreaterThan(y('Bbbbbbbb') + 22)
      expect(y('Next')).toBeGreaterThan(block.y + block.height)
    })
  })
})
