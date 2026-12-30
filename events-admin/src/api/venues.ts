import { type Answer, failOnError, fetchAllPages, type Schema } from '@/api/http'

/** `closedOn` is the venue's last open day, null while it is open; `programmeFamilies` is derived nightly. */
export type AdminVenue = Pick<
  Answer<'VenueResponse'>,
  'id' | 'name' | 'slug' | 'closedOn' | 'programmeFamilies'
>

/** Every venue, sorted by name. Refuses a partial listing, as `fetchAllSources` does (#2595). */
export async function fetchAllVenues(fetchFn: typeof fetch = fetch): Promise<AdminVenue[]> {
  const venues = await fetchAllPages<AdminVenue>(
    '/api/admin/venues',
    { sort: 'name,asc', noun: 'venues', key: (venue) => venue.id },
    fetchFn,
  )
  return venues.map(({ id, name, slug, closedOn, programmeFamilies }) => ({
    id,
    name,
    slug,
    closedOn,
    programmeFamilies,
  }))
}

const VENUES = '/api/admin/venues'

/** `url` is the URL whose failure the last check reports; `httpStatus` is set for an `HTTP` outcome only. */
export type NeedsReviewVenue = Answer<'NeedsReviewResponse'>

/**
 * Venues without an importer whose site failed three monthly checks in a row (#2812). The importer
 * sorts them by `failingSince`, so the longest-failing venue comes first.
 */
export async function fetchNeedsReview(fetchFn: typeof fetch = fetch): Promise<NeedsReviewVenue[]> {
  const path = `${VENUES}/needs-review`
  const response = await fetchFn(path, { headers: { Accept: 'application/json' } })
  await failOnError(response, `GET ${path}`)
  return (await response.json()) as NeedsReviewVenue[]
}

/** Starts one site-check pass. The importer answers `202` and probes in the background. */
export async function runSiteCheck(fetchFn: typeof fetch = fetch): Promise<void> {
  const path = `${VENUES}/site-check`
  const response = await fetchFn(path, { method: 'POST', headers: { Accept: 'application/json' } })
  await failOnError(response, `POST ${path}`)
}

/** One row of `GET /api/admin/venues/manual`. `ManualVenueResponse` in `ManualVenueStore.kt`. */
/** `programmeCheckedAt` is null when nobody read the programme, `newestEventCreatedAt` when the venue has no event. */
export type ManualVenue = Answer<'ManualVenueResponse'>

/** A venue is due again this many days after its last check (#2993). */
export const PROGRAMME_CHECK_DAYS = 14

const DAY_MS = 24 * 60 * 60 * 1000

/** When [venue] is due: at once when nobody checked it, else [PROGRAMME_CHECK_DAYS] after the check. */
function dueAt(venue: ManualVenue): number {
  return venue.programmeCheckedAt === null
    ? -Infinity
    : Date.parse(venue.programmeCheckedAt) + PROGRAMME_CHECK_DAYS * DAY_MS
}

/** Whether [venue] is due at [now]. A check exactly [PROGRAMME_CHECK_DAYS] ago is due. */
export function isDue(venue: ManualVenue, now: number = Date.now()): boolean {
  return dueAt(venue) <= now
}

/** Never checked first, then the oldest check, then by name. The importer sorts the same way. */
export function sortManualVenues(venues: readonly ManualVenue[]): ManualVenue[] {
  return [...venues].sort((a, b) => dueAt(a) - dueAt(b) || a.name.localeCompare(b.name))
}

/** The open venues no event source points at, whose events a person enters by hand (#2993). */
export async function fetchManualVenues(fetchFn: typeof fetch = fetch): Promise<ManualVenue[]> {
  const path = `${VENUES}/manual`
  const response = await fetchFn(path, { headers: { Accept: 'application/json' } })
  await failOnError(response, `GET ${path}`)
  return (await response.json()) as ManualVenue[]
}

/** Records that the programme of venue [id] was read now. Answers with the venue; this is what the page reads of it. */
export async function markProgrammeChecked(
  id: number,
  fetchFn: typeof fetch = fetch,
): Promise<Pick<ManualVenue, 'id' | 'programmeCheckedAt'>> {
  const path = `${VENUES}/${id}/programme-checked`
  const response = await fetchFn(path, { method: 'PUT', headers: { Accept: 'application/json' } })
  await failOnError(response, `PUT ${path}`)
  const { programmeCheckedAt } = (await response.json()) as ManualVenue
  return { id, programmeCheckedAt }
}

/**
 * `VenueRequest.kt`: the body of `PUT /api/admin/venues/{id}`. The PUT replaces the whole venue,
 * so a field left out resets to its default.
 */
/** `reviewedAt` is an ISO instant, `closedOn` an ISO date: the last day the venue was open. */
type VenueRequest = Required<Schema<'VenueRequest'>>

/** `programmeFamilies` and `programmeEventTypes` come from the venue's events and are not part of a PUT. */
export type VenueDetail = Answer<'VenueResponse'>

/** The one field a review changes. */
export type VenueReview = Pick<VenueRequest, 'reviewedAt'> | Pick<VenueRequest, 'closedOn'>

/** The PUT body that sends [venue] back as read, with only [review]'s field changed. */
function toVenueRequest(venue: VenueDetail, review: VenueReview): VenueRequest {
  return {
    name: venue.name,
    address: venue.address,
    city: venue.city,
    postalCode: venue.postalCode,
    district: venue.district,
    latitude: venue.latitude,
    longitude: venue.longitude,
    websiteUrl: venue.websiteUrl,
    instagramUrl: venue.instagramUrl,
    facebookUrl: venue.facebookUrl,
    imageUrl: venue.imageUrl,
    imageAttribution: venue.imageAttribution,
    imageLicenceId: venue.imageLicenceId,
    imageSourceUrl: venue.imageSourceUrl,
    description: venue.description,
    descriptionLanguage: venue.descriptionLanguage,
    descriptionAlt: venue.descriptionAlt,
    descriptionAltLanguage: venue.descriptionAltLanguage,
    venueTypes: venue.venueTypes,
    capacity: venue.capacity,
    sizeClass: venue.sizeClass,
    programmeUrl: venue.programmeUrl,
    reviewedAt: venue.reviewedAt,
    closedOn: venue.closedOn,
    ...review,
  }
}

/**
 * Reads venue [id] and writes it back with only [review]'s field changed. The read comes right
 * before the write, so the PUT does not undo an edit made since the page loaded.
 */
export async function reviewVenue(
  id: number,
  review: VenueReview,
  fetchFn: typeof fetch = fetch,
): Promise<VenueDetail> {
  const path = `${VENUES}/${id}`
  const read = await fetchFn(path, { headers: { Accept: 'application/json' } })
  await failOnError(read, `GET ${path}`)
  const venue = (await read.json()) as VenueDetail
  const response = await fetchFn(path, {
    method: 'PUT',
    headers: { Accept: 'application/json', 'Content-Type': 'application/json' },
    body: JSON.stringify(toVenueRequest(venue, review)),
  })
  await failOnError(response, `PUT ${path}`)
  return (await response.json()) as VenueDetail
}

/**
 * `VenueCharacterTag.kt` in events-core, in the enum's order, which is the display order (#2379). The access tags
 * come last (#7094); the importer refuses a second wheelchair level with a 409.
 * The labels are the public site's English ones (`venueCharacter.json`).
 */
export const VENUE_CHARACTER_TAGS = [
  { slug: 'queer', label: 'Queer' },
  { slug: 'sex-positive', label: 'Sex-positive' },
  { slug: 'diy-collective', label: 'DIY / collective' },
  { slug: 'awareness-team', label: 'Awareness team' },
  { slug: 'safer-space-policy', label: 'Safer-space policy' },
  { slug: 'quiet-room', label: 'Quiet room' },
  { slug: 'all-gender-toilets', label: 'All-gender toilets' },
  { slug: 'free-water', label: 'Free water at the bar' },
  { slug: 'smoke-free', label: 'Smoke-free' },
  { slug: 'dress-code', label: 'Dress code' },
  { slug: 'fetish-dress-code', label: 'Fetish dress code' },
  { slug: 'no-photo-policy', label: 'No-photo policy' },
  { slug: 'cash-only', label: 'Cash only' },
  { slug: 'wheelchair-accessible', label: 'Wheelchair accessible' },
  { slug: 'partly-wheelchair-accessible', label: 'Partly wheelchair accessible' },
  { slug: 'not-wheelchair-accessible', label: 'Not wheelchair accessible' },
  { slug: 'lift', label: 'Lift' },
  { slug: 'accessible-toilet', label: 'Accessible toilet' },
  { slug: 'wheelchair-spaces', label: 'Wheelchair spaces' },
  { slug: 'disabled-parking', label: 'Disabled parking' },
  { slug: 'hearing-loop', label: 'Hearing loop' },
  { slug: 'assistance-dogs', label: 'Assistance dogs welcome' },
  { slug: 'free-companion', label: 'Free entry for a companion' },
] as const

/** A tag and the venue's own page that states it. */
export type CharacterTag = Answer<'VenueCharacterTagResponse'>

/**
 * Whether [value] can be a tag's source URL here: `https://` and no whitespace. The importer also
 * takes `http://`; this app asks for the stricter form.
 */
export function isHttpsUrl(value: string): boolean {
  if (!/^https:\/\/\S+$/.test(value) || value.length > 2048) return false
  try {
    return new URL(value).hostname !== ''
  } catch {
    return false
  }
}

const tagsPath = (venueId: number) => `${VENUES}/${venueId}/character-tags`

export async function fetchCharacterTags(
  venueId: number,
  fetchFn: typeof fetch = fetch,
): Promise<CharacterTag[]> {
  const path = tagsPath(venueId)
  const response = await fetchFn(path, { headers: { Accept: 'application/json' } })
  await failOnError(response, `GET ${path}`)
  return (await response.json()) as CharacterTag[]
}

/** Sets [tag] on the venue, or replaces its source URL. Refuses a URL `isHttpsUrl` refuses. */
export async function setCharacterTag(
  venueId: number,
  tag: string,
  sourceUrl: string,
  fetchFn: typeof fetch = fetch,
): Promise<CharacterTag> {
  if (!isHttpsUrl(sourceUrl)) throw new Error(`Not an https:// URL: ${sourceUrl}`)
  const path = `${tagsPath(venueId)}/${encodeURIComponent(tag)}`
  const response = await fetchFn(path, {
    method: 'PUT',
    headers: { Accept: 'application/json', 'Content-Type': 'application/json' },
    body: JSON.stringify({ sourceUrl }),
  })
  await failOnError(response, `PUT ${path}`)
  return (await response.json()) as CharacterTag
}

/** Removes [tag] from the venue. The importer answers `204`. */
export async function clearCharacterTag(
  venueId: number,
  tag: string,
  fetchFn: typeof fetch = fetch,
): Promise<void> {
  const path = `${tagsPath(venueId)}/${encodeURIComponent(tag)}`
  const response = await fetchFn(path, {
    method: 'DELETE',
    headers: { Accept: 'application/json' },
  })
  await failOnError(response, `DELETE ${path}`)
}
