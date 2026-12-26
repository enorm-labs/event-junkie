import type { components } from './schema'

// Friendly aliases for the generated BFF response schemas, so views and composables don't
// reach into `components['schemas'][...]` directly. Note: every field is optional because the
// BFF's OpenAPI spec does not emit `required` metadata — guard with optional chaining/defaults.
type Schemas = components['schemas']

export type EventSummary = Schemas['EventSummaryResponse']
export type EventDetail = Schemas['EventDetailResponse']
export type SeriesDate = Schemas['SeriesDateResponse']
export type EventType = NonNullable<EventDetail['eventType']>
export type EventFeature = NonNullable<EventDetail['features']>[number]
export type EventChange = Schemas['EventChangeResponse']
export type LineupEntry = Schemas['LineupEntryResponse']
export type VenueSummary = Schemas['VenueSummaryResponse']
export type VenueDetail = Schemas['VenueDetailResponse']
export type VenueCharacter = NonNullable<Schemas['VenueCharacterTagResponse']['tag']>
export type VenueListItem = Schemas['VenueListItemResponse']
export type NearbyStop = Schemas['NearbyStopResponse']
export type ArtistSummary = Schemas['ArtistSummaryResponse']
export type ArtistDetail = Schemas['ArtistDetailResponse']
export type PromoterDetail = Schemas['PromoterDetailResponse']
export type Regular = Schemas['RegularResponse']
export type PromoterListItem = Schemas['PromoterListItemResponse']
export type GenreTag = Schemas['GenreTagResponse']
export type ImageSource = Schemas['ImageSourceResponse']
export type EventPage = Schemas['EventListPage']
export type VenuePage = Schemas['PageResponseVenueListItemResponse']
export type PromoterPage = Schemas['PageResponsePromoterListItemResponse']
export type AppMeta = Schemas['MetaResponse']
export type Festival = Schemas['FestivalResponse']
export type SearchResults = Schemas['SearchResponse']
export type Account = Schemas['AccountResponse']
export type Follow = Schemas['FollowResponse']
export type SeriesFollow = Schemas['SeriesFollowResponse']
export type AccountNotification = Schemas['NotificationResponse']
/** One of the account's open problem reports, as its account page lists them (#5308). */
export type AccountReport = Schemas['ReportResponse']
/** A page of events without the list's lead, as `/api/me/following` answers. */
export type EventSummaryPage = Schemas['PageResponseEventSummaryResponse']
