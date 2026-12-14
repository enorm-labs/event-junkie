package de.norm.events.scraper

/**
 * Whether [text] holds a word with which a touring production names itself rather than its cast: `Magic Gregorian Night`,
 * `The Whitney Houston Story`, `Viva Frida – Eine musikalische Hommage`, `Bridgerton Musik bei Kerzenschein`. Such a title
 * bills no act. The caller decides which part of a title it reads, and whether a lineup after `mit` wins (#6527).
 */
fun hasProductionWord(text: String): Boolean = PRODUCTION_WORD.containsMatchIn(text)

private val PRODUCTION_WORD =
    Regex(
        """\b(?:Show|Night|Story|Hommage|Tournee|Tribute|Experience|Hitparade|Kerzenschein|Tanzmusik|The Concert|Lieder vom|in Sand gemalt)\b|Weihnacht\b""",
        RegexOption.IGNORE_CASE
    )
