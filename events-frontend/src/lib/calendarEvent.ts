import type { EventInput } from '@fullcalendar/vue3'

import type { EventSummary } from '@/api/types'
import { addDays, isPastEvent } from '@/lib/format'
import { foldsOn, isLiveNow } from '@/lib/longRuns'

/**
 * The calendar's entry for an event. A span with both times is a timed block from start to end;
 * the start falls back to the doors time, then to the assumed slot, which is marked `estimated`
 * so the cell shows it as an estimate, never as a fact (#2927). A span without a time is an
 * all-day bar from the opening day through the closing day (#1405). Past
 * and live are the same classes EventCard uses, off the same Berlin clock. `localePath` is
 * `useLocalePath()`'s: the link is a real `href` a crawler follows, and an unprefixed path is a 404.
 */
/**
 * Whether the calendar draws the event across more than one day: a run with a later end date,
 * unless it is a night ending before EventCalendar's `nextDayThreshold` (09:00) the next morning.
 */
export function spansDays(event: Pick<EventSummary, 'eventDate' | 'endDate' | 'endTime'>): boolean {
  if (!event.eventDate || !event.endDate || event.endDate <= event.eventDate) return false
  return !(
    event.endDate === addDays(event.eventDate, 1) &&
    !!event.endTime &&
    event.endTime < '09:00'
  )
}

export function toCalendarInput(
  event: EventSummary,
  localePath: (path: string) => string,
): EventInput {
  const statedStart = event.startTime ?? event.doorsTime
  // A run's bar keeps no guessed hour: "~09:00" across six weeks of an exhibition says nothing.
  const estimated = !statedStart && !!event.assumedStartTime && !spansDays(event)
  const startTime = statedStart ?? (estimated ? event.assumedStartTime : undefined)
  const timed = !!startTime && !!event.endTime
  const end = timed
    ? `${event.endDate ?? event.eventDate}T${event.endTime}`
    : event.endDate
      ? addDays(event.endDate, 1) // FullCalendar's all-day `end` is exclusive.
      : undefined
  return {
    title: event.title ?? '',
    start: startTime ? `${event.eventDate}T${startTime}` : event.eventDate,
    ...(end ? { end } : {}),
    url: localePath(`/events/${event.slug}`),
    // Paging back a month already returned past events; this is what tells them apart. An event
    // on now gets the same "live" mark as EventCard, by the same rule.
    // v7 reads `className` (one string); the v6 `classNames` array is ignored without a warning.
    className: isPastEvent(event)
      ? 'fc-event-past'
      : isLiveNow(event)
        ? 'fc-event-live'
        : undefined,
    // `venue` backs the calendar's hover tooltip, where the clipped title is spelled out. With `eventType` it is a list row's meta line.
    // `multiDay` orders a bar after the day's own events (`eventOrder` in EventCalendar, #4655).
    // `estimated` draws the time as the cards do, `~20:00`, with the hint behind it.
    extendedProps: {
      slug: event.slug,
      venue: event.venue?.name,
      eventType: event.eventType,
      multiDay: spansDays(event) ? 1 : 0,
      ...(estimated ? { estimated: true } : {}),
    },
  }
}

/** The days from `from` to `to`, inclusive. */
function daysOf(from: string, to: string): string[] {
  const days: string[] = []
  for (let day = from; day <= to; day = addDays(day, 1)) days.push(day)
  return days
}

/** The entry moved onto `from`..`to`, keeping its clock times. */
function onDays(input: EventInput, from: string, to: string): EventInput {
  const start = String(input.start)
  const end = input.end === undefined ? undefined : String(input.end)
  return {
    ...input,
    start: start.includes('T') ? `${from}${start.slice(10)}` : from,
    end: end?.includes('T') ? `${to}${end.slice(10)}` : addDays(to, 1),
  }
}

/**
 * The phone list's entries for `from`..`to`. A long run is a row on its opening day and its last
 * days only, as in a day list (`lib/longRuns.ts`). Each day it folds on ends with one row that
 * counts the folded runs and opens that day's events list.
 */
export function toFoldedListInputs(
  events: readonly EventSummary[],
  from: string,
  to: string,
  localePath: (path: string) => string,
  foldTitle: (count: number) => string,
): EventInput[] {
  const inputs: EventInput[] = []
  const folded = new Map<string, number>()
  for (const event of events) {
    const input = toCalendarInput(event, localePath)
    const last = event.endDate ?? event.eventDate
    if (!event.eventDate || !last || !daysOf(from, to).some((day) => foldsOn(event, day))) {
      inputs.push(input)
      continue
    }
    let shown: string[] = []
    const flush = () => {
      const [first] = shown
      const lastShown = shown[shown.length - 1]
      if (first && lastShown) inputs.push(onDays(input, first, lastShown))
      shown = []
    }
    for (const day of daysOf(
      event.eventDate > from ? event.eventDate : from,
      last < to ? last : to,
    )) {
      if (!foldsOn(event, day)) {
        shown.push(day)
        continue
      }
      flush()
      folded.set(day, (folded.get(day) ?? 0) + 1)
    }
    flush()
  }
  for (const [day, count] of folded)
    inputs.push({
      title: foldTitle(count),
      start: day,
      allDay: true,
      url: localePath(`/events?from=${day}&to=${day}`),
      className: 'ej-fold',
      extendedProps: { foldDay: day, multiDay: 2 },
    })
  return inputs
}
