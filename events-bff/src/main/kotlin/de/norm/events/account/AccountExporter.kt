package de.norm.events.account

import org.springframework.stereotype.Component
import java.time.Clock
import java.time.LocalDate

/**
 * Everything stored about an account, for the export (GDPR Art. 15 and 20). A feature that stores something per account
 * adds it here, so the export cannot miss it.
 */
@Component
@Suppress("LongParameterList") // One store per kind of account data, so the export cannot miss one, and the clock.
class AccountExporter(
    private val sessionRows: SessionStore,
    private val follows: FollowStore,
    private val searches: SavedSearchStore,
    private val watches: WatchStore,
    private val series: SeriesFollowStore,
    private val rsvps: RsvpStore,
    private val notifications: NotificationStore,
    private val pushes: PushSubscriptionStore,
    private val passkeys: PasskeyStore,
    private val reports: ReportStore,
    private val calendarTokens: CalendarTokenStore,
    private val clock: Clock
) {
    suspend fun export(account: Account) =
        AccountExport(
            exportedAt = clock.instant(),
            email = account.email,
            locale = account.locale,
            createdAt = account.createdAt,
            lastSignInAt = account.lastSignInAt,
            changePush = account.changePush,
            reminderPush = account.reminderPush,
            sessions = sessionRows.sessions(account.id),
            follows = follows.list(account.id).map(FollowResponse::of),
            searches = searches.list(account.id).map(SavedSearchResponse::of),
            watches = watches.list(account.id).map(WatchResponse::of),
            series = series.list(account.id, LocalDate.now(clock)).map(SeriesFollowResponse::of),
            rsvps = rsvps.list(account.id).map(RsvpResponse::of),
            notifications = notifications.list(account.id, Int.MAX_VALUE).map(NotificationResponse::of),
            pushSubscriptions = pushes.list(account.id),
            passkeys = passkeys.list(account.id),
            reports = reports.list(account.id).map(ReportResponse::of),
            calendarLinkCreatedAt = calendarTokens.current(account.id)?.createdAt
        )
}
