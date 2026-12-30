package de.norm.events.instagram

import de.norm.events.EVENTS_SCHEMA
import de.norm.events.common.bindNullable
import de.norm.events.common.required
import io.r2dbc.spi.Readable
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.reactive.awaitSingle
import kotlinx.coroutines.reactor.awaitSingleOrNull
import org.springframework.data.r2dbc.core.R2dbcEntityTemplate
import org.springframework.r2dbc.core.flow
import org.springframework.stereotype.Repository
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime

/** Where a draft stands. Only a person moves it out of [PENDING] (ADR-048 rule 5). */
enum class DraftStatus { PENDING, APPROVED, REJECTED, NOT_AN_EVENT }

/** One row of `instagram_draft` with its venue, as the review screen shows it. */
data class DraftRow(
    val id: Long,
    val venueId: Long,
    val venueSlug: String,
    val venueName: String,
    val mediaId: String,
    val permalink: String,
    val postedAt: OffsetDateTime,
    val caption: String?,
    val flyerText: String?,
    val eventDate: LocalDate?,
    val startTime: LocalTime?,
    val doorsTime: LocalTime?,
    val title: String?,
    val acts: List<String>,
    /** One entry per act, null for an act with no known floor. */
    val actStages: List<String?>,
    val pricePresale: BigDecimal?,
    val priceBoxOffice: BigDecimal?,
    val evidence: String?,
    val confidence: Double?,
    val status: DraftStatus,
    val eventId: Long?,
    val createdAt: OffsetDateTime
)

/**
 * One row to insert into `instagram_draft`. Only a [DraftStatus.PENDING] row keeps the caption. A
 * pending row with an [eventId] proposes an update to that event: its night was approved before.
 */
data class NewDraft(
    val venueId: Long,
    val post: InstagramPost,
    val status: DraftStatus,
    val event: DraftedEvent? = null,
    val model: String? = null,
    val eventId: Long? = null
)

/** How a venue's night was judged before a new post named it again. */
sealed interface EarlierJudgement {
    /** Approved, and its event still exists: a new draft proposes an update to it. */
    data class Approved(
        val eventId: Long
    ) : EarlierJudgement

    /** Rejected and never approved: a new post of it is stored as rejected too. */
    data object Rejected : EarlierJudgement
}

/** The `instagram_draft` table, in hand-written SQL like `EventSuggestionRepository`: a draft row joins `venue`. */
@Repository
class InstagramDraftRepository(
    private val template: R2dbcEntityTemplate
) {
    /** The ids among [mediaIds] that have a row already: a post is sent to the model once. */
    suspend fun knownMediaIds(mediaIds: Collection<String>): Set<String> {
        if (mediaIds.isEmpty()) return emptySet()
        return template.databaseClient
            .sql("SELECT DISTINCT media_id FROM $EVENTS_SCHEMA.instagram_draft WHERE media_id = ANY(:ids)")
            .bind("ids", mediaIds.toTypedArray())
            .map { row, _ -> row.get("media_id", String::class.java).orEmpty() }
            .flow()
            .toList()
            .toSet()
    }

    /** The judgement of [venueId]'s night on [date], or null when no draft of it was judged. An approval wins over a rejection. */
    suspend fun earlierJudgement(
        venueId: Long,
        date: LocalDate
    ): EarlierJudgement? =
        template.databaseClient
            .sql(
                "SELECT status, event_id FROM $EVENTS_SCHEMA.instagram_draft " +
                    "WHERE venue_id = :venueId AND event_date = :date AND status IN ('APPROVED', 'REJECTED') " +
                    "AND NOT (status = 'APPROVED' AND event_id IS NULL) " +
                    "ORDER BY status = 'APPROVED' DESC, reviewed_at DESC NULLS LAST LIMIT 1"
            ).bind("venueId", venueId)
            .bind("date", date)
            .map { row, _ ->
                row.get("event_id", Number::class.java)?.let { EarlierJudgement.Approved(it.toLong()) } ?: EarlierJudgement.Rejected
            }.one()
            .awaitSingleOrNull()

    /** Inserts the rows of one post. A second insert of the same post and date changes nothing. */
    suspend fun insert(drafts: List<NewDraft>): Long =
        drafts.sumOf { draft ->
            template.databaseClient
                .sql(
                    """
                    INSERT INTO $EVENTS_SCHEMA.instagram_draft
                        (venue_id, media_id, permalink, posted_at, caption, flyer_text, event_date, start_time, doors_time, title, acts, act_stages,
                         price_presale, price_box_office, evidence, confidence, model, status, event_id)
                    VALUES (:venueId, :mediaId, :permalink, :postedAt, :caption, :flyerText, :eventDate, :startTime, :doorsTime, :title, :acts, :actStages,
                            :pricePresale, :priceBoxOffice, :evidence, :confidence, :model, :status, :eventId)
                    ON CONFLICT ON CONSTRAINT instagram_draft_one_per_post_and_date DO NOTHING
                    """.trimIndent()
                ).bind("venueId", draft.venueId)
                .bind("mediaId", draft.post.mediaId)
                .bind("permalink", draft.post.permalink)
                .bind("postedAt", draft.post.postedAt)
                .bindNullable("caption", draft.post.caption.takeIf { draft.status == DraftStatus.PENDING }, String::class.java)
                .bindNullable("flyerText", draft.event?.flyerText.takeIf { draft.status == DraftStatus.PENDING }, String::class.java)
                .bindNullable("eventDate", draft.event?.date, LocalDate::class.java)
                .bindNullable("startTime", draft.event?.startTime, LocalTime::class.java)
                .bindNullable("doorsTime", draft.event?.doorsTime, LocalTime::class.java)
                .bindNullable("title", draft.event?.title, String::class.java)
                .bind(
                    "acts",
                    draft.event
                        ?.acts
                        .orEmpty()
                        .toTypedArray()
                ).bind(
                    "actStages",
                    draft.event
                        ?.actStages
                        .orEmpty()
                        .toTypedArray()
                ).bindNullable("pricePresale", draft.event?.pricePresale, BigDecimal::class.java)
                .bindNullable("priceBoxOffice", draft.event?.priceBoxOffice, BigDecimal::class.java)
                .bindNullable("evidence", draft.event?.evidence, String::class.java)
                .bindNullable("confidence", draft.event?.confidence, Double::class.javaObjectType)
                .bindNullable("model", draft.model, String::class.java)
                .bind("status", draft.status.name)
                .bindNullable("eventId", draft.eventId, Long::class.javaObjectType)
                .fetch()
                .rowsUpdated()
                .awaitSingle()
        }

    /**
     * One page of drafts in [status], the soonest night first. Drafts of one venue and night sit together,
     * newest post first, so the review screen can show them as one night.
     */
    suspend fun findPage(
        status: DraftStatus,
        limit: Int,
        offset: Long
    ): List<DraftRow> =
        template.databaseClient
            .sql(
                "SELECT $COLUMNS FROM $FROM WHERE d.status = :status " +
                    "ORDER BY d.event_date NULLS LAST, v.slug, d.posted_at DESC, d.id LIMIT :limit OFFSET :offset"
            ).bind("status", status.name)
            .bind("limit", limit)
            .bind("offset", offset)
            .map { row, _ -> row.toDraft() }
            .flow()
            .toList()

    suspend fun count(status: DraftStatus): Long =
        template.databaseClient
            .sql("SELECT count(*) AS total FROM $EVENTS_SCHEMA.instagram_draft WHERE status = :status")
            .bind("status", status.name)
            .map { row, _ -> (row.get("total", Number::class.java) ?: 0).toLong() }
            .one()
            .awaitSingle()

    suspend fun findById(id: Long): DraftRow? =
        template.databaseClient
            .sql("SELECT $COLUMNS FROM $FROM WHERE d.id = :id")
            .bind("id", id)
            .map { row, _ -> row.toDraft() }
            .one()
            .awaitSingleOrNull()

    /**
     * Judges the night of draft [id]: every pending draft of its venue and date takes [status] and
     * [eventId], and loses its caption and its flyer text (ADR-048 rule 6). Returns how many rows changed, 0 when the
     * draft was judged already.
     */
    suspend fun judgeNight(
        id: Long,
        status: DraftStatus,
        eventId: Long?
    ): Long =
        template.databaseClient
            .sql(
                "UPDATE $EVENTS_SCHEMA.instagram_draft d SET status = :status, event_id = :eventId, caption = NULL, flyer_text = NULL, reviewed_at = now() " +
                    "FROM $EVENTS_SCHEMA.instagram_draft t WHERE t.id = :id AND t.status = 'PENDING' " +
                    "AND d.venue_id = t.venue_id AND d.event_date = t.event_date AND d.status = 'PENDING'"
            ).bind("status", status.name)
            .bindNullable("eventId", eventId, Long::class.javaObjectType)
            .bind("id", id)
            .fetch()
            .rowsUpdated()
            .awaitSingle()

    /** Deletes the drafts nobody judged before [before], caption included (ADR-048 rule 6). */
    suspend fun deletePendingCreatedBefore(before: OffsetDateTime): Long =
        template.databaseClient
            .sql("DELETE FROM $EVENTS_SCHEMA.instagram_draft WHERE status = 'PENDING' AND created_at < :before")
            .bind("before", before)
            .fetch()
            .rowsUpdated()
            .awaitSingle()

    private fun Readable.toDraft(): DraftRow {
        val acts = get("acts", Array<String>::class.java)?.toList().orEmpty()
        return DraftRow(
            id = required("id", Number::class.java).toLong(),
            venueId = required("venue_id", Number::class.java).toLong(),
            venueSlug = required("venue_slug", String::class.java),
            venueName = required("venue_name", String::class.java),
            mediaId = required("media_id", String::class.java),
            permalink = required("permalink", String::class.java),
            postedAt = required("posted_at", OffsetDateTime::class.java),
            caption = get("caption", String::class.java),
            flyerText = get("flyer_text", String::class.java),
            eventDate = get("event_date", LocalDate::class.java),
            startTime = get("start_time", LocalTime::class.java),
            doorsTime = get("doors_time", LocalTime::class.java),
            title = get("title", String::class.java),
            acts = acts,
            actStages = get("act_stages", Array<String?>::class.java)?.toList() ?: List(acts.size) { null },
            pricePresale = get("price_presale", BigDecimal::class.java),
            priceBoxOffice = get("price_box_office", BigDecimal::class.java),
            evidence = get("evidence", String::class.java),
            confidence = get("confidence", Number::class.java)?.toDouble(),
            status = DraftStatus.valueOf(required("status", String::class.java)),
            eventId = get("event_id", Number::class.java)?.toLong(),
            createdAt = required("created_at", OffsetDateTime::class.java)
        )
    }

    private companion object {
        const val COLUMNS =
            "d.id, d.venue_id, v.slug AS venue_slug, v.name AS venue_name, d.media_id, d.permalink, d.posted_at, d.caption, d.flyer_text, " +
                "d.event_date, d.start_time, d.doors_time, d.title, d.acts, d.act_stages, d.price_presale, d.price_box_office, d.evidence, d.confidence, " +
                "d.status, d.event_id, d.created_at"
        const val FROM = "$EVENTS_SCHEMA.instagram_draft d JOIN $EVENTS_SCHEMA.venue v ON v.id = d.venue_id"
    }
}
