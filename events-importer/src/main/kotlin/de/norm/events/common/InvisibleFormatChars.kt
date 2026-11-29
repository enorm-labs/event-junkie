package de.norm.events.common

/**
 * The invisible formatting characters a CMS editor pastes, removed: zero-width space, non-joiner and joiner, word joiner,
 * byte-order mark, soft hyphen. `\s` matches none of them, so each survives a trim. A name that keeps one looks right
 * and matches no search (`Miro Pajic` behind a U+2060).
 */
fun String.withoutInvisibleFormatChars(): String = replace(INVISIBLE_FORMAT_CHARS, "")

private val INVISIBLE_FORMAT_CHARS = Regex("""[\u200B-\u200D\u2060\uFEFF\u00AD]""")
