import type { EventInput } from '@fullcalendar/vue3'
import { useReturnSnapshot } from './useReturnSnapshot'

/** The view and the date a calendar showed: `datesSet` reports it, and a return opens on it. */
export interface CalendarPlace {
  view: string
  date: string
}

interface CalendarSnapshot extends CalendarPlace {
  events: EventInput[]
}

/**
 * Back from an event reopens the calendar on the view and the date the visitor left, with the
 * events it showed. `scope` names what the events depend on besides the range.
 */
export function useCalendarReturn(key: string, scope: () => string) {
  const snapshot = useReturnSnapshot<CalendarSnapshot>(`calendar:${key}`, scope)
  let place: CalendarPlace | undefined = snapshot.restored

  return {
    restored: snapshot.restored,
    /** Feed it every `datesSet`, so the snapshot holds the last place. */
    track(next: CalendarPlace) {
      place = next
    },
    /** On leaving, keep what `events` returns; `undefined` (an error, say) keeps nothing. */
    keepOnLeave(events: () => EventInput[] | undefined) {
      snapshot.keepOnLeave(() => {
        const shown = events()
        return place && shown ? { view: place.view, date: place.date, events: shown } : undefined
      })
    },
  }
}
