import type { EventType } from '@/api/types'

// Every event type, in display order. A Record so the compiler rejects a missing or unknown key
// against the generated union, which `api-schema-parity.sh` keeps equal to `EventType` in events-core.
const DISPLAY_ORDER: Record<EventType, true> = {
  CONCERT: true,
  FESTIVAL: true,
  PARTY: true,
  QUIZ: true,
  SHOW: true,
  COMEDY: true,
  SCREENING: true,
  EXHIBITION: true,
  READING: true,
  OTHER: true,
}

export const EVENT_TYPES = Object.keys(DISPLAY_ORDER) as readonly EventType[]

/**
 * The types an event shows: the primary, then each extra in display order (#6762). `OTHER` is the
 * importers' catch-all and tells a reader nothing, so it never shows.
 */
export function shownEventTypes(
  primary: EventType | null | undefined,
  extras: readonly EventType[] | null | undefined,
): EventType[] {
  const rest = EVENT_TYPES.filter((type) => type !== primary && extras?.includes(type))
  return [primary, ...rest].filter((type): type is EventType => !!type && type !== 'OTHER')
}
