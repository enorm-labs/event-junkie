import type {
  ArtistDetail,
  ArtistSummary,
  EventDetail,
  EventSummary,
  LineupEntry,
  PromoterDetail,
  PromoterListItem,
  VenueDetail,
  VenueSummary,
} from '@/api/types'

/**
 * Complete API objects for tests, each with neutral defaults and the fields a test cares about as overrides.
 *
 * The BFF's OpenAPI document marks every non-null field required (#6120), so a partial object literal no longer type-checks.
 * A default is the empty or ordinary value: no image, no lineup, a scheduled concert. A test that needs anything else says so.
 */

/** The slug a name would get, so two fixtures that differ by name never share a slug, a key or a map group. */
function slugOf(name: string): string {
  return name
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, '-')
    .replace(/^-|-$/g, '')
}

export function venueSummary(overrides: Partial<VenueSummary> = {}): VenueSummary {
  const name = overrides.name ?? 'Venue'
  return { id: 1, slug: slugOf(name), name, city: 'Berlin', imageSources: [], ...overrides }
}

export function venueDetail(overrides: Partial<VenueDetail> = {}): VenueDetail {
  return {
    ...venueSummary(),
    venueTypes: [],
    programmeFamilies: [],
    programmeEventTypes: [],
    characterTags: [],
    imported: true,
    nearbyStops: [],
    ...overrides,
  }
}

export function artistSummary(overrides: Partial<ArtistSummary> = {}): ArtistSummary {
  const name = overrides.name ?? 'Artist'
  return { id: 1, slug: slugOf(name), name, imageSources: [], ...overrides }
}

export function artistDetail(overrides: Partial<ArtistDetail> = {}): ArtistDetail {
  return {
    ...artistSummary(),
    musicbrainzMatch: 'UNCHECKED',
    discogsMatch: 'UNCHECKED',
    ...overrides,
  }
}

export function lineupEntry(overrides: Partial<LineupEntry> = {}): LineupEntry {
  return { artist: artistSummary(), role: 'HEADLINER', billingOrder: 0, ...overrides }
}

export function promoterDetail(overrides: Partial<PromoterDetail> = {}): PromoterDetail {
  return { id: 1, slug: 'promoter', name: 'Promoter', imageSources: [], ...overrides }
}

export function promoterListItem(overrides: Partial<PromoterListItem> = {}): PromoterListItem {
  return {
    id: 1,
    slug: 'promoter',
    name: 'Promoter',
    upcomingEventCount: 0,
    upcomingNext30DaysCount: 0,
    ...overrides,
  }
}

export function eventSummary(overrides: Partial<EventSummary> = {}): EventSummary {
  const title = overrides.title ?? 'Event'
  return {
    id: 1,
    slug: slugOf(title),
    title,
    eventType: 'CONCERT',
    extraEventTypes: [],
    status: 'SCHEDULED',
    eventDate: '2026-12-31',
    imageSources: [],
    imageWithheld: false,
    priceCurrency: 'EUR',
    soldOut: false,
    free: false,
    venue: venueSummary(),
    genreTags: [],
    featured: false,
    artistNames: [],
    ...overrides,
  }
}

export function eventDetail(overrides: Partial<EventDetail> = {}): EventDetail {
  const { artistNames: _, ...summary } = eventSummary()
  return {
    ...summary,
    descriptionWithheld: false,
    lineup: [],
    promoters: [],
    derivedGenreTags: {},
    enrichmentSources: [],
    moreDates: [],
    seriesFollowable: false,
    features: [],
    changes: [],
    nearbyStops: [],
    ...overrides,
  }
}

/** One page of a paged response holding [content], with the counts that agree with it. */
export function pageOf<T>(
  content: T[],
  overrides: { page?: number; size?: number; totalElements?: number; totalPages?: number } = {},
) {
  return { content, page: 0, size: 20, totalElements: content.length, totalPages: 1, ...overrides }
}

/**
 * [value] without [key], for a test of the code's guard against a field the API marks required. The type says the field is
 * always there, so this is the one place a fixture leaves the schema: a test that needs it says so by calling this.
 */
export function lacking<T extends object, K extends keyof T>(value: T, key: K): T {
  const copy = { ...value }
  delete copy[key]
  return copy
}
