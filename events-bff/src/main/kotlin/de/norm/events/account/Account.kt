package de.norm.events.account

import java.time.Instant
import java.util.UUID

/**
 * A row of `accounts.account`. [locale] is the language of every mail to it, `de` or `en`. [lastSignInAt] is the last use: a sign-in,
 * or a session renewed at most daily (#3905). [changePush] is the "Changes to my plans" switch (#4045), [reminderPush]
 * "Reminders on the day" (#4253). [canReport] is true unless the operator withdrew "Report a problem" (#4399, #5604) through the importer's admin API.
 * [reportCapExempt] lifts the cap on open reports for the operator's own account, [canPickPosts] shows it the pick
 * button for the Instagram posts, and [canPickFeatured] the one for "Our pick" (#7025), all set the same way.
 */
data class Account(
    val id: UUID,
    val email: String,
    val locale: String,
    val createdAt: Instant,
    val lastSignInAt: Instant,
    val changePush: Boolean = true,
    val reminderPush: Boolean = true,
    val canReport: Boolean = true,
    val reportCapExempt: Boolean = false,
    val canPickPosts: Boolean = false,
    val canPickFeatured: Boolean = false
) {
    /** The address stays out of `toString`, so an account logged by accident does not carry it. */
    override fun toString(): String = "Account(id=$id)"
}

/** A row of `accounts.session`, as the export shows it: never the token. */
data class SessionInfo(
    val createdAt: Instant,
    val lastSeenAt: Instant,
    val expiresAt: Instant
)
