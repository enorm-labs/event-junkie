package de.norm.events.scraper

/** `Lineup`, `Line-up`, `LINE UP` or `Line - up`, for a pattern that adds its own anchor and colon (#5487). */
const val LINE_UP_WORD = """line\s*-?\s*up"""

/**
 * The "and many more" that closes a list: `uvm.`, `u.v.m.`, `und viele mehr`, for a pattern that adds its own anchor and
 * case flag. Not a name's first letters: `Uvma` is no marker.
 */
const val AND_MORE_WORDS = """(?:\bu\.?\s?v\.?\s?m\.?|\bund\s+viele\s+mehr)(?![\p{L}\d])"""

/**
 * The names of a list that a `DJs` label has already marked as one: `A, B & C`, `A und B`. Only for such a list, because
 * every join cuts: a bare title can hold a band's `&`. A [knownBillingActs] name stays whole, and so does a name with an
 * unspaced join (`R&B Ralf`).
 */
fun splitDjList(list: String): List<String> =
    (knownBillingActs(list) ?: list.split(',').flatMap { part -> knownBillingActs(part) ?: part.split(DJ_JOIN) })
        .map { it.trim() }
        .filter { it.isNotEmpty() }

private val DJ_JOIN = Regex("""\s+(?:und|and)\s+|\s+[&+]\s*|\s*[&+]\s+""", RegexOption.IGNORE_CASE)

/**
 * Whether a line-up [slot] is an unnamed guest or resident: `+ Guest 1`, `Guests`, `+Special Guest`, `Surprise Resident`.
 * Ohm and Tresor bill such a slot (event 22273). `Guest Lister` is an act.
 */
fun isGuestSlot(slot: String): Boolean = GUEST_SLOT.matches(slot.trim())

private val GUEST_SLOT = Regex("""\+?\s*(?:(?:special|surprise|secret)\s+)?(?:guests?|residents?)(?:\s*\d+)?""", RegexOption.IGNORE_CASE)

/**
 * Whether a room [heading] names a programme item, not a music floor: `Performances`, `Interactive Stations`,
 * `Workshop at 8pm`. The names under it are shows, not acts (#6440). A floor that only contains such a word,
 * `Performance Floor`, is a music floor.
 */
fun isProgrammeHeading(heading: String): Boolean = PROGRAMME_HEADING.matches(heading.trim())

private val PROGRAMME_HEADING =
    Regex("""(?:performances?|interactive\s+stations?|workshops?(?:\s+(?:at|from|ab|um)\s+.+)?)""", RegexOption.IGNORE_CASE)

/** Whether [line] closes as a sentence and has [minWords] words; a shorter one can be a name: `arkadiusz.`, `Bleach!`. */
fun endsAsSentence(
    line: String,
    minWords: Int
): Boolean = SENTENCE_END.containsMatchIn(line) && line.split(WHITESPACE).size >= minWords

private val SENTENCE_END = Regex("""[.!?]$""")
