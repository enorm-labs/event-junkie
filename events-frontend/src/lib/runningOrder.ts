import type { LineupEntry } from '@/api/types'
import { addDays } from '@/lib/format'

/** One set of a running order: the lineup entry and its clock times as the venue printed them. */
export interface RunningOrderSet {
  /** The entry whose times the set carries. */
  entry: LineupEntry
  /** Every act of the set in billing order: one, or the DJs of a `b2b` slot (#5745). */
  entries: LineupEntry[]
  start: string | null
  end: string | null
  /** The calendar day (`YYYY-MM-DD`) the set starts on, only on a bill that runs across several nights. */
  day: string | null
}

export interface RunningOrderFloor {
  stage: string | null
  sets: RunningOrderSet[]
}

/** Names a set by its floor, start and act. It outlives the set's object, which is made again with every reading of the lineup. */
export function setKey({ entry }: RunningOrderSet): string {
  return [entry.stage, entry.setStart, entry.artist?.slug ?? entry.artist?.name].join('|')
}

/**
 * The lineup as rows: an entry alone, or the consecutive entries of one `b2b` slot together (#5745).
 * The importer stores a slot only for two acts or more on one stage.
 */
export function slotRows(lineup: readonly LineupEntry[]): LineupEntry[][] {
  const rows: LineupEntry[][] = []
  for (const entry of lineup) {
    const last = rows[rows.length - 1]
    if (entry.slot != null && last?.[0]?.slot === entry.slot) last.push(entry)
    else rows.push([entry])
  }
  return rows
}

/** A set before this belongs to the night before, as a 04:30 set does on a Saturday (#299). */
const NIGHT_ENDS = '06:00'

/**
 * The BFF sends a set time in Berlin time with its offset (`2026-09-26T23:59:00+02:00`), so the
 * date and the clock are read off the string: converting through `Date` would show a visitor
 * abroad their own clock instead of the one on the venue's poster.
 */
function datePart(iso: string): string {
  return iso.slice(0, 10)
}

function clockPart(iso: string): string {
  return iso.slice(11, 16)
}

function nightOf(iso: string): string {
  return clockPart(iso) < NIGHT_ENDS ? addDays(datePart(iso), -1) : datePart(iso)
}

/**
 * The lineup as a running order: one floor per stage, in the order the lineup first names it, and
 * each floor's sets by start time, the untimed ones last in billing order. `null` when no entry
 * has a time, which is every venue but a few, and the page shows the plain lineup instead.
 *
 * A bill that runs across several nights, like a Klubnacht from Saturday to Monday, gives each set
 * its day, so a reader can tell Sunday's 20:30 from Saturday's. The day is the calendar's: a party
 * that opens on Friday at 01:00 says Friday (#7951).
 *
 * The DJs of one `b2b` slot are one set, timed by the first of them with a time.
 */
export function runningOrder(lineup: readonly LineupEntry[]): RunningOrderFloor[] | null {
  if (!lineup.some((entry) => entry.setStart)) return null

  const floors = new Map<string | null, LineupEntry[]>()
  for (const entry of lineup) {
    const stage = entry.stage ?? null
    floors.set(stage, [...(floors.get(stage) ?? []), entry])
  }

  const nights = new Set(
    lineup.flatMap((entry) => (entry.setStart ? [nightOf(entry.setStart)] : [])),
  )
  const multiNight = nights.size > 1

  return [...floors].map(([stage, entries]) => {
    const slots = new Map<number, LineupEntry[]>()
    const groups: LineupEntry[][] = []
    for (const entry of entries) {
      const members = entry.slot != null ? slots.get(entry.slot) : undefined
      if (members) members.push(entry)
      else {
        const group = [entry]
        if (entry.slot != null) slots.set(entry.slot, group)
        groups.push(group)
      }
    }
    const withTimes = groups.map((group) => ({
      entry: group.find((entry) => entry.setStart) ?? group[0]!,
      entries: group,
    }))
    const timed = withTimes
      .filter(({ entry }) => entry.setStart)
      .sort((a, b) => Date.parse(a.entry.setStart!) - Date.parse(b.entry.setStart!))
    const untimed = withTimes.filter(({ entry }) => !entry.setStart)
    const sets = [...timed, ...untimed].map(({ entry, entries: members }): RunningOrderSet => ({
      entry,
      entries: members,
      start: entry.setStart ? clockPart(entry.setStart) : null,
      end: entry.setEnd ? clockPart(entry.setEnd) : null,
      day: multiNight && entry.setStart ? datePart(entry.setStart) : null,
    }))
    return { stage, sets }
  })
}

/**
 * The longest a set without an end is taken to run. Most are followed within four hours, and a longer
 * gap is a floor that closed until the next night, not a set that went on.
 */
const LONGEST_OPEN_SET = 6 * 60 * 60_000

/** The assumed end of a set without one: the next later start on its floor, six hours on at most. */
export function assumedSetEnd(start: number, next: number | undefined): number {
  return Math.min(next ?? Infinity, start + LONGEST_OPEN_SET)
}

/** Where a set stands against the clock: over, playing, or still to come. */
export type SetState = 'past' | 'live' | 'upcoming'

/**
 * Each timed set's state at `now`, for a night that is on. A set without an end runs until its
 * {@link assumedSetEnd}. An untimed set gets no state.
 */
export function setStates(
  floors: readonly RunningOrderFloor[],
  now: number,
): Map<RunningOrderSet, SetState> {
  const states = new Map<RunningOrderSet, SetState>()
  for (const { sets } of floors) {
    const starts = sets.map((set) => (set.entry.setStart ? Date.parse(set.entry.setStart) : NaN))
    sets.forEach((set, index) => {
      const start = starts[index]!
      if (Number.isNaN(start)) return
      const next = starts.slice(index + 1).find((later) => later > start)
      const end = set.entry.setEnd ? Date.parse(set.entry.setEnd) : assumedSetEnd(start, next)
      if (now < start) states.set(set, 'upcoming')
      else states.set(set, now < end ? 'live' : 'past')
    })
  }
  return states
}

/**
 * The running order cut to `size` sets, dealt one at a time round the floors so that none vanishes
 * (#7951). Every floor keeps at least one set, and a short floor leaves its share to the others.
 *
 * With `states`, a floor starts at its first set that is not over, and one near its end fills up
 * with the sets before it. The sets stay the same objects, because `states` is keyed by them.
 */
export function foldFloors(
  floors: readonly RunningOrderFloor[],
  size: number,
  states: ReadonlyMap<RunningOrderSet, SetState> | null,
): RunningOrderFloor[] {
  const shares = floors.map((floor) => Math.min(1, floor.sets.length))
  let left = size - shares.reduce((sum, share) => sum + share, 0)
  while (left > 0 && floors.some((floor, index) => shares[index]! < floor.sets.length)) {
    floors.forEach((floor, index) => {
      if (left <= 0 || shares[index]! >= floor.sets.length) return
      shares[index]!++
      left--
    })
  }
  return floors.map(({ stage, sets }, index) => {
    const share = shares[index]!
    const current = states ? sets.findIndex((set) => states.get(set) !== 'past') : 0
    const lastStart = sets.length - share
    const from = current === -1 ? lastStart : Math.min(current, lastStart)
    return { stage, sets: sets.slice(from, from + share) }
  })
}
