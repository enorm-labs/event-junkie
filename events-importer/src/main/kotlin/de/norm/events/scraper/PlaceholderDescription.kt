package de.norm.events.scraper

/**
 * Whether the whole of [text] is a placeholder where the venue's text will go: `TBA`, `TBC`, `TBD` or `t.b.a.`, also as
 * `+TBA` or `& TBA`, in any case, or nothing but dashes, dots and rule characters (#7430). A placeholder inside a sentence
 * ("Line-up TBA, doors 23:00") is the venue's text. Bogen47 and Kühlspot cut a placeholder line out of a longer text themselves.
 */
fun isPlaceholderDescription(text: String): Boolean {
    val trimmed = text.trim()
    return trimmed.isNotEmpty() && (UNANNOUNCED.matches(trimmed) || ONLY_RULE_CHARACTERS.matches(trimmed))
}

/** [text], or null when it is only a placeholder ([isPlaceholderDescription]). */
internal fun withoutPlaceholder(text: String): String? = text.takeUnless(::isPlaceholderDescription)

private val UNANNOUNCED = Regex("""(?:[+&]\s*)?t\.?\s?b\.?\s?[acd]\.?""", RegexOption.IGNORE_CASE)

private val ONLY_RULE_CHARACTERS = Regex("""[\s_\-–—‐‑‒―*+=~#•·.…]+""")
