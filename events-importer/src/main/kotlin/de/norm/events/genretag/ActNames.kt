package de.norm.events.genretag

/**
 * [text] with each of the event's billed act [names] blanked out, so a name is never read as a genre: `mit DJ Dog Rock` gives no Rock (#6493).
 * Whole words, case-insensitive, the longest name first. A name under [MIN_MASKED_NAME] characters stays, so a two-letter act erases no prose.
 */
fun withoutActNames(
    text: String?,
    names: Collection<String>
): String? {
    if (text.isNullOrBlank()) return text
    return names
        .map { it.trim() }
        .filter { it.length >= MIN_MASKED_NAME }
        .distinct()
        .sortedByDescending { it.length }
        .fold(text) { masked, name -> masked.replace(actNamePattern(name), " ") }
}

private const val MIN_MASKED_NAME = 3

private fun actNamePattern(name: String): Regex = Regex("""(?<![\p{L}\p{N}])${Regex.escape(name)}(?![\p{L}\p{N}])""", RegexOption.IGNORE_CASE)
