import type { AdminEvent, EventRequest } from '@/api/events'

/** An event as the admin API answers it, every nullable field null. */
export function adminEvent(overrides: Partial<AdminEvent> = {}): AdminEvent {
  return {
    id: 1,
    venueId: 3,
    title: 'Open Stage',
    subtitle: null,
    description: null,
    eventType: 'CONCERT',
    status: 'SCHEDULED',
    slug: '2026-10-14-open-stage',
    eventDate: '2026-10-14',
    endDate: null,
    doorsTime: null,
    startTime: '20:00:00',
    imageUrl: null,
    sourceUrl: null,
    sourceId: 'venue:1',
    ticketUrl: null,
    facebookEventUrl: null,
    genre: null,
    genreTags: [],
    pricePresale: null,
    priceBoxOffice: null,
    priceCurrency: 'EUR',
    priceNote: null,
    soldOut: false,
    free: false,
    artists: [],
    promoterIds: [],
    pinnedFields: [],
    createdAt: null,
    updatedAt: null,
    featuredUntil: null,
    festivalId: null,
    relocatedTo: null,
    relocatedOn: null,
    ...overrides,
  }
}

/**
 * The PUT body that sends [event] back unchanged: no field only an answer carries, no set time,
 * and none of the fields a PUT leaves out to keep the stored value.
 */
export function unchangedRequest(event: AdminEvent): EventRequest {
  const {
    id: _id,
    slug: _slug,
    genreTags: _tags,
    pinnedFields: _pins,
    createdAt: _created,
    updatedAt: _updated,
    endDate: _end,
    featuredUntil: _pick,
    festivalId: _festival,
    relocatedTo: _to,
    relocatedOn: _on,
    artists,
    ...request
  } = event
  return {
    ...request,
    artists: artists.map(
      ({ setStart: _s, setEnd: _e, slot: _slot, slotJoin: _join, ...act }) => act,
    ),
  }
}
