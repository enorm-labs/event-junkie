import { assumedSetEnd, type RunningOrderFloor, type RunningOrderSet } from '@/lib/runningOrder'
import { addDays } from '@/lib/format'

/** A set and the rows its text may fill, from line `from` to line `to`, counted from 0. It stops at midnight, so no text crosses a day line. */
interface TimetableCell {
  set: RunningOrderSet
  from: number
  to: number
}

interface TimetableFloor {
  stage: string | null
  cells: TimetableCell[]
  untimed: RunningOrderSet[]
}

/**
 * The floors of a running order on one shared time axis (#7952). A row runs from one line to the
 * next, and a line stands wherever a set starts or ends on any floor, or a new calendar day begins.
 */
export interface TimetableGrid {
  /** The length of each row in minutes. */
  rows: number[]
  /** The line each calendar day begins on, the opening day on line 0; empty on a one-night bill. */
  days: { day: string; line: number }[]
  floors: TimetableFloor[]
}

/** How long a floor's last set is drawn when the venue states no end. */
const OPEN_END_MINUTES = 60
const MINUTE = 60_000

/** Whether two floors or more have set times, so there is something to compare. */
export function hasTimetableGrid(floors: readonly RunningOrderFloor[] | null): boolean {
  return (floors ?? []).filter(({ sets }) => sets.some((set) => set.start)).length > 1
}

export function timetableGrid(floors: readonly RunningOrderFloor[]): TimetableGrid {
  const timed = floors.map(({ sets }) => {
    const own = sets.filter((set) => set.entry.setStart)
    const starts = own.map((set) => Date.parse(set.entry.setStart!))
    return own.map((set, index) => {
      const start = starts[index]!
      const next = starts.find((later) => later > start)
      const end = set.entry.setEnd
        ? Date.parse(set.entry.setEnd)
        : next
          ? assumedSetEnd(start, next)
          : start + OPEN_END_MINUTES * MINUTE
      // An end at or before its start is bad data, and a row cannot run backwards.
      return { set, start, end: end > start ? end : start + OPEN_END_MINUTES * MINUTE }
    })
  })
  const all = timed.flat().sort((a, b) => a.start - b.start)
  const close = Math.max(...all.map(({ end }) => end))
  const midnights = dayStarts(all, close)
  const lines = [
    ...new Set([
      ...all.flatMap(({ start, end }) => [start, end]),
      ...midnights.map(({ at }) => at),
    ]),
  ].sort((a, b) => a - b)
  const lineOf = new Map(lines.map((at, line) => [at, line]))

  return {
    rows: lines.slice(1).map((at, index) => (at - lines[index]!) / MINUTE),
    // A day on which sets only end has nothing below its line.
    days: midnights
      .filter(({ day }) => all.some(({ set }) => set.day === day))
      .map(({ day, at }) => ({ day, line: lineOf.get(at)! })),
    floors: floors.map(({ stage, sets }, index) => ({
      stage,
      cells: timed[index]!.map(({ set, start, end }) => ({
        set,
        from: lineOf.get(start)!,
        to: lineOf.get(Math.min(end, midnights.find(({ at }) => at > start)?.at ?? end))!,
      })),
      untimed: sets.filter((set) => !set.entry.setStart),
    })),
  }
}

/**
 * The opening day at the first set, then each midnight before `close`. Midnight is read with the
 * offset of the last set before it, because the clock changes after midnight, not at it.
 */
function dayStarts(
  sets: readonly { set: RunningOrderSet; start: number }[],
  close: number,
): { day: string; at: number }[] {
  const first = sets[0]
  if (!first?.set.day) return []
  const days = [{ day: first.set.day, at: first.start }]
  for (let day = addDays(first.set.day, 1); ; day = addDays(day, 1)) {
    const before = sets.filter(({ set }) => set.day! < day).pop() ?? first
    const at = Date.parse(`${day}T00:00:00${before.set.entry.setStart!.slice(19)}`)
    if (at >= close) return days
    days.push({ day, at })
  }
}
