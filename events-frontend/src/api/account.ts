import type { Locale } from '@/i18n/locales'
import { api, ApiError, unwrap } from './client'
import type { operations } from './schema'
import type {
  Account,
  AccountNotification,
  AccountReport,
  EventSummary,
  EventSummaryPage,
  Follow,
  SeriesFollow,
} from './types'
import {
  creationOptions,
  credentialJson,
  requestOptions,
  signalAcceptedPasskeys,
  signalUnknownPasskey,
  type AcceptedPasskeys,
  type CreationOptionsJson,
  type RequestOptionsJson,
} from '@/lib/webauthn'

/**
 * The sign-in and account calls (#3887, ADR-053). Each write needs the CSRF cookie first, so every
 * page that writes calls {@link prepareCsrf} when it mounts.
 */

/** Sets the `XSRF-TOKEN` cookie. Only these pages ask for it, so no other page stores a cookie. */
export async function prepareCsrf(): Promise<void> {
  await unwrap(api.GET('/api/auth/csrf'))
}

/** Who this browser is signed in as, or null, and whether new accounts can be created (#3906). */
export async function fetchSessionState(): Promise<{
  account: Account | null
  signUpOpen: boolean
}> {
  const session = await unwrap(api.GET('/api/auth/session'))
  return { account: session?.account ?? null, signUpOpen: session?.signUpOpen ?? true }
}

/** Who this browser is signed in as, or null. */
export async function fetchSession(): Promise<Account | null> {
  return (await fetchSessionState()).account
}

/**
 * Sends a sign-in link. The answer is the same whether or not the address has an account. [next] is
 * the page the link returns to; the BFF keeps it only when it is a page of this site (#3889).
 */
export async function requestLink(email: string, locale: Locale, next?: string): Promise<void> {
  await unwrap(api.POST('/api/auth/link', { body: { email, locale, next } }))
}

/** Uses the link's token. A 401 means it was used, expired or never issued. */
export async function signIn(token: string): Promise<Account> {
  return unwrap(api.POST('/api/auth/sign-in', { body: { token } }))
}

/** The account, or a 401 when this browser is not signed in. */
export async function fetchAccount(): Promise<Account> {
  return unwrap(api.GET('/api/me'))
}

export async function signOut(): Promise<void> {
  await unwrap(api.POST('/api/me/sign-out'))
}

export async function signOutEverywhere(): Promise<void> {
  await unwrap(api.POST('/api/me/sign-out-everywhere'))
}

/**
 * Deletes the account. Once that succeeded, the password manager hears that none of its passkeys is accepted any more
 * (#4954); the ids are read first, because afterwards there is no session to read them with.
 */
export async function deleteAccount(): Promise<void> {
  const accepted = await fetchAcceptedPasskeys().catch(() => null)
  await unwrap(api.DELETE('/api/me'))
  if (accepted) await signalAcceptedPasskeys({ ...accepted, allAcceptedCredentialIds: [] })
}

/** A plain link, so the browser downloads the JSON with its own cookie and file name. */
export const EXPORT_URL = '/api/me/export'

/** What an account can follow (#3889). */
export type FollowKind = 'artist' | 'venue' | 'promoter'

/**
 * What a follow button or bell can aim at: an entity by its slug, a recurring night (#6935) by the slug of one of its
 * dates, or a followed night by the follow's id (`series-follow`), which reaches a night with no upcoming date.
 */
export type FollowTarget = FollowKind | 'series' | 'series-follow'

/** Everything the account follows, by name. */
export async function fetchFollows(): Promise<Follow[]> {
  return unwrap(api.GET('/api/me/follows'))
}

/** The bell of the follow (#4077), or null when the account does not follow it. */
export async function fetchFollowNotify(kind: FollowTarget, slug: string): Promise<Notify | null> {
  const state = await unwrap(
    kind === 'series'
      ? api.GET('/api/me/series/{eventSlug}', { params: { path: { eventSlug: slug } } })
      : api.GET('/api/me/follows/{kind}/{slug}', { params: { path: { kind, slug } } }),
  )
  if (state.following !== true) return null
  return state.notify === 'instant' ? 'instant' : 'off'
}

export async function follow(kind: FollowTarget, slug: string): Promise<void> {
  await unwrap(
    kind === 'series'
      ? api.PUT('/api/me/series/{eventSlug}', { params: { path: { eventSlug: slug } } })
      : api.PUT('/api/me/follows/{kind}/{slug}', { params: { path: { kind, slug } } }),
  )
}

export async function unfollow(kind: FollowTarget, slug: string): Promise<void> {
  if (kind === 'series-follow') {
    await unwrap(api.DELETE('/api/me/series-follows/{id}', { params: { path: { id: slug } } }))
    return
  }
  await unwrap(
    kind === 'series'
      ? api.DELETE('/api/me/series/{eventSlug}', { params: { path: { eventSlug: slug } } })
      : api.DELETE('/api/me/follows/{kind}/{slug}', { params: { path: { kind, slug } } }),
  )
}

/** The recurring nights the account follows (#6935), by name, each with its next date. */
export async function fetchSeriesFollows(): Promise<SeriesFollow[]> {
  return unwrap(api.GET('/api/me/series'))
}

/** The bell of one follow (#3894): `instant` pushes its new dates to every browser with notifications on. */
export type Notify = 'off' | 'instant'

export async function setNotify(kind: FollowTarget, slug: string, notify: Notify): Promise<void> {
  if (kind === 'series-follow') {
    await unwrap(
      api.PUT('/api/me/series-follows/{id}/notify', {
        params: { path: { id: slug } },
        body: { notify },
      }),
    )
    return
  }
  await unwrap(
    kind === 'series'
      ? api.PUT('/api/me/series/{eventSlug}/notify', {
          params: { path: { eventSlug: slug } },
          body: { notify },
        })
      : api.PUT('/api/me/follows/{kind}/{slug}/notify', {
          params: { path: { kind, slug } },
          body: { notify },
        }),
  )
}

/** Every bell at once, as the account page offers when notifications first go on. Answers how many changed. */
export async function setAllNotify(notify: Notify): Promise<number> {
  const result = await unwrap(api.PUT('/api/me/follows/notify', { body: { notify } }))
  return result.changed ?? 0
}

/** The key a browser subscribes with, or null when this cluster sends no push (ADR-055). */
export async function fetchPushKey(): Promise<string | null> {
  const settings = await unwrap(api.GET('/api/me/push'))
  return settings.publicKey ?? null
}

/** Hands this browser's subscription to the BFF, in the shape `PushSubscription.toJSON()` gives. */
export async function savePushSubscription(subscription: PushSubscriptionJSON): Promise<void> {
  await unwrap(
    api.PUT('/api/me/push', {
      body: {
        endpoint: subscription.endpoint ?? '',
        keys: { p256dh: subscription.keys?.p256dh ?? '', auth: subscription.keys?.auth ?? '' },
      },
    }),
  )
}

/** "Changes to my plans" (#4045): pushes about events the account marked, for the account rather than the browser. */
export async function setChangePush(enabled: boolean): Promise<void> {
  await unwrap(api.PUT('/api/me/push/changes', { body: { enabled } }))
}

/** "Reminders on the day" (#4253): a push on the day of an event the account marked, for the account rather than the browser. */
export async function setReminderPush(enabled: boolean): Promise<void> {
  await unwrap(api.PUT('/api/me/push/reminders', { body: { enabled } }))
}

export async function forgetPushSubscription(endpoint: string): Promise<void> {
  await unwrap(api.POST('/api/me/push/unsubscribe', { body: { endpoint } }))
}

/** The events list's filters, range and sort, which the Following list takes too (#4079). */
export type FollowingQuery = Omit<
  NonNullable<operations['following']['parameters']['query']>,
  'page' | 'size'
>

/** Upcoming events of everything the account follows, narrowed by [query]. */
export async function fetchFollowing(
  page = 0,
  query: FollowingQuery = {},
): Promise<EventSummaryPage> {
  return unwrap(api.GET('/api/me/following', { params: { query: { ...query, page, size: 20 } } }))
}

/** Today's events of everything the account follows, a running night included (#3922). */
export async function fetchFollowingToday(): Promise<EventSummary[]> {
  return unwrap(api.GET('/api/me/following/today'))
}

/** A saved search (#3890): the events list's query string under a name. */
export interface SavedSearch {
  id: string
  name: string
  query: string
}

function savedSearch(item: { id?: string; name?: string; query?: string }): SavedSearch[] {
  return item.id && item.name && item.query
    ? [{ id: item.id, name: item.name, query: item.query }]
    : []
}

export async function fetchSearches(): Promise<SavedSearch[]> {
  return (await unwrap(api.GET('/api/me/searches'))).flatMap(savedSearch)
}

/** Saves [query]; saving the same filters again answers the first search. */
export async function saveSearch(name: string, query: string): Promise<SavedSearch> {
  const [saved] = savedSearch(await unwrap(api.POST('/api/me/searches', { body: { name, query } })))
  if (!saved) throw new Error('The saved search came back incomplete')
  return saved
}

export async function renameSearch(id: string, name: string): Promise<void> {
  await unwrap(api.PATCH('/api/me/searches/{id}', { params: { path: { id } }, body: { name } }))
}

export async function deleteSearch(id: string): Promise<void> {
  await unwrap(api.DELETE('/api/me/searches/{id}', { params: { path: { id } } }))
}

/** An act MusicBrainz knows, to watch (#5214). `followSlug` names the artist on this site that already carries it. */
export interface MusicBrainzCandidate {
  mbid: string
  name: string
  type?: string
  country?: string
  disambiguation?: string
  followSlug?: string
}

/** An act the account watches by its MusicBrainz id, before it has a Berlin date (#5214). */
export interface Watch {
  mbid: string
  name: string
}

/**
 * The MusicBrainz candidates for [query]. The BFF asks MusicBrainz from the server, so the visitor's address never
 * reaches it; a 503 means MusicBrainz did not answer.
 */
export async function searchMusicBrainz(query: string): Promise<MusicBrainzCandidate[]> {
  const found = await unwrap(
    api.GET('/api/me/musicbrainz/artists', { params: { query: { q: query } } }),
  )
  return found.flatMap((item) =>
    item.mbid && item.name
      ? [
          {
            mbid: item.mbid,
            name: item.name,
            type: item.type ?? undefined,
            country: item.country ?? undefined,
            disambiguation: item.disambiguation ?? undefined,
            followSlug: item.followSlug ?? undefined,
          },
        ]
      : [],
  )
}

export async function fetchWatches(): Promise<Watch[]> {
  return (await unwrap(api.GET('/api/me/watches'))).flatMap((item) =>
    item.mbid && item.name ? [{ mbid: item.mbid, name: item.name }] : [],
  )
}

/** Watches the act, or follows the artist when one on this site carries the id: then its slug comes back. */
export async function watchAct(mbid: string): Promise<{ followed: string | null }> {
  const outcome = await unwrap(api.PUT('/api/me/watches/{mbid}', { params: { path: { mbid } } }))
  return { followed: outcome.kind === 'artist' ? (outcome.slug ?? null) : null }
}

export async function unwatchAct(mbid: string): Promise<void> {
  await unwrap(api.DELETE('/api/me/watches/{mbid}', { params: { path: { mbid } } }))
}

/** Interested or going (#3892): private to the account. */
export type RsvpStatus = 'interested' | 'going'

/** The account's RSVPs as event slug to status. */
export async function fetchRsvps(): Promise<Record<string, RsvpStatus>> {
  return (await unwrap(api.GET('/api/me/rsvps'))) as Record<string, RsvpStatus>
}

export async function setRsvp(slug: string, status: RsvpStatus): Promise<void> {
  await unwrap(api.PUT('/api/me/rsvps/{slug}', { params: { path: { slug } }, body: { status } }))
}

export async function withdrawRsvp(slug: string): Promise<void> {
  await unwrap(api.DELETE('/api/me/rsvps/{slug}', { params: { path: { slug } } }))
}

/** The slugs of the events picked for the Instagram posts. A 403 for an account the operator did not allow. */
export async function fetchPostPicks(): Promise<string[]> {
  return unwrap(api.GET('/api/me/post-picks'))
}

export async function addPostPick(slug: string): Promise<void> {
  await unwrap(api.PUT('/api/me/post-picks/{slug}', { params: { path: { slug } } }))
}

export async function removePostPick(slug: string): Promise<void> {
  await unwrap(api.DELETE('/api/me/post-picks/{slug}', { params: { path: { slug } } }))
}

/**
 * Whether the event is "Our pick" now. The public event answer can be two minutes old, this one is
 * never cached. A 403 for an account the operator did not allow.
 */
export async function fetchFeaturedPick(slug: string): Promise<boolean> {
  const pick = await unwrap(
    api.GET('/api/me/featured-picks/{slug}', { params: { path: { slug } } }),
  )
  return pick.featured
}

/**
 * Makes the event "Our pick" until the end of its last day (#7025). A 403 for an account the
 * operator did not allow, a 409 when the event is over.
 */
export async function addFeaturedPick(slug: string): Promise<void> {
  await unwrap(api.PUT('/api/me/featured-picks/{slug}', { params: { path: { slug } } }))
}

/** Takes "Our pick" off the event, also one the admin app set. */
export async function removeFeaturedPick(slug: string): Promise<void> {
  await unwrap(api.DELETE('/api/me/featured-picks/{slug}', { params: { path: { slug } } }))
}

/** What a report is about (#5603), as its page's path names it. */
export type ReportKind = 'events' | 'artists' | 'promoters' | 'venues'

/** The event boxes of "Report a problem" (#4399), in the order the form shows them. */
const REPORT_PROBLEMS = [
  'ARTISTS',
  'PROMOTER',
  'GENRE',
  'EVENT_TYPE',
  'FEATURES',
  'DATE_TIME',
  'TEXT',
  'STATUS',
  'PRICE_TICKETS',
  'NOT_AN_EVENT',
] as const

/** The boxes of an act, a promoter and a venue (#5603). The BFF refuses a box another kind owns. */
const ARTIST_REPORT_PROBLEMS = ['NAME', 'WRONG_ACT', 'GENRE', 'LINKS', 'TEXT', 'IMAGE'] as const
const PROMOTER_REPORT_PROBLEMS = ['NAME', 'LINKS', 'TEXT', 'NOT_A_PROMOTER'] as const
const VENUE_REPORT_PROBLEMS = ['NAME', 'ADDRESS', 'LINKS', 'TEXT', 'CLOSED'] as const

/** A hint, not a problem, set apart below an event's boxes: the details are on the event's image. */
export const REPORT_HINT = 'ON_IMAGE'

/**
 * Names of earlier event forms. A stored report can hold them, and an edit keeps them; the form
 * shows no box for them. `OTHER` is also what the BFF stores for a note with no box.
 */
const OLD_REPORT_PROBLEMS = [
  'TITLE',
  'DESCRIPTION',
  'TYPE_GENRE',
  'DUPLICATE',
  'OTHER',
  'QUESTION',
] as const

export type ReportProblem =
  | (typeof REPORT_PROBLEMS)[number]
  | (typeof ARTIST_REPORT_PROBLEMS)[number]
  | (typeof PROMOTER_REPORT_PROBLEMS)[number]
  | (typeof VENUE_REPORT_PROBLEMS)[number]
  | typeof REPORT_HINT
  | (typeof OLD_REPORT_PROBLEMS)[number]

/** The boxes the form shows for each kind. */
export const REPORT_PROBLEMS_BY_KIND: Record<ReportKind, readonly ReportProblem[]> = {
  events: REPORT_PROBLEMS,
  artists: ARTIST_REPORT_PROBLEMS,
  promoters: PROMOTER_REPORT_PROBLEMS,
  venues: VENUE_REPORT_PROBLEMS,
}

/** The account's open report on a subject, as the form pre-fills it. */
export interface OpenReport {
  problems: ReportProblem[]
  note: string
}

/** The key of a subject's report in `fetchReports`' answer: its page's path without the slash. */
export const reportKey = (kind: ReportKind, slug: string) => `${kind}/${slug}`

/** The account's open problem reports, by `reportKey`. Only accounts that may report have any. */
export async function fetchReports(): Promise<Record<string, OpenReport>> {
  return Object.fromEntries(
    (await fetchReportList()).map((r) => [
      reportKey(r.kind as ReportKind, r.slug ?? ''),
      { problems: (r.problems ?? []) as ReportProblem[], note: r.note ?? '' },
    ]),
  )
}

/** The account's open problem reports as a list, newest change first, for its account page (#5308). */
export async function fetchReportList(): Promise<AccountReport[]> {
  return (await unwrap(api.GET('/api/me/reports'))) ?? []
}

export async function saveReport(
  kind: ReportKind,
  slug: string,
  report: OpenReport,
): Promise<void> {
  const note = report.note.trim()
  await unwrap(
    api.PUT('/api/me/reports/{kind}/{slug}', {
      params: { path: { kind, slug } },
      body: { problems: report.problems, note: note || undefined },
    }),
  )
}

export async function withdrawReport(kind: ReportKind, slug: string): Promise<void> {
  await unwrap(api.DELETE('/api/me/reports/{kind}/{slug}', { params: { path: { kind, slug } } }))
}

/** RSVPed events not over yet, by date. */
export async function fetchRsvpUpcoming(page = 0): Promise<EventSummaryPage> {
  return unwrap(api.GET('/api/me/rsvps/upcoming', { params: { query: { page, size: 20 } } }))
}

/** RSVPed events that are over, latest first. */
export async function fetchRsvpPast(page = 0): Promise<EventSummaryPage> {
  return unwrap(api.GET('/api/me/rsvps/past', { params: { query: { page } } }))
}

/** RSVPed events in an inclusive date range, for the calendar view. */
export async function fetchRsvpCalendar(from: string, to: string): Promise<EventSummary[]> {
  return unwrap(api.GET('/api/me/rsvps/calendar', { params: { query: { from, to } } }))
}

/** The account's private calendar link (#4023). A link made before #6771 has a date and no token. */
export type CalendarLink = { createdAt: string | null; token: string | null }

export async function fetchCalendarLink(): Promise<CalendarLink> {
  const link = await unwrap(api.GET('/api/me/calendar-token'))
  return { createdAt: link.createdAt ?? null, token: link.token ?? null }
}

/** Makes a new private calendar link and answers its token. The old link stops working. */
export async function createCalendarLink(): Promise<string> {
  return (await unwrap(api.POST('/api/me/calendar-token'))).token
}

export async function revokeCalendarLink(): Promise<void> {
  await unwrap(api.DELETE('/api/me/calendar-token'))
}

/** The site-relative path of the private feed, for `CalendarSubscribeMenu`. */
export function calendarLinkPath(token: string, locale: Locale): string {
  return `/api/calendar/rsvps.ics?${new URLSearchParams({ token, locale })}`
}

/** A passkey of the account (#3888), as the account page lists it: never the key. */
export type Passkey = { id: string; name: string; createdAt: string; lastUsedAt?: string }

/** The ids the password manager may keep for this account, or null for an account that never made a passkey (a 204). */
async function fetchAcceptedPasskeys(): Promise<AcceptedPasskeys | null> {
  const accepted = await unwrap(api.GET('/api/me/passkeys/accepted'))
  return accepted?.rpId && accepted.userId
    ? {
        rpId: accepted.rpId,
        userId: accepted.userId,
        allAcceptedCredentialIds: accepted.allAcceptedCredentialIds ?? [],
      }
    : null
}

/** Sends the password manager the account's current passkeys. Errors stay silent: the list on the page is what counts. */
export async function syncAcceptedPasskeys(): Promise<void> {
  const accepted = await fetchAcceptedPasskeys().catch(() => null)
  if (accepted) await signalAcceptedPasskeys(accepted)
}

export async function fetchPasskeys(): Promise<Passkey[]> {
  return (await unwrap(api.GET('/api/me/passkeys'))).flatMap((p) =>
    p.id && p.name && p.createdAt
      ? [{ id: p.id, name: p.name, createdAt: p.createdAt, lastUsedAt: p.lastUsedAt ?? undefined }]
      : [],
  )
}

/**
 * Makes a passkey on this device and stores it. Throws a `NotAllowedError` when the visitor closes the browser's
 * dialog, and an `ApiError` 409 at the account's limit.
 */
export async function addPasskey(name: string): Promise<void> {
  const options = (await unwrap(api.POST('/api/me/passkeys/options'))) as CreationOptionsJson
  const credential = (await navigator.credentials.create({
    publicKey: creationOptions(options),
  })) as PublicKeyCredential
  await unwrap(
    api.POST('/api/me/passkeys', { body: { name, credential: credentialJson(credential) } }),
  )
}

export async function renamePasskey(id: string, name: string): Promise<void> {
  await unwrap(api.PATCH('/api/me/passkeys/{id}', { params: { path: { id } }, body: { name } }))
}

export async function deletePasskey(id: string): Promise<void> {
  await unwrap(api.DELETE('/api/me/passkeys/{id}', { params: { path: { id } } }))
}

/**
 * Signs in with a passkey. [mediation] `conditional` waits for the visitor to pick one in the address field's
 * autofill; [signal] ends that wait. A 404 means the site holds no such passkey, and the browser hears so; a 401 means it
 * did not verify.
 */
export async function signInWithPasskey(
  mediation?: CredentialMediationRequirement,
  signal?: AbortSignal,
): Promise<Account> {
  const options = (await unwrap(api.POST('/api/auth/passkey/options'))) as RequestOptionsJson
  const credential = (await navigator.credentials.get({
    publicKey: requestOptions(options),
    mediation,
    signal,
  })) as PublicKeyCredential
  try {
    return await unwrap(
      api.POST('/api/auth/passkey/sign-in', { body: { credential: credentialJson(credential) } }),
    )
  } catch (e) {
    if (e instanceof ApiError && e.status === 404)
      await signalUnknownPasskey(options.rpId, credential.id)
    throw e
  }
}

/** The newest 20 notifications under the header's bell (#4078), read or not. */
export async function fetchNotifications(): Promise<AccountNotification[]> {
  return unwrap(api.GET('/api/me/notifications'))
}

/** One page of the notifications page (#4169), and the cursor of the next one, or null on the last. */
export async function fetchNotificationPage(options: {
  limit: number
  before?: string
  unread?: boolean
}): Promise<{ entries: AccountNotification[]; next: string | null }> {
  const { data, error, response } = await api.GET('/api/me/notifications', {
    params: {
      query: { limit: options.limit, before: options.before, unread: options.unread || undefined },
    },
  })
  if (!response.ok || error !== undefined) {
    throw new ApiError(response.status, `Request failed with status ${response.status}`)
  }
  return { entries: data ?? [], next: response.headers.get('Next-Cursor') }
}

export async function fetchUnreadCount(): Promise<number> {
  return (await unwrap(api.GET('/api/me/notifications/unread-count'))).count ?? 0
}

export async function markNotificationRead(id: string): Promise<void> {
  await unwrap(api.POST('/api/me/notifications/{id}/read', { params: { path: { id } } }))
}

export async function markAllNotificationsRead(): Promise<void> {
  await unwrap(api.POST('/api/me/notifications/read'))
}
