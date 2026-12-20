package de.norm.events.account

import java.time.Instant
import java.util.UUID

data class LinkRequest(
    val email: String,
    val locale: String,
    /** The page to return to after the sign-in, such as `/de/venues/sisyphos`. Anything else is ignored. */
    val next: String? = null
)

data class SignInRequest(
    val token: String
)

data class AccountResponse(
    val email: String,
    val locale: String,
    val createdAt: Instant,
    /** "Changes to my plans" (#4045): a push when an event marked as interested or going changes. */
    val changePush: Boolean,
    /** "Reminders on the day" (#4253): a push on the day of an event marked as interested or going. */
    val reminderPush: Boolean,
    /** Whether the detail pages offer "Report a problem" (#4399, #5603): true unless the operator withdrew it (#5604). */
    val canReport: Boolean,
    /** Whether the event page offers the pick for the Instagram posts: false unless the operator allowed it. */
    val canPickPosts: Boolean,
    /** Whether the event page offers to set and clear "Our pick" (#7025): false unless the operator allowed it. */
    val canPickFeatured: Boolean
) {
    companion object {
        fun of(account: Account) =
            AccountResponse(
                account.email,
                account.locale,
                account.createdAt,
                account.changePush,
                account.reminderPush,
                account.canReport,
                account.canPickPosts,
                account.canPickFeatured
            )
    }
}

/** Who the browser is signed in as, or null. Always a 200, so the SPA's check is not a console error. */
data class SessionResponse(
    val account: AccountResponse?,
    /** False while sign-up is paused (#3906): the sign-in page then says that only existing accounts get a link. */
    val signUpOpen: Boolean
)

/** Everything stored about the account (GDPR Art. 15 and 20). */
data class AccountExport(
    val exportedAt: Instant,
    val email: String,
    val locale: String,
    val createdAt: Instant,
    val lastSignInAt: Instant,
    val changePush: Boolean,
    val reminderPush: Boolean,
    val sessions: List<SessionInfo>,
    val follows: List<FollowResponse>,
    val searches: List<SavedSearchResponse>,
    /** Acts watched by MusicBrainz id that have no Berlin date yet (#5214). */
    val watches: List<WatchResponse>,
    /** Recurring nights followed by venue and title (#6935). */
    val series: List<SeriesFollowResponse>,
    val rsvps: List<RsvpResponse>,
    /** What the header's bell listed (#4078), read or not, for 30 days. */
    val notifications: List<NotificationResponse>,
    /** One per browser with push notifications on (#3894): the push service's host, never the endpoint. */
    val pushSubscriptions: List<PushSubscriptionInfo>,
    /** The passkeys (#3888): name and dates, never the key. */
    val passkeys: List<PasskeyInfo>,
    /** The open problem reports (#4399). Resolving one deletes it. */
    val reports: List<ReportResponse>,
    /** When the private calendar link was made (#4023), or null when there is none. Never the token. */
    val calendarLinkCreatedAt: Instant?
)

data class NotifyRequest(
    val notify: String
)

/** How many follows the bulk bell changed. */
data class NotifyCount(
    val changed: Long
)

/** [notify] is the bell, `off` or `instant` (#4077), and null when not [following]. */
data class FollowState(
    val following: Boolean,
    val notify: String?
)

/** One thing the account follows. [kind] is `artist`, `venue` or `promoter`; [notify] is `off` or `instant`, the bell (#3894). */
data class FollowResponse(
    val kind: String,
    val slug: String,
    val name: String,
    val notify: String,
    val followedAt: Instant
) {
    companion object {
        fun of(follow: FollowedEntity) = FollowResponse(follow.kind.tag, follow.slug, follow.name, follow.notify, follow.followedAt)
    }
}

/** An act the account watches by its MusicBrainz id, before it has a Berlin date (#5214). [name] is the one MusicBrainz gave when it was picked. */
data class WatchResponse(
    val mbid: String,
    val name: String,
    val notify: String,
    val watchedAt: Instant
) {
    companion object {
        fun of(watch: Watch) = WatchResponse(watch.mbid, watch.name, watch.notify, watch.watchedAt)
    }
}

/**
 * A recurring night the account follows (#6935). [name] is the title it had when followed; [nextSlug] is its next date,
 * null while the night pauses.
 */
data class SeriesFollowResponse(
    val id: UUID,
    val name: String,
    val venueSlug: String,
    val venueName: String,
    val nextSlug: String?,
    val notify: String,
    val followedAt: Instant
) {
    companion object {
        fun of(follow: SeriesFollow) =
            SeriesFollowResponse(follow.id, follow.name, follow.venueSlug, follow.venueName, follow.nextSlug, follow.notify, follow.followedAt)
    }
}

/** What watching an id did: a `watch`, or an `artist` follow when an artist row already carries the id, with its [slug]. */
data class WatchOutcome(
    val kind: String,
    val slug: String?
)

/** One MusicBrainz candidate for the picker. [followSlug] names the artist row that already carries the id, so the picker offers a follow instead. */
data class MusicBrainzCandidateResponse(
    val mbid: String,
    val name: String,
    val type: String?,
    val country: String?,
    val disambiguation: String?,
    val followSlug: String?
)

data class SavedSearchRequest(
    val name: String,
    /** The events list's query string, such as `genre=techno&district=neukoelln&when=weekend`. */
    val query: String
)

data class SavedSearchRename(
    val name: String
)

/** A saved search (#3890). [query] is normalised: keys and values sorted. */
data class SavedSearchResponse(
    val id: UUID,
    val name: String,
    val query: String,
    val savedAt: Instant
) {
    companion object {
        fun of(search: SavedSearch) = SavedSearchResponse(search.id, search.name, search.query, search.savedAt)
    }
}
