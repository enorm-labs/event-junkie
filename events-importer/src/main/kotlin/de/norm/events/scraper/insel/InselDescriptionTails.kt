package de.norm.events.scraper.insel

/** [lines] less a closing run of [MIN_TOUR_DATES] or more tour dates, and the short heading above the run. */
internal fun withoutTourDates(lines: List<String>): List<String> {
    val run = lines.takeLastWhile { TOUR_DATE_LINE.containsMatchIn(it) }.size
    if (run < MIN_TOUR_DATES) return lines
    val rest = lines.dropLast(run)
    val heading = rest.lastOrNull()?.takeIf { it.length <= MAX_METADATA_LINE && TOUR_HEADING.containsMatchIn(it) }
    return if (heading != null) rest.dropLast(1) else rest
}

/** Whether [line] is the title's act line with every origin tag gone and at most [MAX_TYPOS] letters changed: `Kinj Falcon (US)`. */
internal fun misspelledActLine(
    line: String,
    title: String
): Boolean {
    val bill = line.replace(ANY_ORIGIN_TAG, "").trim().lowercase()
    val name = title.replace(ANY_ORIGIN_TAG, "").trim().lowercase()
    return line.length <= MAX_METADATA_LINE && ANY_ORIGIN_TAG.containsMatchIn(line) && editDistance(bill, name) <= MAX_TYPOS
}

/** The Levenshtein distance of two short strings. */
private fun editDistance(
    a: String,
    b: String
): Int {
    var previous = IntArray(b.length + 1) { it }
    for (i in a.indices) {
        val current = IntArray(b.length + 1)
        current[0] = i + 1
        for (j in b.indices) {
            current[j + 1] = minOf(previous[j + 1] + 1, current[j] + 1, previous[j] + if (a[i] == b[j]) 0 else 1)
        }
        previous = current
    }
    return previous[b.length]
}

private const val MAX_TYPOS = 2

/** An origin tag anywhere in a bill: `Baphy (NO) + Midsummer Blaze (FR)`. */
private val ANY_ORIGIN_TAG = Regex("""\s*\(\s*\p{Lu}{2,3}\s*\)""")

/** What a heading over a list of tour dates names: `ROB LYNCH – Live 2027`, `Tourdaten`. */
private val TOUR_HEADING = Regex("""\blive\b|tour|termine|dates|\b(?:19|20)\d{2}\b""", RegexOption.IGNORE_CASE)

/** A line that opens with a day and a month, then a place: `05.04. Langenberg, KGB`. */
private val TOUR_DATE_LINE = Regex("""^\d{1,2}\.\d{1,2}\.(?:\d{2,4})?\s+\p{L}""")

private const val MIN_TOUR_DATES = 3
