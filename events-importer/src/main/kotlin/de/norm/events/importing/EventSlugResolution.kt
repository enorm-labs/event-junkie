package de.norm.events.importing

import de.norm.events.event.EventEntity
import de.norm.events.event.EventRepository
import de.norm.events.event.EventSlugAliasStore
import de.norm.events.scraper.LogFields
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.slug.SlugGenerator
import io.github.oshai.kotlinlogging.KLogger
import io.github.oshai.kotlinlogging.Level
import kotlinx.coroutines.flow.toList
import java.time.format.DateTimeFormatter

/**
 * The second key of [EventUpsertService.upsertAndCleanup], `event.slug`: an event that matched no `sourceId` takes the row
 * that holds its slug, and a retitled row keeps its former slug as an alias. Logs under the service's [logger], so one
 * source's import stays one logger.
 */
internal class EventSlugResolution(
    private val eventRepository: EventRepository,
    private val slugAliases: EventSlugAliasStore,
    private val logger: KLogger
) {
    /**
     * Resolves the events that matched no `sourceId` against the second key, `event.slug`.
     *
     * `event.slug` is `UNIQUE` and carries date + venue + title, while a `sourceId` may carry a
     * discriminator the slug does not — Velomax appends the session time, because one permalink
     * serves several sittings. A venue that moves a published start time therefore moves the row's
     * identity while its slug stands still, and the insert lands on the slug the old row holds. The
     * stale sweep does not free it: after 06:00 [StaleEventCleanup.removeStaleEvents] starts tomorrow, and the identity of a
     * same-day event moves while the event is still listed (#1719).
     *
     * A stored row of **this** source whose own `sourceId` this scrape does not claim is that event
     * under a new identity: the entity is rebuilt on it, keeping `id` and `createdAt` and writing the
     * **new** `sourceId`. A re-keyed source reaches it on every date: [StaleEventCleanup.removeStaleEvents] keeps a row
     * whose date and title a newly keyed scraped event shares, so the row is here to take (#5434).
     * Anything else — another source's row, or one this scrape already matched — cannot be taken,
     * so the incoming event is dropped rather than left to fail the whole batch: one `executeMany`
     * carries the run, and a violation inside it aborts the transaction.
     *
     * An event matched by `sourceId` whose recomputed slug moves — a retitle by the venue, or a
     * title-cleaning change — keeps its stored slug when another row, or another event of this batch,
     * holds the new one. Its other fields are written. DISTEL relisted a postponed night under a new
     * URL, #7158 stripped the status from the new row's title, and its slug moved onto the old row,
     * which the stale sweep keeps until the day is past (#7191).
     *
     * @param candidates each scraped event beside the entity built for it.
     * @param build rebuilds one entity on a different existing row.
     * @return the entities to save, which `sourceId`s arrived by a slug match, and how many events
     * were refused.
     */
    suspend fun resolveBySlug(
        candidates: List<Pair<ScrapedEvent, EventEntity>>,
        existingBySourceId: Map<String, EventEntity>,
        eventSourceId: Long,
        build: (ScrapedEvent, EventEntity?) -> EventEntity
    ): SlugResolution {
        val unmatched = candidates.filter { (scraped, _) -> scraped.sourceId !in existingBySourceId }
        val moving =
            candidates.filter { (scraped, entity) -> existingBySourceId[scraped.sourceId]?.let { it.slug != entity.slug } == true }
        if (unmatched.isEmpty() && moving.isEmpty()) return SlugResolution(candidates.map { it.second })

        val bySlug =
            eventRepository
                .findBySlugIn((unmatched + moving).map { it.second.slug })
                .toList()
                .associateBy { it.slug }

        val kept = mutableListOf<EventEntity>()
        val moved = mutableSetOf<String>()
        var dropped = 0
        for ((scraped, entity) in candidates) {
            val holder = if (scraped.sourceId in existingBySourceId) null else bySlug[entity.slug]
            when {
                holder == null -> {
                    kept.add(entity)
                }

                // Its own row is claimed by another event of this scrape, so this one cannot have it.
                holder.eventSourceId != eventSourceId || holder.sourceId in existingBySourceId -> {
                    dropped++
                    logger.at(Level.WARN) {
                        message = "Skipping event '${scraped.title}' on ${scraped.eventDate}: slug '${entity.slug}' is held by another event"
                        payload = mapOf(LogFields.EVENT_ID to holder.id, LogFields.EVENT_SOURCE_ID to holder.sourceId)
                    }
                }

                else -> {
                    moved.add(scraped.sourceId)
                    kept.add(build(scraped, holder.copy(sourceId = scraped.sourceId)))
                    logger.at(Level.INFO) {
                        message = "Event '${scraped.title}' on ${scraped.eventDate} kept its slug and changed identity"
                        payload = mapOf(LogFields.EVENT_ID to holder.id, LogFields.EVENT_SOURCE_ID to scraped.sourceId)
                    }
                }
            }
        }
        val resolved = keepHeldSlugs(kept, moving.map { it.first }, existingBySourceId, bySlug)
        return SlugResolution(resolved, moved, dropped)
    }

    /**
     * Gives each moving row of [kept] its stored slug back when its new slug is held by another stored
     * row or by another entity of this batch. A chain or a swap inside one batch keeps every stored
     * slug, and the next run moves what is free by then.
     */
    private fun keepHeldSlugs(
        kept: List<EventEntity>,
        movingScraped: List<ScrapedEvent>,
        existingBySourceId: Map<String, EventEntity>,
        bySlug: Map<String, EventEntity>
    ): List<EventEntity> {
        if (movingScraped.isEmpty()) return kept
        val movingBySourceId = movingScraped.associate { it.sourceId to it }
        val slugCounts = kept.groupingBy { it.slug }.eachCount()
        return kept.map { entity ->
            val stored = existingBySourceId[entity.sourceId]
            val scraped = movingBySourceId[entity.sourceId]
            if (stored == null || scraped == null || stored.slug == entity.slug) return@map entity
            val holder = bySlug[entity.slug]?.takeIf { it.id != stored.id }
            if (holder == null && (slugCounts[entity.slug] ?: 0) < 2) return@map entity
            val heldBy = holder?.let { "event ${it.id}" } ?: "another event of this import"
            logger.at(Level.WARN) {
                message = "Event '${scraped.title}' on ${scraped.eventDate} keeps its slug '${stored.slug}': '${entity.slug}' is held by $heldBy"
                payload = mapOf(LogFields.EVENT_ID to stored.id, LogFields.EVENT_SOURCE_ID to entity.sourceId)
            }
            entity.copy(slug = stored.slug)
        }
    }

    /**
     * Keeps the stored slug of each saved row whose title, date or discriminator moved it, so the old
     * link still opens the event (#5560). A row matched by slug keeps its slug, so only a row matched
     * by `sourceId` can leave one behind.
     */
    suspend fun keepFormerSlugs(
        saved: List<EventEntity>,
        existingBySourceId: Map<String, EventEntity>,
        eventSourceId: Long
    ) {
        val storedSlugs = existingBySourceId.values.mapNotNull { stored -> stored.id?.let { it to stored.slug } }.toMap()
        val kept = slugAliases.keep(saved, storedSlugs)
        if (kept > 0) logger.info { "Kept the former slug of $kept retitled event(s) on event source $eventSourceId as an alias" }
    }
}

/** What [EventSlugResolution.resolveBySlug] decided: the entities to save, the renamed ones, and the refused count. */
internal data class SlugResolution(
    val kept: List<EventEntity>,
    val movedSourceIds: Set<String> = emptySet(),
    val droppedSlugConflict: Int = 0
)

/**
 * The slug discriminator each event needs, keyed by `sourceId`; absent for events that need
 * none. `event.slug` is `UNIQUE` and built from date + venue + title, so two sittings collide on
 * insert; only the full scrape can see the collision, so it is computed here and handed to
 * [ScrapedEvent.toEventEntity]. Every member of a colliding group is suffixed, including the
 * first: suffixing only the later ones would read as if one were the real event, and which got
 * the bare slug would depend on page order, so a reordered listing would swap two public URLs.
 */
internal fun slugDiscriminators(events: List<ScrapedEvent>): Map<String, String> =
    events
        .groupBy { SlugGenerator.slugify("${it.eventDate}-${it.storedTitle()}") }
        .filterValues { group -> group.size > 1 }
        .values
        .flatten()
        .mapNotNull { event -> event.startTime?.let { event.sourceId to it.format(SLUG_TIME) } }
        .toMap()

/** `20:00` → `2000`: colon-free so it survives slugification as one token, not two. */
internal val SLUG_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HHmm")
