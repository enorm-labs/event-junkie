package de.norm.events.sitemap

import de.norm.events.EVENTS_SCHEMA
import de.norm.events.common.required
import kotlinx.coroutines.reactive.awaitSingle
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.stereotype.Repository
import java.time.Clock
import java.time.Instant
import java.time.LocalDate

/**
 * The slugs each detail sitemap lists. An event is listed until it is over, by its stated end or
 * else its date (ADR-029): a past event's page still answers, but it is not worth a crawl. An
 * artist or promoter is listed while they have such an event, because a page with nothing coming
 * up is thin, and there are thousands of them. Every venue is listed. Only an event carries a
 * `lastmod` (see [SitemapXml]).
 */
@Repository
class SitemapRepository(
    private val databaseClient: DatabaseClient,
    private val clock: Clock
) {
    /** The events of one [part] of the events sitemap that are not over. */
    suspend fun events(part: EventsSitemapPart): List<SitemapEntry> {
        val today = LocalDate.now(clock)
        val (from, until) = part.range(today)
        val sql =
            "SELECT e.slug, e.content_changed_at AS lastmod FROM $EVENTS_SCHEMA.event e " +
                "WHERE $NOT_OVER AND $EVENT_END >= :from" + (if (until != null) " AND $EVENT_END < :until" else "") +
                " ORDER BY e.event_date, e.slug"
        val spec = databaseClient.sql(sql).bind("today", today).bind("from", from)
        return (if (until != null) spec.bind("until", until) else spec)
            .map { row -> SitemapEntry(row.required("slug", String::class.java), row.get("lastmod", Instant::class.java)) }
            .all()
            .collectList()
            .awaitSingle()
    }

    /** The slugs of one kind other than events, which [events] lists by part. */
    suspend fun entries(kind: SitemapKind): List<SitemapEntry> {
        val sql =
            when (kind) {
                SitemapKind.EVENTS -> {
                    error("The events sitemap is served by part")
                }

                SitemapKind.VENUES -> {
                    "SELECT v.slug FROM $EVENTS_SCHEMA.venue v ORDER BY v.slug"
                }

                SitemapKind.ARTISTS -> {
                    withUpcomingEvent("artist", "a", "event_artist", "artist_id")
                }

                SitemapKind.PROMOTERS -> {
                    withUpcomingEvent("promoter", "p", "event_promoter", "promoter_id")
                }
            }
        val spec = databaseClient.sql(sql)
        return (if (kind == SitemapKind.VENUES) spec else spec.bind("today", LocalDate.now(clock)))
            .map { row -> SitemapEntry(slug = row.required("slug", String::class.java)) }
            .all()
            .collectList()
            .awaitSingle()
    }

    private companion object {
        const val EVENT_END = "COALESCE(e.end_date, e.event_date)"
        const val NOT_OVER = "$EVENT_END >= :today"

        fun withUpcomingEvent(
            table: String,
            alias: String,
            joinTable: String,
            foreignKey: String
        ): String =
            "SELECT $alias.slug FROM $EVENTS_SCHEMA.$table $alias WHERE EXISTS (" +
                "SELECT 1 FROM $EVENTS_SCHEMA.$joinTable j JOIN $EVENTS_SCHEMA.event e ON e.id = j.event_id " +
                "WHERE j.$foreignKey = $alias.id AND $NOT_OVER) ORDER BY $alias.slug"
    }
}
