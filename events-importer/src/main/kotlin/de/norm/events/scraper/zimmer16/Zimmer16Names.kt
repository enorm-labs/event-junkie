package de.norm.events.scraper.zimmer16

import de.norm.events.scraper.WHITESPACE

// The shape of a name on a Zimmer 16 bill, and whether the event page's text repeats it; Zimmer16Billing.kt decides who is billed.

/** The text describes [side] as a format, so it is a programme's name: `Cello Storm ist kein Konzert` (event 17540). */
internal fun isCalledAFormat(
    side: String,
    description: String
): Boolean =
    Regex(
        """(?<![\p{L}\p{N}])${Regex.escape(side)}\s+ist\s+k?eine?\s+(?:${FORMAT_WORDS.joinToString("|")})(?!\p{L})""",
        RegexOption.IGNORE_CASE
    ).containsMatchIn(description)

/** With [shouted], the name may be all capitals: a one-word act before a dash (`DILIAN – THE VOICE OF LOVE`). */
internal fun isActShaped(
    name: String,
    shouted: Boolean = false
): Boolean = name.split(WHITESPACE).none { it.lowercase() in CO_BILL_WORDS } && isNamed(name, shouted)

/** Not all capitals unless [shouted], not led by a stop word and not ending in a format word. */
internal fun isNamed(
    name: String,
    shouted: Boolean = false
): Boolean = (shouted || name.any { it.isLowerCase() }) && !isStopWordLed(name) && !endsInFormatWord(name)

internal fun isCapitalised(name: String): Boolean = name.split(WHITESPACE).all { it.firstOrNull()?.isUpperCase() == true }

internal fun endsInFormatWord(name: String): Boolean = name.substringAfterLast(' ').lowercase() in FORMAT_WORDS

internal fun isStopWordLed(name: String): Boolean = name.substringBefore(' ').lowercase() in STOP_WORDS

/** With [alone], an occurrence that a capitalised word follows is the start of a longer name and does not count. */
internal fun repeats(
    description: String,
    name: String,
    alone: Boolean = false
): Boolean =
    name.isNotBlank() &&
        Regex("""(?<![\p{L}\p{N}])${Regex.escape(name)}(?![\p{L}\p{N}])""" + if (alone) NO_LONGER_NAME else "").containsMatchIn(description)

private const val NO_LONGER_NAME = """(?![\p{Pi}\p{Pf}"']?\s+\p{Lu})"""
internal val CO_BILL_WORDS = setOf("und", "and", "&", "+")

/** The last word of a format, not an act: `Spook Show`, `Doppelkonzert`. */
private val FORMAT_WORDS = setOf("show", "revue", "konzert", "doppelkonzert", "lesung", "tour", "abend", "programm")
private val STOP_WORDS =
    setOf(
        "der",
        "die",
        "das",
        "den",
        "dem",
        "des",
        "ein",
        "eine",
        "einer",
        "einem",
        "einen",
        "eines",
        "mit",
        "im",
        "in",
        "am",
        "an",
        "auf",
        "aus",
        "bei",
        "vom",
        "von",
        "zum",
        "zur",
        "zu",
        "für",
        "über",
        "so",
        "wie",
        "was",
        "wer",
        "ja",
        "nein",
        "nicht",
        "noch",
        "mal",
        "ganz",
        "immer"
    )
