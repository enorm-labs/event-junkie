package de.norm.events.account

import de.norm.events.EVENTS_SCHEMA
import de.norm.events.common.required
import de.norm.events.event.SeriesKey
import de.norm.events.event.seriesKey
import kotlinx.coroutines.flow.toList
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.r2dbc.core.await
import org.springframework.r2dbc.core.awaitOneOrNull
import org.springframework.r2dbc.core.awaitRowsUpdated
import org.springframework.r2dbc.core.flow
import org.springframework.stereotype.Component
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** A followed night as the Following page and the export show it. [nextSlug] is its next upcoming date, null while it pauses. */
data class SeriesFollow(
    val id: UUID,
    val name: String,
    val venueSlug: String,
    val venueName: String,
    val nextSlug: String?,
    val notify: String,
    val followedAt: Instant
)

/**
 * The `kind = 'series'` rows of `accounts.follow` (V371, #6935): a recurring night at one venue, held by the venue and the
 * series key, since nothing stores a series. The key is computed by the same SQL as the event page's `moreDates`.
 */
@Component
class SeriesFollowStore(
    private val db: DatabaseClient
) {
    /** The night of the event at [slug], or null when no such event exists. */
    suspend fun keyOf(slug: String): SeriesKey? =
        db
            .sql("SELECT venue_id, ${seriesKey("title")} AS series_key FROM $EVENTS_SCHEMA.event WHERE slug = :slug")
            .bind("slug", slug)
            .map { row -> SeriesKey(row.required("venue_id", Long::class.javaObjectType), row.required("series_key", String::class.java)) }
            .awaitOneOrNull()

    /** Follows the night with the bell off, as every follow starts, or leaves an existing follow as it is. */
    suspend fun follow(
        accountId: UUID,
        series: SeriesKey,
        name: String,
        now: Instant
    ) {
        db
            .sql(
                "INSERT INTO accounts.follow (account_id, kind, venue_id, query, name, created_at) " +
                    "VALUES (:account, 'series', :venue, :key, :name, :now) " +
                    "ON CONFLICT (account_id, venue_id, query) WHERE kind = 'series' DO NOTHING"
            ).bind("account", accountId)
            .bind("venue", series.venueId)
            .bind("key", series.key)
            .bind("name", name)
            .bind("now", now)
            .await()
    }

    /** Answers false when the account does not follow the night. */
    suspend fun unfollow(
        accountId: UUID,
        series: SeriesKey
    ): Boolean =
        db
            .sql("DELETE FROM accounts.follow WHERE account_id = :account AND kind = 'series' AND venue_id = :venue AND query = :key")
            .bind("account", accountId)
            .bind("venue", series.venueId)
            .bind("key", series.key)
            .fetch()
            .awaitRowsUpdated() > 0

    /** The bell of the follow, `off` or `instant`, or null when the account does not follow the night. */
    suspend fun notify(
        accountId: UUID,
        series: SeriesKey
    ): String? =
        db
            .sql("SELECT notify FROM accounts.follow WHERE account_id = :account AND kind = 'series' AND venue_id = :venue AND query = :key")
            .bind("account", accountId)
            .bind("venue", series.venueId)
            .bind("key", series.key)
            .map { row -> row.required("notify", String::class.java) }
            .awaitOneOrNull()

    /** Sets the bell of one follow. Answers false when the account does not follow the night. */
    suspend fun setNotify(
        accountId: UUID,
        series: SeriesKey,
        notify: String
    ): Boolean =
        db
            .sql("UPDATE accounts.follow SET notify = :notify WHERE account_id = :account AND kind = 'series' AND venue_id = :venue AND query = :key")
            .bind("notify", notify)
            .bind("account", accountId)
            .bind("venue", series.venueId)
            .bind("key", series.key)
            .fetch()
            .awaitRowsUpdated() > 0

    /** Every night the account follows whose venue still exists, by name, each with its next date from [today]. */
    suspend fun list(
        accountId: UUID,
        today: LocalDate
    ): List<SeriesFollow> =
        db
            .sql(
                "SELECT f.id, f.name, v.slug AS venue_slug, v.name AS venue_name, f.notify, f.created_at, " +
                    "(SELECT e.slug FROM $EVENTS_SCHEMA.event e WHERE e.venue_id = f.venue_id AND ${seriesKey("e.title")} = f.query " +
                    "AND e.event_date >= :today AND e.status NOT IN ('CANCELLED', 'POSTPONED') " +
                    "ORDER BY e.event_date, e.start_time NULLS LAST, e.id LIMIT 1) AS next_slug " +
                    "FROM accounts.follow f JOIN $EVENTS_SCHEMA.venue v ON v.id = f.venue_id " +
                    "WHERE f.account_id = :account AND f.kind = 'series' ORDER BY lower(f.name), f.created_at"
            ).bind("account", accountId)
            .bind("today", today)
            .map { row ->
                SeriesFollow(
                    id = row.required("id", UUID::class.java),
                    name = row.required("name", String::class.java),
                    venueSlug = row.required("venue_slug", String::class.java),
                    venueName = row.required("venue_name", String::class.java),
                    nextSlug = row.get("next_slug", String::class.java),
                    notify = row.required("notify", String::class.java),
                    followedAt = row.required("created_at", Instant::class.java)
                )
            }.flow()
            .toList()

    /** Unfollows by the row's id, so the Following page reaches a night with no upcoming date. False when it is not the account's. */
    suspend fun unfollow(
        accountId: UUID,
        id: UUID
    ): Boolean =
        db
            .sql("DELETE FROM accounts.follow WHERE id = :id AND account_id = :account AND kind = 'series'")
            .bind("id", id)
            .bind("account", accountId)
            .fetch()
            .awaitRowsUpdated() > 0

    /** Sets the bell by the row's id. False when it is not the account's. */
    suspend fun setNotify(
        accountId: UUID,
        id: UUID,
        notify: String
    ): Boolean =
        db
            .sql("UPDATE accounts.follow SET notify = :notify WHERE id = :id AND account_id = :account AND kind = 'series'")
            .bind("notify", notify)
            .bind("id", id)
            .bind("account", accountId)
            .fetch()
            .awaitRowsUpdated() > 0

    /** The followed nights, for the event search's feed. */
    suspend fun keys(accountId: UUID): List<SeriesKey> =
        db
            .sql("SELECT venue_id, query FROM accounts.follow WHERE account_id = :account AND kind = 'series'")
            .bind("account", accountId)
            .map { row -> SeriesKey(row.required("venue_id", Long::class.javaObjectType), row.required("query", String::class.java)) }
            .flow()
            .toList()

    /** Every series follow, for the `bff.accounts.series` gauge. */
    suspend fun count(): Long =
        db
            .sql("SELECT count(*) AS n FROM accounts.follow WHERE kind = 'series'")
            .map { row -> row.required("n", Long::class.javaObjectType) }
            .awaitOneOrNull() ?: 0
}
