package de.norm.events.dataquality.classification

import de.norm.events.common.QuotedText
import de.norm.events.event.EventFeature
import de.norm.events.event.EventNotFoundException
import de.norm.events.event.EventType
import de.norm.events.importing.EventFeatureRepository
import de.norm.events.importing.EventQualityFlagRepository
import de.norm.events.importing.EventSourceNotFoundException
import de.norm.events.importing.EventSourceRepository
import de.norm.events.importing.QualityFlagKind
import de.norm.events.scraper.LogContext
import io.github.oshai.kotlinlogging.KotlinLogging
import io.github.oshai.kotlinlogging.Level
import io.micrometer.core.instrument.MeterRegistry
import kotlinx.coroutines.withContext
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Service
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException

/**
 * What one run of [EventClassificationCheck] did. [suggested] counts the rows it wrote, per field.
 * [overBudget] counts the events left unsent because the month's tokens reached the budget.
 */
data class ClassificationRunResult(
    val candidates: Int,
    val checked: Int,
    val unchanged: Int,
    val failed: Int,
    val overCap: Int,
    val suggested: Map<String, Int>,
    val overBudget: Int = 0,
    /** Answers that were a refusal or no JSON object. Their events count as checked, unless the answer was [notJson]. */
    val rejected: Int = 0,
    /** The [rejected] answers that were no JSON at all (#4108). Their events stay candidates (#4758). */
    val notJson: Int = 0
)

/**
 * The event-classification check (#3241): MusicBrainz first, then one model call per event, and one
 * `event_suggestion` row per field whose proposal differs from the stored value.
 *
 * It suggests only and never writes to `event` (ADR-041 rule 3). An event whose title, subtitle and
 * description are unchanged since its last answered check is skipped, so a dismissed suggestion stays dismissed.
 */
@Service
@ConditionalOnProperty(name = ["app.data-quality.classification.enabled"], havingValue = "true")
@Suppress("LongParameterList") // The check reads four tables through their owners' repositories, writes one meter and counts tokens.
class EventClassificationCheck(
    private val repository: EventClassificationRepository,
    private val classifier: AnthropicEventClassifier,
    private val sourceRepository: EventSourceRepository,
    private val featureRepository: EventFeatureRepository,
    private val flagRepository: EventQualityFlagRepository,
    private val properties: ClassificationProperties,
    private val meterRegistry: MeterRegistry,
    private val ledger: ClassificationTokenLedger
) {
    private val logger = KotlinLogging.logger {}

    /** Checks one event, whether or not it is a candidate. [force] sends an unchanged text again. */
    suspend fun checkEvent(
        eventId: Long,
        force: Boolean = false
    ): ClassificationRunResult {
        repository.findTarget(eventId) ?: throw EventNotFoundException(eventId)
        return run("event $eventId", listOf(eventId), force, properties.maxPerRun, sourceSlug = null)
    }

    /**
     * Checks the upcoming candidates of one source, soonest first, up to [maxCalls] model calls.
     * The nightly pass passes what is left of its own cap.
     */
    suspend fun checkSource(
        slug: String,
        force: Boolean = false,
        maxCalls: Int = properties.maxPerRun
    ): ClassificationRunResult {
        sourceRepository.findBySlug(slug) ?: throw EventSourceNotFoundException(slug)
        return run("source '$slug'", repository.findSourceCandidateIds(slug), force, maxCalls, sourceSlug = slug)
    }

    // A cancellation skips the error log, and getOrThrow rethrows it.
    @Suppress("SuspendFunSwallowedCancellation")
    private suspend fun run(
        scope: String,
        eventIds: List<Long>,
        force: Boolean,
        maxCalls: Int,
        sourceSlug: String?
    ): ClassificationRunResult {
        val tally = Tally(maxCalls, ledger.monthTotal())
        val sourcePayload = sourceSlug?.let { mapOf(LogContext.SOURCE_SLUG to it) }
        logger.at(Level.INFO) {
            message =
                "Event classification of $scope started: ${eventIds.size} candidate(s), at most $maxCalls model call(s), " +
                "${tally.monthTokens} of ${ledger.budget} tokens used this month"
            payload = sourcePayload
        }
        runCatching { eventIds.forEach { step(it, force, tally) } }
            .onFailure { e ->
                if (e !is CancellationException) {
                    logger.at(Level.ERROR) {
                        message = "Event classification of $scope failed after ${tally.calls} model call(s)"
                        cause = e
                        payload = sourcePayload
                    }
                }
            }.getOrThrow()
        val result =
            ClassificationRunResult(
                eventIds.size,
                tally.calls,
                tally.unchanged,
                tally.failed,
                tally.overCap,
                tally.suggested.toSortedMap(),
                tally.overBudget,
                tally.rejected,
                tally.notJson
            )
        logger.at(Level.INFO) {
            message =
                "Event classification of $scope finished: ${result.checked} checked, ${result.unchanged} unchanged, ${result.failed} failed, " +
                "${result.rejected} rejected (${result.notJson} not JSON), " +
                "${result.overCap} over the cap, ${result.overBudget} over the token budget; suggested ${result.suggested}; " +
                "skipped ${tally.comedyShowSkipped} COMEDY/SHOW type(s), ${tally.dismissedForShow} dismissed on another date " +
                "and ${tally.openForShow} open on another date; under the floor ${tally.belowFloor.toSortedMap()}"
            payload = sourcePayload
        }
        return result
    }

    private suspend fun step(
        eventId: Long,
        force: Boolean,
        tally: Tally
    ) {
        if (tally.calls >= tally.maxCalls) {
            tally.overCap++
            return
        }
        val target = repository.findTarget(eventId) ?: return
        when {
            !force && target.checkedHash == target.contentHash -> {
                tally.unchanged++
                outcome(OUTCOME_UNCHANGED)
            }

            tally.monthTokens >= ledger.budget -> {
                tally.overBudget++
            }

            else -> {
                classify(target, tally)
            }
        }
    }

    private class Tally(
        val maxCalls: Int,
        var monthTokens: Long
    ) {
        var calls = 0
        var unchanged = 0
        var failed = 0
        var overCap = 0
        var overBudget = 0
        val suggested = mutableMapOf<String, Int>()
        var comedyShowSkipped = 0
        var dismissedForShow = 0
        var openForShow = 0
        var rejected = 0
        var notJson = 0
        val belowFloor = mutableMapOf<String, Int>()
    }

    private suspend fun classify(
        target: ClassificationTarget,
        tally: Tally
    ) {
        val lineup = repository.findLineup(target.id)
        val features = featureRepository.findByEventIds(listOf(target.id)).map { it.feature }
        val cues =
            flagRepository
                .findByEventIds(listOf(target.id))
                .filter { it.kind == QualityFlagKind.UNCERTAIN_PARTY_FEATURE }
                .mapNotNull { parseCue(it.value) }
        val musicBrainzActs = musicBrainzActs(target.title, lineup)
        val suggestions = mutableListOf<NewSuggestion>()
        if (musicBrainzActs.isNotEmpty()) {
            suggestions += artistsSuggestion(target, lineup, lineup.map { it.name } + musicBrainzActs, target.title, MUSICBRAINZ_CONFIDENCE, model = null)
        }

        val input = ClassificationInput(target.title, target.subtitle, target.description, cues)
        tally.calls++
        val result = withContext(LogContext.forEvent(target.id)) { classifier.classify(input) }
        if (result != ClassifierResult.Failed) tally.monthTokens = ledger.record(result.usage)
        when (result) {
            is ClassifierResult.Answered -> {
                val proposals = Proposals(target, lineup, musicBrainzActs, features, result.answer, properties.minConfidence)
                val kept = proposals.all()
                suggestions += kept
                if (proposals.comedyShowSkipped) tally.comedyShowSkipped++
                countBelowFloor(Proposals(target, lineup, musicBrainzActs, features, result.answer, NO_FLOOR).all() - kept.toSet(), tally)
                repository.recordChecked(target.id, target.contentHash, classifier.model)
                outcome(OUTCOME_ANSWERED)
            }

            is ClassifierResult.Rejected -> {
                tally.rejected++
                // A broken answer says nothing about the event, so the next pass asks again (#4758).
                if (result.notJson) tally.notJson++ else repository.recordChecked(target.id, target.contentHash, classifier.model)
                outcome(OUTCOME_REJECTED)
            }

            ClassifierResult.Failed -> {
                tally.failed++
                outcome(OUTCOME_FAILED)
            }
        }
        suggestions.forEach { suggestion ->
            when (repository.insertUnlessOpen(suggestion)) {
                SuggestionInsert.INSERTED -> {
                    tally.suggested.merge(suggestion.field, 1, Int::plus)
                    meterRegistry.counter(SUGGESTIONS_METER, TAG_CHECK, CHECK_NAME, TAG_FIELD, suggestion.field).increment()
                }

                SuggestionInsert.DISMISSED_FOR_SHOW -> {
                    tally.dismissedForShow++
                }

                SuggestionInsert.OPEN_FOR_SHOW -> {
                    tally.openForShow++
                }

                SuggestionInsert.OPEN -> {}
            }
        }
    }

    /** The proposals only a floor held back, so a run shows whether the floor or the model drops a suggestion (#7196). */
    private fun countBelowFloor(
        dropped: List<NewSuggestion>,
        tally: Tally
    ) = dropped.forEach { suggestion ->
        tally.belowFloor.merge(suggestion.field, 1, Int::plus)
        meterRegistry.counter(BELOW_FLOOR_METER, TAG_FIELD, suggestion.field).increment()
        logger.debug { "Event ${suggestion.eventId}: ${suggestion.field} ${suggestion.proposedValue} at ${suggestion.confidence} is under its floor" }
    }

    private fun outcome(outcome: String) = meterRegistry.counter(CLASSIFICATIONS_METER, TAG_OUTCOME, outcome).increment()

    /**
     * Title segments that name an `EXACT` MusicBrainz artist and are missing from the lineup (ADR-031).
     * A title of one segment goes to the model instead: "ELVIS" matches and is a production.
     */
    private suspend fun musicBrainzActs(
        title: String,
        lineup: List<LineupEntry>
    ): List<String> {
        val segments = title.split(SEGMENT_SEPARATOR).map { it.trim() }.filter { it.length >= MIN_SEGMENT_LENGTH }
        if (segments.size < 2) return emptyList()
        val billed = lineup.map { it.name.lowercase() }.toSet()
        val exact = repository.findExactArtists(segments).associateBy { it.lowercase() }
        return segments.mapNotNull { exact[it.lowercase()] }.filter { it.lowercase() !in billed }.distinct()
    }

    /** The proposals of one model answer, one per field that differs from the stored value and clears that field's floor. */
    private inner class Proposals(
        private val target: ClassificationTarget,
        private val lineup: List<LineupEntry>,
        private val musicBrainzActs: List<String>,
        private val features: List<String>,
        private val answer: ClassificationAnswer,
        private val floor: ClassificationProperties.MinConfidence
    ) {
        private val model = classifier.model

        /** The model proposed COMEDY for a SHOW or SHOW for a COMEDY, and [eventType] dropped it. */
        var comedyShowSkipped = false
            private set

        fun all(): List<NewSuggestion> = listOfNotNull(eventType(), extraEventTypes(), artists(), features(), startTime(), pricePresale(), priceBoxOffice())

        /**
         * None against the venue's own type: accepting one would pin the model's guess over the venue's badge (#3607).
         * None between COMEDY and SHOW at any venue: the venue's own genre decides, and the model argues with it (#3658).
         */
        private fun eventType(): NewSuggestion? {
            val found =
                answer.eventType
                    ?.confident(floor.eventType)
                    ?.takeIf { it.value.name != target.eventType }
                    ?.takeUnless { target.typeFromVenueCue && target.eventType != EventType.OTHER.name }
                    ?: return null
            if (setOf(target.eventType, found.value.name) == COMEDY_OR_SHOW) {
                comedyShowSkipped = true
                return null
            }
            return NewSuggestion(target.id, FIELD_EVENT_TYPE, target.eventType, found.value.name, found.evidence, found.confidence, model)
        }

        /**
         * The stored extra types plus the ones the model found, as the full set the PUT stores (#6763). A type the event
         * already carries adds nothing, so a finding of only those is no suggestion. Unlike [eventType], it holds against the
         * venue's own type and between COMEDY and SHOW: it adds a second kind of night and replaces nothing.
         */
        private fun extraEventTypes(): NewSuggestion? {
            val found = answer.extraEventTypes?.confident(floor.eventType) ?: return null
            val names = found.value.map { it.name }.toSet() + target.extraEventTypes
            val proposed = EventType.entries.map { it.name }.filter { it in names && it != target.eventType }
            if (proposed.toSet() == target.extraEventTypes.toSet()) return null
            return NewSuggestion(
                target.id,
                FIELD_EXTRA_EVENT_TYPES,
                target.extraEventTypes.joinToString(LIST_SEPARATOR).ifEmpty { null },
                proposed.joinToString(LIST_SEPARATOR),
                found.evidence,
                found.confidence,
                model
            )
        }

        /**
         * Adds the acts the title names, and drops a title-derived artist the model does not call an act.
         * A drop needs evidence beyond the title: "PLOT HOUSE" quoted back from the title "PLOT HOUSE"
         * does not show that it names a production and not a band (#2997).
         */
        private fun artists(): NewSuggestion? {
            val acts = answer.titleActs?.confident(floor.artists) ?: return null
            val current = lineup.map { it.name } + musicBrainzActs
            val named = acts.value.map { it.lowercase() }.toSet()
            val (kept, removed) = lineup.partition { !it.titleDerived || it.name.lowercase() in named }
            val added = acts.value.filter { act -> current.none { it.equals(act, ignoreCase = true) } }
            val proposed = (kept.map { it.name } + musicBrainzActs + added).distinctBy { it.lowercase() }
            val unbacked = removed.isNotEmpty() && quotesOnlyTheTitle(acts.evidence)
            return if (proposed == current || unbacked) null else artistsSuggestion(target, lineup, proposed, acts.evidence, acts.confidence, model)
        }

        private fun quotesOnlyTheTitle(evidence: String) = QuotedText.normalise(evidence) in QuotedText.normalise(target.title)

        private fun features(): NewSuggestion? {
            val confirmed = answer.features.filter { it.confirmed && it.confidence >= floor.features }
            val proposed = (features + confirmed.map { it.feature.slug }).toSortedSet()
            if (proposed == features.toSortedSet()) return null
            return NewSuggestion(
                target.id,
                FIELD_FEATURES,
                features.sorted().joinToString(LIST_SEPARATOR).ifEmpty { null },
                proposed.joinToString(LIST_SEPARATOR),
                confirmed.joinToString(" | ") { it.evidence },
                confirmed.minOf { it.confidence },
                model
            )
        }

        private fun startTime() =
            answer.startTime?.confident(floor.startTime)?.let { found ->
                val proposed = found.value.format(TIME_FORMAT)
                val stored = target.startTime?.format(TIME_FORMAT)
                if (proposed == stored) null else NewSuggestion(target.id, FIELD_START_TIME, stored, proposed, found.evidence, found.confidence, model)
            }

        private fun pricePresale() = price(FIELD_PRICE_PRESALE, answer.pricePresale, target.pricePresale)

        private fun priceBoxOffice() = price(FIELD_PRICE_BOX_OFFICE, answer.priceBoxOffice, target.priceBoxOffice)

        private fun price(
            field: String,
            finding: Finding<BigDecimal>?,
            stored: BigDecimal?
        ) = finding?.confident(floor.prices)?.let { found ->
            val proposed = found.value.toPlainString()
            val storedText = stored?.setScale(2, RoundingMode.HALF_UP)?.toPlainString()
            if (proposed == storedText) null else NewSuggestion(target.id, field, storedText, proposed, found.evidence, found.confidence, model)
        }

        private fun <T> Finding<T>.confident(min: Double): Finding<T>? = takeIf { it.confidence >= min }
    }

    companion object {
        const val CHECK_NAME = "event-classification"

        private const val FIELD_EVENT_TYPE = "eventType"
        private const val FIELD_EXTRA_EVENT_TYPES = "extraEventTypes"
        const val FIELD_ARTISTS = "artists"
        private const val FIELD_FEATURES = "features"
        const val FIELD_START_TIME = "startTime"
        const val FIELD_DOORS_TIME = "doorsTime"
        private const val FIELD_PRICE_PRESALE = "pricePresale"
        private const val FIELD_PRICE_BOX_OFFICE = "priceBoxOffice"

        /** `importer.data_quality.suggestions{check,field}`: suggestion rows written. */
        const val SUGGESTIONS_METER = "importer.data_quality.suggestions"

        /** `importer.data_quality.classifications{outcome}`: answered, rejected, failed or unchanged events. */
        private const val CLASSIFICATIONS_METER = "importer.data_quality.classifications"

        /** `importer.data_quality.classification_below_floor{field}`: proposals held back by their field's confidence floor. */
        private const val BELOW_FLOOR_METER = "importer.data_quality.classification_below_floor"

        private val NO_FLOOR = ClassificationProperties.MinConfidence(0.0, 0.0, 0.0, 0.0, 0.0)

        private const val TAG_CHECK = "check"
        private const val TAG_FIELD = "field"
        private const val TAG_OUTCOME = "outcome"
        private const val OUTCOME_ANSWERED = "answered"
        private const val OUTCOME_REJECTED = "rejected"
        private const val OUTCOME_FAILED = "failed"
        private const val OUTCOME_UNCHANGED = "unchanged"

        /** An `EXACT` artist as a part of a longer title: strong, and still a proposal. */
        private const val MUSICBRAINZ_CONFIDENCE = 0.9

        private const val MIN_SEGMENT_LENGTH = 2
        private val COMEDY_OR_SHOW = setOf(EventType.COMEDY.name, EventType.SHOW.name)
        private const val LIST_SEPARATOR = "; "
        private val TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)

        /** Separators that join billed names in a title. `&` and `und` stay out: they join the names of one act as often. */
        private val SEGMENT_SEPARATOR = Regex("\\s+[-–—|+/]\\s+|,\\s+|:\\s+|\\s+(?:feat\\.?|ft\\.|w/|b2b|vs\\.?)\\s+", RegexOption.IGNORE_CASE)

        /** `flinta-only: FLINTA* Party` → the feature and its cue, as `EventFeatureSync` writes the flag. */
        private fun parseCue(value: String): UncertainCue? {
            val feature = EventFeature.fromSlug(value.substringBefore(':').trim()) ?: return null
            return UncertainCue(feature, value.substringAfter(':').trim())
        }

        private fun artistsSuggestion(
            target: ClassificationTarget,
            lineup: List<LineupEntry>,
            proposed: List<String>,
            evidence: String,
            confidence: Double,
            model: String?
        ) = NewSuggestion(
            target.id,
            FIELD_ARTISTS,
            lineup.joinToString(LIST_SEPARATOR) { it.name }.ifEmpty { null },
            proposed.joinToString(LIST_SEPARATOR),
            evidence,
            confidence,
            model
        )
    }
}
