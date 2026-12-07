package de.norm.events.scraper

// A house move written with "verschoben", the postponement verb (#6091). parseEventStatus reads it as
// RELOCATED, and parseRelocation reads the two houses from the same sentence.

/**
 * Whether a sentence of [text] moves the show to another house with "verschoben": Huxleys and Hole 44
 * both print "Die Show wird aus dem Huxleys ins Hole44 verschoben" (#6091). The name must start with
 * a capital and must not be a time ("in den März 2027", "ins Frühjahr"). A sentence with "auf <date>"
 * moves the date, and [resolvePostponedMove] reads its house. The case is kept, so it reads the
 * original text, not the lower-cased one.
 */
internal fun movesHouse(text: String): Boolean =
    SENTENCE_BREAK.split(text).any { sentence ->
        VERSCHOBEN_INS_HAUS.containsMatchIn(sentence) && !POSTPONED_TO_DATE.containsMatchIn(sentence)
    }

/** A time a show is moved into, not a house: a month, a season, the year, a holiday. */
private val TIME_WORD =
    (GERMAN_MONTH_NAMES + listOf("Maerz", "(?:Früh|Spät)?(?:jahr|sommer|herbst|winter)", "Frühling", "Zukunft"))
        .plus(listOf("Ostern", "Weihnacht\\w*", "Advent", "Neujahr"))
        .joinToString("|")

/** "ins", "in den", "in das" or "in die", then a capitalised name that is no [TIME_WORD]. */
private val INTO_HOUSE = """(?iu:\bins|\bin\s+d(?:en|as|ie))\s+(?!(?iu:$TIME_WORD)\b)\p{Lu}"""

/**
 * The house before the verb, with no clause break between ("ins Hole44 verschoben"), or right after
 * it ("verschoben ins Hole44"). "nach" is left out: "nach Rücksprache verschoben" names no house.
 */
private val VERSCHOBEN_INS_HAUS =
    Regex("""$INTO_HOUSE[^.!?,;:\n]*?(?iu:verschoben)\b|(?iu:\bverschoben)\s+$INTO_HOUSE""")
