// "Surprise me" (#2722): one random event tonight in a small room. The pick happens on the device;
// nothing about it is stored or sent.

import { isPastEvent, type EventSpan } from './format'

/** The most visitors a small venue holds, as `SizeClass.kt` in the BFF has it. Only the button's hint shows it. */
export const SMALL_ROOM_CAPACITY = 250

type Candidate = EventSpan & {
  slug?: string
  status?: string
  venue?: { sizeClass?: string | null }
}

/**
 * The events a surprise picks from: at a small venue, not over, and going ahead where the venue said.
 * A venue with no size class is not small. A cancelled or postponed event is not on tonight, and a
 * relocated one is no longer in the room whose size qualified it.
 */
export function surpriseCandidates<T extends Candidate>(events: readonly T[]): T[] {
  return events.filter(
    (event) =>
      !!event.slug &&
      event.venue?.sizeClass === 'small' &&
      (event.status ?? 'SCHEDULED') === 'SCHEDULED' &&
      !isPastEvent(event),
  )
}

/**
 * One candidate at random, never `previous` while another is left. Undefined when there is none.
 * `random` returns a number in [0, 1), as `Math.random` does.
 */
export function pickSurprise<T extends { slug?: string }>(
  candidates: readonly T[],
  previous?: string,
  random: () => number = Math.random,
): T | undefined {
  const others = candidates.filter((event) => event.slug !== previous)
  const pool = others.length ? others : candidates
  return pool[Math.floor(random() * pool.length)]
}
