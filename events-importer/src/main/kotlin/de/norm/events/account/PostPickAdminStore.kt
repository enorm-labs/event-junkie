package de.norm.events.account

import de.norm.events.EVENTS_SCHEMA
import de.norm.events.common.required
import kotlinx.coroutines.flow.toList
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.r2dbc.core.awaitOneOrNull
import org.springframework.r2dbc.core.flow
import org.springframework.stereotype.Repository
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** One picked event as the operator reads it. */
data class PostPickRow(
    val slug: String,
    val title: String,
    val eventDate: LocalDate,
    val venue: String,
    val pickedAt: Instant
)

/** The picks of `accounts.post_pick` (V374), and the flags `can_pick_posts` and `can_pick_featured` (V379). The BFF writes the picks; this reads them. */
@Repository
class PostPickAdminStore(
    private val databaseClient: DatabaseClient
) {
    /** The picked events from [from] on, by date. */
    suspend fun list(from: LocalDate): List<PostPickRow> =
        databaseClient
            .sql(
                """
                SELECT e.slug, e.title, e.event_date, v.name AS venue, p.picked_at
                FROM accounts.post_pick p
                JOIN $EVENTS_SCHEMA.event e ON e.id = p.event_id
                JOIN $EVENTS_SCHEMA.venue v ON v.id = e.venue_id
                WHERE e.event_date >= :from
                ORDER BY e.event_date, e.slug
                """.trimIndent()
            ).bind("from", from)
            .map { row, _ ->
                PostPickRow(
                    slug = row.required("slug", String::class.java),
                    title = row.required("title", String::class.java),
                    eventDate = row.required("event_date", LocalDate::class.java),
                    venue = row.required("venue", String::class.java),
                    pickedAt = row.required("picked_at", Instant::class.java)
                )
            }.flow()
            .toList()

    /** Sets `can_pick_posts` on the account with this address. Answers its id, or null when no account has it. */
    suspend fun setCanPick(
        email: String,
        enabled: Boolean
    ): UUID? = setFlag("can_pick_posts", email, enabled)

    /** Sets `can_pick_featured` the same way. */
    suspend fun setCanPickFeatured(
        email: String,
        enabled: Boolean
    ): UUID? = setFlag("can_pick_featured", email, enabled)

    /** [column] is one of the two names above, never input. */
    private suspend fun setFlag(
        column: String,
        email: String,
        enabled: Boolean
    ): UUID? =
        databaseClient
            .sql("UPDATE accounts.account SET $column = :enabled WHERE lower(email) = lower(:email) RETURNING id")
            .bind("enabled", enabled)
            .bind("email", email.trim())
            .map { row, _ -> row.required("id", UUID::class.java) }
            .awaitOneOrNull()
}
