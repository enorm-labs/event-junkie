package de.norm.events.event

import de.norm.events.EVENTS_SCHEMA
import de.norm.events.common.required
import de.norm.events.promoter.PromoterKind
import io.r2dbc.spi.Readable
import kotlinx.coroutines.reactive.awaitSingle
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.stereotype.Repository

/**
 * The acts and promoters that share nights, counted from `event_artist` and `event_promoter` (#7373). Nothing is stored:
 * a pair is a regular while the events say so. Past and upcoming nights both count, a cancelled one does not.
 *
 * A pair counts calendar months, not nights: a tour booked on two dates in a row, or an early and a late show, is one
 * booking. On the dev data in December 2026 most two-night pairs of the booking agencies were such runs.
 *
 * A promoter of an [EXCLUDED_KINDS] kind is never paired: a venue or a sponsor credited on every night would list the
 * whole programme, and an act credited as its own presenter would list itself.
 */
@Repository
class RegularsRepository(
    private val databaseClient: DatabaseClient
) {
    /** The acts who played the nights of the promoter at [promoterSlug] in at least [MIN_MONTHS] months, most months first. */
    suspend fun artistsOf(
        promoterSlug: String,
        limit: Int
    ): List<RegularResponse> = query(ARTISTS_OF_PROMOTER, promoterSlug, limit)

    /** The promoters whose nights the act at [artistSlug] played in at least [MIN_MONTHS] months, most months first. */
    suspend fun promotersOf(
        artistSlug: String,
        limit: Int
    ): List<RegularResponse> = query(PROMOTERS_OF_ARTIST, artistSlug, limit)

    private suspend fun query(
        sql: String,
        slug: String,
        limit: Int
    ): List<RegularResponse> =
        databaseClient
            .sql(sql)
            .bind("slug", slug)
            .bind("excludedKinds", EXCLUDED_KINDS.map { it.slug })
            .bind("cancelled", EventStatus.CANCELLED.name)
            .bind("minMonths", MIN_MONTHS)
            .bind("limit", limit)
            .map { row: Readable ->
                RegularResponse(
                    slug = row.required("slug", String::class.java),
                    name = row.required("name", String::class.java),
                    monthCount = row.required("months", Long::class.javaObjectType).toInt()
                )
            }.all()
            .collectList()
            .awaitSingle()

    companion object {
        /** One shared month is a guest spot or one run of dates, not a relationship. */
        const val MIN_MONTHS = 2L

        val EXCLUDED_KINDS = listOf(PromoterKind.ARTIST, PromoterKind.VENUE, PromoterKind.MEDIA, PromoterKind.SPONSOR)

        private const val MONTHS = "COUNT(DISTINCT date_trunc('month', e.event_date))"

        private const val PAIRS =
            "FROM $EVENTS_SCHEMA.event_promoter ep " +
                "JOIN $EVENTS_SCHEMA.promoter p ON p.id = ep.promoter_id " +
                "JOIN $EVENTS_SCHEMA.event e ON e.id = ep.event_id " +
                "JOIN $EVENTS_SCHEMA.event_artist ea ON ea.event_id = ep.event_id " +
                "JOIN $EVENTS_SCHEMA.artist a ON a.id = ea.artist_id " +
                "WHERE e.status <> :cancelled AND (p.kind IS NULL OR p.kind NOT IN (:excludedKinds)) "

        /** Ties fall to the latest shared night, then to the name of the side the query lists, [table] `a` or `p`. */
        private fun ranked(table: String) =
            "HAVING $MONTHS >= :minMonths " +
                "ORDER BY months DESC, MAX(e.event_date) DESC, lower($table.name) ASC, $table.slug ASC LIMIT :limit"

        private val ARTISTS_OF_PROMOTER =
            "SELECT a.slug AS slug, a.name AS name, $MONTHS AS months $PAIRS AND p.slug = :slug " +
                "GROUP BY a.id, a.slug, a.name ${ranked("a")}"

        private val PROMOTERS_OF_ARTIST =
            "SELECT p.slug AS slug, p.name AS name, $MONTHS AS months $PAIRS AND a.slug = :slug " +
                "GROUP BY p.id, p.slug, p.name ${ranked("p")}"
    }
}
