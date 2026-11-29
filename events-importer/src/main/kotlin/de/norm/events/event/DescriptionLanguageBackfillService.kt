package de.norm.events.event

import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.flow.toList
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** The one-off language backfill for stored descriptions that predate detection (#470). */
@Service
class DescriptionLanguageBackfillService(
    private val eventRepository: EventRepository
) {
    private val logger = KotlinLogging.logger {}

    /**
     * Classifies the language of every stored description that carries none. A one-off for rows
     * that predate detection; a text the classifier cannot call keeps a null language (ADR-026).
     * Idempotent.
     */
    @Transactional
    suspend fun classifyStoredDescriptions(): DescriptionLanguageBackfill {
        // Read the whole page before writing any of it: a `save` issued from inside `collect` runs on
        // the connection the open cursor holds, and the two wait on each other until the request times
        // out with nothing in the log. The translation pass materialises first for the same reason.
        val unclassified = eventRepository.findWithUnclassifiedDescription().toList()
        val detections = unclassified.map { it to DescriptionLanguage.classify(it.description) }

        detections.forEach { (event, detected) ->
            if (detected != null) {
                eventRepository.save(
                    event.copy(descriptionLanguage = detected.language.code, descriptionLanguageConfidence = detected.confidence)
                )
            }
        }

        val german = detections.count { it.second?.language == DescriptionLanguage.GERMAN }
        val english = detections.count { it.second?.language == DescriptionLanguage.ENGLISH }
        val undetermined = detections.count { it.second?.language == DescriptionLanguage.UNDETERMINED }
        val unknown = detections.count { it.second == null }
        logger.info { "Classified stored descriptions: german=$german english=$english undetermined=$undetermined unknown=$unknown" }
        return DescriptionLanguageBackfill(german = german, english = english, undetermined = undetermined, unknown = unknown)
    }
}
