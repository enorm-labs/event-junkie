package de.norm.events.common

/**
 * The invisible formatting characters a CMS editor pastes, removed: zero-width space, non-joiner and joiner, word joiner,
 * byte-order mark, soft hyphen. `\s` matches none of them, so each survives a trim. A name that keeps one looks right
 * and matches no search (`Miro Pajic` behind a U+2060).
 */
fun String.withoutInvisibleFormatChars(): String = replace(INVISIBLE_FORMAT_CHARS, "")

private val INVISIBLE_FORMAT_CHARS = Regex("""[\u200B-\u200D\u2060\uFEFF\u00AD]""")

/**
 * The C0 control characters and DEL removed, which a venue pastes from a PDF (`Live\u0002Dance-Act`, #6338). A browser draws
 * one as nothing or as a box, and a search misses the word. A line feed, a carriage return and a tab stay: the paragraph
 * handling reads them.
 */
fun String.withoutControlChars(): String = replace(CONTROL_CHARS, "")

private val CONTROL_CHARS = Regex("""[\u0000-\u0008\u000B\u000C\u000E-\u001F\u007F]""")
