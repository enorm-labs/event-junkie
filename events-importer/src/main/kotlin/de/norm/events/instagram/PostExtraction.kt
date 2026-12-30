package de.norm.events.instagram

import de.norm.events.ai.ModelAnswer
import de.norm.events.ai.TokenUsage
import de.norm.events.common.BERLIN
import de.norm.events.common.QuotedText
import tools.jackson.databind.JsonNode
import java.math.BigDecimal
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException

/** What the model reads for one post. Nothing else about the venue or the post leaves the platform. [caption] is empty for a post without one. */
data class PostInput(
    val venueName: String,
    val caption: String,
    val postedAt: OffsetDateTime,
    val images: List<PostImage> = emptyList()
) {
    /** The post's day in Berlin, which a caption's "Friday" and "next Saturday" count from. */
    val postedOn: LocalDate get() = postedAt.atZoneSameInstant(BERLIN).toLocalDate()
}

/** One event the model drafted from a caption, after [PostExtractionValidator] checked it. */
data class DraftedEvent(
    val date: LocalDate,
    val title: String,
    val startTime: LocalTime? = null,
    val doorsTime: LocalTime? = null,
    val acts: List<String> = emptyList(),
    /** The floor each of [acts] plays, in the same order. Null for an act the post gives no floor. */
    val actStages: List<String?> = List(acts.size) { null },
    val pricePresale: BigDecimal? = null,
    val priceBoxOffice: BigDecimal? = null,
    /** The passage of the caption or the image text the date rests on. */
    val evidence: String,
    val confidence: Double,
    /** The text the model read off the post's images, word for word. Null when no image was sent. */
    val flyerText: String? = null
)

/** A check that drops a drafted event. [label] is what the log names. */
enum class DraftCheck(
    val label: String
) {
    DATE("the date is not an ISO date"),
    TITLE("the title is empty or too long"),
    CONFIDENCE("the confidence is under the floor"),
    EVIDENCE_LENGTH("the evidence is too short or too long"),
    EVIDENCE_NOT_QUOTED("the evidence is not in the caption or the image text"),
    HORIZON("the date is before the post or too far after it"),
    WEEKDAY("the date is not on the weekday the evidence names")
}

/** A drafted event a check dropped. [date] is the model's value as given, cut short. */
data class DroppedEvent(
    val date: String,
    val check: DraftCheck
)

/** The events that passed every check, and the ones that did not. */
data class ParsedAnswer(
    val events: List<DraftedEvent>,
    val dropped: List<DroppedEvent> = emptyList()
)

/** What one extraction call gave, and the tokens it cost. */
sealed interface ExtractionResult {
    val usage: TokenUsage

    /** The post announces these events. An empty list: it announces none, or none survived the checks. */
    data class Events(
        val events: List<DraftedEvent>,
        override val usage: TokenUsage,
        val dropped: List<DroppedEvent> = emptyList()
    ) : ExtractionResult

    /** The model answered, and the answer was no JSON object or a refusal. Asking again gives the same answer. */
    data class Rejected(
        override val usage: TokenUsage,
        /** The answer was no JSON at all (#4108), rather than a refusal or another kind of value. */
        val notJson: Boolean = false
    ) : ExtractionResult

    /** No answer came back: the call failed, or there is no key. The post is read again on the next pass. */
    data object Failed : ExtractionResult {
        override val usage: TokenUsage = TokenUsage.NONE
    }
}

/**
 * Turns the model's JSON into [DraftedEvent]s, and drops every part that fails a check.
 *
 * A caption is a venue's promotional text, so the answer is untrusted. The date must quote the
 * caption, fall on the weekday the quote names, and lie between the post's day and [HORIZON_DAYS]
 * after it. A start time, a doors time and a price must each appear in the caption. An act must appear in it too,
 * or spell a handle in it. A floor that does not appear is dropped, and its act stays.
 *
 * When images were sent, the model also copies the text it reads on them into `flyerText`, and every
 * check accepts that text beside the caption (ADR-049). Nothing here can prove the image says it: the
 * person who approves the draft compares the flyer text with the post.
 */
object PostExtractionValidator {
    private const val MAX_TITLE_LENGTH = 200
    private const val MAX_LOGGED_DATE_LENGTH = 20

    /** A flyer with a long lineup is a few hundred characters. More is not a copy of a flyer. */
    private const val MAX_FLYER_TEXT_LENGTH = 3000

    /** A post announces a night months ahead at most. A date further out is a wrong year. */
    const val HORIZON_DAYS = 300L

    private val HANDLE = Regex("[\\p{L}\\p{N}._]+")
    private val NOT_LETTER_OR_DIGIT = Regex("[^\\p{L}\\p{N}]")
    private const val MIN_NAME_LETTERS = 3

    /** "Barfloor (Keller oben)" is the Barfloor. */
    private val FLOOR_REMARK = Regex("\\s*\\([^)]*\\)")

    /** "Holzfloor by THE UNKNOWN" is the Holzfloor. */
    private val FLOOR_HOST = Regex("\\s+(?:hosted\\s+)?by\\s.*", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))

    /** Whole names only: "so", "do" and "sun" are words, and a false weekday would drop a right date. */
    private val WEEKDAYS: Map<DayOfWeek, Regex> =
        mapOf(
            DayOfWeek.MONDAY to "monday|montag",
            DayOfWeek.TUESDAY to "tuesday|dienstag",
            DayOfWeek.WEDNESDAY to "wednesday|mittwoch",
            DayOfWeek.THURSDAY to "thursday|donnerstag",
            DayOfWeek.FRIDAY to "friday|freitag",
            DayOfWeek.SATURDAY to "saturday|samstag|sonnabend",
            DayOfWeek.SUNDAY to "sunday|sonntag"
        ).mapValues { (_, names) -> Regex("(?<![\\p{L}])(?:$names)(?![\\p{L}])", RegexOption.IGNORE_CASE) }

    /**
     * Null when the answer parses as no JSON object.
     *
     * @throws de.norm.events.ai.UnparseableAnswer for text that is no JSON at all.
     */
    fun parse(
        raw: String,
        input: PostInput,
        minConfidence: Double
    ): ParsedAnswer? {
        val root = ModelAnswer.jsonObject(raw) ?: return null
        val events =
            root
                .path("events")
                .takeIf { it.isArray && root.path("isEvent").asBoolean(false) }
                ?.toList()
                .orEmpty()
        val flyerText = flyerText(root, input)
        // Everything the model read: a fact must be quoted from one of the two.
        val read = listOfNotNull(input.caption.takeIf { it.isNotBlank() }, flyerText).joinToString("\n")
        val dropped = mutableListOf<DroppedEvent>()
        val kept =
            events.mapNotNull { node ->
                val failed = failedCheck(node, input, read, minConfidence)
                if (failed == null) {
                    event(node, flyerText, read)
                } else {
                    dropped +=
                        DroppedEvent(
                            node
                                .path("date")
                                .asString("")
                                .trim()
                                .take(MAX_LOGGED_DATE_LENGTH),
                            failed
                        )
                    null
                }
            }
        // A post that names one night twice ("Friday … October 16th") gives one draft.
        return ParsedAnswer(kept.groupBy { it.date }.map { (_, same) -> same.maxBy { it.confidence } }, dropped)
    }

    /** Read only when images were sent, so a caption-only answer cannot widen its own checks. */
    private fun flyerText(
        root: JsonNode,
        input: PostInput
    ): String? =
        root
            .path("flyerText")
            .asString("")
            .trim()
            .takeIf { input.images.isNotEmpty() && it.isNotEmpty() }
            ?.take(MAX_FLYER_TEXT_LENGTH)

    /** The first check [node] fails, or null when it passes all of them. */
    private fun failedCheck(
        node: JsonNode,
        input: PostInput,
        read: String,
        minConfidence: Double
    ): DraftCheck? {
        val evidence = node.path("evidence").asString("").trim()
        val date = date(node.path("date").asString(""))
        return when {
            date == null -> DraftCheck.DATE

            node
                .path("title")
                .asString("")
                .trim()
                .length !in 1..MAX_TITLE_LENGTH -> DraftCheck.TITLE

            node.path("confidence").asDouble(-1.0) !in minConfidence..1.0 -> DraftCheck.CONFIDENCE

            evidence.length !in ModelAnswer.EVIDENCE_LENGTH -> DraftCheck.EVIDENCE_LENGTH

            !QuotedText.eachLineOccursIn(evidence, read) -> DraftCheck.EVIDENCE_NOT_QUOTED

            date !in input.postedOn..input.postedOn.plusDays(HORIZON_DAYS) -> DraftCheck.HORIZON

            // A quote that names a weekday must name the one the date falls on. A quote that names none passes.
            WEEKDAYS.filterValues { it.containsMatchIn(evidence) }.keys.let { it.isNotEmpty() && date.dayOfWeek !in it } -> DraftCheck.WEEKDAY

            else -> null
        }
    }

    /** [node] after [failedCheck] passed it. */
    private fun event(
        node: JsonNode,
        flyerText: String?,
        caption: String
    ): DraftedEvent {
        val date = checkNotNull(date(node.path("date").asString("")))
        val acts = billedActs(node, caption)
        return DraftedEvent(
            date = date,
            title = node.path("title").asString("").trim(),
            startTime = ModelAnswer.time(node.path("startTime").asString(""))?.takeIf { ModelAnswer.namesHour(it, caption) },
            doorsTime = ModelAnswer.time(node.path("doorsTime").asString(""))?.takeIf { ModelAnswer.namesHour(it, caption) },
            acts = acts.map { it.name },
            actStages = acts.map { it.stage },
            pricePresale = ModelAnswer.price(node.get("pricePresale"))?.takeIf { ModelAnswer.namesPrice(it, caption) },
            priceBoxOffice = ModelAnswer.price(node.get("priceBoxOffice"))?.takeIf { ModelAnswer.namesPrice(it, caption) },
            evidence = node.path("evidence").asString("").trim(),
            confidence = node.path("confidence").asDouble(),
            flyerText = flyerText
        )
    }

    private data class BilledAct(
        val name: String,
        val stage: String?
    )

    /** The acts the post names, each with its floor. An act given as a plain string has none. */
    private fun billedActs(
        node: JsonNode,
        caption: String
    ): List<BilledAct> =
        node
            .path("acts")
            .toList()
            .map { act ->
                if (act.isObject) {
                    BilledAct(act.path("name").asString("").trim(), stage(act.path("floor").asString(""), caption))
                } else {
                    BilledAct(act.asString("").trim(), stage = null)
                }
            }.filter { it.name.isNotEmpty() && namedIn(it.name, caption) }
            .distinctBy { it.name }

    /** [floor] without a remark, a host or a colon, or null when the post does not name it. */
    private fun stage(
        floor: String,
        caption: String
    ): String? =
        floor
            .replace(FLOOR_REMARK, "")
            .replace(FLOOR_HOST, "")
            .trim { it.isWhitespace() || it == ':' }
            .takeIf { it.isNotEmpty() && QuotedText.occursIn(it, caption) }

    /** The act as written, or the name a handle spells: "henningbaer_" as "Henning Baer", "amoral___dj" as "Amoral". */
    private fun namedIn(
        act: String,
        caption: String
    ): Boolean {
        if (QuotedText.occursIn(act, caption)) return true
        val name = letters(act)
        // Half the handle at least, so a short fragment of an unrelated handle does not pass as a name.
        return name.length >= MIN_NAME_LETTERS &&
            HANDLE.findAll(caption).map { letters(it.value) }.any { name in it && name.length * 2 >= it.length }
    }

    private fun letters(text: String): String = QuotedText.normalise(text).replace(NOT_LETTER_OR_DIGIT, "")

    private fun date(value: String): LocalDate? =
        try {
            LocalDate.parse(value.trim())
        } catch (_: DateTimeParseException) {
            null
        }
}
