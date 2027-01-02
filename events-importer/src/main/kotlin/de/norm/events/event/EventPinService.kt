package de.norm.events.event

import de.norm.events.genretag.normalizeGenre
import de.norm.events.slug.SlugGenerator
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.flow.toList
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** The pins a hand edit sets on an event, and their removal (ADR-042). */
@Service
class EventPinService(
    private val eventRepository: EventRepository,
    private val eventArtistRepository: EventArtistRepository,
    private val eventPromoterRepository: EventPromoterRepository
) {
    private val logger = KotlinLogging.logger {}

    /**
     * Removes the pin on [field] from event [id], so the next import that reads its page writes the
     * source's value again (ADR-042). Removing a pin the event does not carry changes nothing.
     *
     * @throws UnknownPinnedFieldException if [field] names no [PinnedField].
     * @throws EventNotFoundException if no event with the given [id] exists.
     */
    @Transactional
    suspend fun unpin(
        id: Long,
        field: String
    ) {
        val pin = PinnedField.fromKey(field) ?: throw UnknownPinnedFieldException(field)
        val existing = eventRepository.findById(id) ?: throw EventNotFoundException(id)
        if (pin.key !in existing.pinnedFields) return
        eventRepository.save(existing.copy(pinnedFields = existing.pinnedFields - pin.key))
        logger.info { "Unpinned ${pin.key} on event $id: the next import writes the source's value" }
    }

    /**
     * The fields this edit changes on [existing]: each column whose value moves, and each join table
     * whose rows change. Read before the associations are replaced. A value sent unchanged pins nothing.
     */
    suspend fun editedFields(
        id: Long,
        existing: EventEntity,
        updated: EventEntity,
        request: EventRequest
    ): List<PinnedField> {
        val storedRows = eventArtistRepository.findByEventId(id).toList()
        val storedLineup = storedRows.map { listOf(it.artistId, it.role, it.billingOrder, it.stage, it.slot, it.slotJoin) }.toSet()
        // The slots as the save stores them, so a slot left out, or one the save clears again, pins nothing.
        val editedLineup =
            pairedSlots(request.artists.map { it.toEventArtistEntity(id, storedRows) })
                .map { listOf(it.artistId, it.role, it.billingOrder, it.stage, it.slot, it.slotJoin) }
                .toSet()
        val storedPromoters =
            eventPromoterRepository
                .findByEventId(id)
                .toList()
                .map { it.promoterId }
                .toSet()
        return editedColumns(existing, updated, request) +
            listOfNotNull(
                PinnedField.LINEUP.takeIf { storedLineup != editedLineup },
                PinnedField.PROMOTERS.takeIf { storedPromoters != request.promoterIds.toSet() },
                PinnedField.GENRES.takeIf { genreChanged(existing, request) }
            )
    }

    /**
     * The columns whose value moves. An end time past midnight moves the last day too, which is no edit of the date (#8012),
     * and a last day moved by hand can clear the end time, which is no edit of that time.
     */
    private fun editedColumns(
        existing: EventEntity,
        updated: EventEntity,
        request: EventRequest
    ): List<PinnedField> {
        val lastDaySent = request.endDate != null && request.endDate.orElse(null) != existing.endDate
        val dateEdited = updated.eventDate != existing.eventDate || lastDaySent
        val endMoved = updated.endTime != existing.endTime || (!dateEdited && updated.endDate != existing.endDate)
        return PinnedField.entries.filter {
            when (it) {
                PinnedField.EVENT_DATE -> dateEdited
                PinnedField.END_TIME -> request.endTime != null && endMoved
                else -> it.differs(updated, existing)
            }
        }
    }

    /**
     * Whether [request] names other genres than the stored `genre` text of [existing]. Only then does an
     * edit rewrite the tags: a derived tag (ADR-047) has no text behind it, so the stored tags are no measure.
     */
    fun genreChanged(
        existing: EventEntity,
        request: EventRequest
    ): Boolean = genreSlugs(existing.genre) != genreSlugs(request.genre)

    private fun genreSlugs(genre: String?) = normalizeGenre(genre).map { SlugGenerator.slugify(it) }.toSet()
}
