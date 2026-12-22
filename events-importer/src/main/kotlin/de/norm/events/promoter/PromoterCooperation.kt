package de.norm.events.promoter

import de.norm.events.common.COOPERATION_REGEX

/**
 * The organiser and the partner of a credit joined by [COOPERATION_REGEX]: "Stadt Ludwigsfelde in Kooperation mit Pro
 * Ludwigsfelde e. V." is two promoters (#7152). A lowercase article before the partner goes. [raw] alone without the phrase.
 */
fun cooperationPromoterParts(raw: String): List<String> =
    raw
        .split(COOPERATION_REGEX, limit = 2)
        .mapIndexed { index, part -> (if (index == 0) part else part.replace(LEADING_LOWERCASE_ARTICLE_REGEX, "")).trim() }
        .filter(String::isNotEmpty)
        .ifEmpty { listOf(raw) }

/** Lower case only: a capital "Die" starts a name, as in "Die Gorillas Show GbR". */
private val LEADING_LOWERCASE_ARTICLE_REGEX = Regex("""^\s*(?:der|die|das|dem|den|des)\s+""")
