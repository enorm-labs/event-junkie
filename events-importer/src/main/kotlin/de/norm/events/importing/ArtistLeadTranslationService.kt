package de.norm.events.importing

import de.norm.events.artist.ArtistEntity
import de.norm.events.artist.ArtistLeadRepository
import de.norm.events.enrichment.LookupPass
import de.norm.events.event.DescriptionLanguage
import de.norm.events.translation.TranslationEngine
import de.norm.events.translation.TranslationProperties
import de.norm.events.translation.TranslationRequest
import de.norm.events.translation.TranslationResult
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.flow.toList
import org.springframework.stereotype.Service
import kotlin.time.TimeMark

/**
 * Translates an ensemble's Wikipedia lead into the other site language where the other wiki has no article (#1861).
 *
 * Runs on [ArtistLookupSweep]'s tick after the enrichment, which looks for the other wiki's own article first. That
 * article wins: the enrichment replaces a translation with it (ADR-027). The translation keeps the lead's credit,
 * because a translation of CC BY-SA text is an adaptation under the same licence, and the page says it is machine-made.
 *
 * A lead is translated once. A refusal is stored and not retried; a failed call is retried on the next tick. At most
 * [TranslationProperties.maxPerRun] leads a tick.
 */
@Service
class ArtistLeadTranslationService(
    private val leads: ArtistLeadRepository,
    private val engine: TranslationEngine,
    private val properties: TranslationProperties,
    private val metrics: ImporterMetrics
) {
    private val logger = KotlinLogging.logger {}

    /** Translates this tick's slice of untranslated leads; [LookupPass.OFF] when no engine is switched on. */
    suspend fun sweep(deadline: TimeMark = LookupPass.noDeadline()): LookupPass {
        if (!engine.enabled) return LookupPass.OFF
        val candidates = leads.findLeadsToTranslate(properties.maxPerRun).toList()
        return LookupPass.drain("Lead translation", candidates, deadline, ::translate)
    }

    private suspend fun translate(artist: ArtistEntity): LookupPass.Row {
        val id = artist.requiredId()
        val lead = checkNotNull(artist.description) { "A candidate carries a Wikipedia lead" }
        val from = DescriptionLanguage.entries.first { it.code == artist.descriptionLanguage }
        val to = if (from == DescriptionLanguage.GERMAN) DescriptionLanguage.ENGLISH else DescriptionLanguage.GERMAN
        val result = engine.translate(TranslationRequest(text = lead, from = from, to = to, protectedTerms = listOf(artist.name)))
        metrics.recordTranslation(result)
        return when (result) {
            is TranslationResult.Translated -> {
                val written = leads.storeTranslatedLead(id, lead, result.text, to.code)
                if (written == 0) {
                    logger.info { "Lead of artist $id ('${artist.name}') changed during its translation; nothing stored" }
                } else {
                    logger.info { "Translated the lead of artist $id ('${artist.name}') from ${from.code} to ${to.code} with ${engine.id}" }
                }
                LookupPass.Row.Stored
            }

            // A refusal is a verdict on this text, so the next tick would buy the same one.
            TranslationResult.Rejected -> {
                leads.storeRefusedLead(id, lead, DescriptionLanguage.hash(lead))
                logger.info { "Translation of the lead of artist $id ('${artist.name}') refused by ${engine.id}; not sent again" }
                LookupPass.Row.Stored
            }

            TranslationResult.Failed -> {
                LookupPass.Row.Failed(TranslationFailedException("No translation came back for the lead of artist $id"))
            }
        }
    }

    /** A call to the engine that brought no answer; [LookupPass.drain] logs it and the row waits for the next tick. */
    class TranslationFailedException(
        message: String
    ) : RuntimeException(message)
}
