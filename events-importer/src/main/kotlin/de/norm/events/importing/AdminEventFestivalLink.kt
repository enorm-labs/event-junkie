package de.norm.events.importing

import de.norm.events.event.EventEntity
import de.norm.events.event.EventSavedByHand
import de.norm.events.festival.FestivalLinker
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Service

private val logger = KotlinLogging.logger {}

/**
 * Links an event the admin app created or edited to a festival by its match terms, as an import does for its own source.
 * A hand-entered event has no source, so without this only the next festival save would reach it.
 */
@Service
class AdminEventFestivalLink(
    private val linker: FestivalLinker
) : EventSavedByHand {
    override suspend fun afterSave(event: EventEntity) {
        val id = event.id ?: return
        if (linker.linkEvent(id) > 0) logger.info { "Linked event $id to a festival by match terms" }
    }
}
