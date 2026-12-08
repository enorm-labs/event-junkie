package de.norm.events.scraper.heimathafen

import de.norm.events.scraper.blankToNull

/**
 * The promoters named by the ACF `event_organiser` [text], or none. `"Eine Veranstaltung von <name>"` (or `vom`, `des`, `der`)
 * credits the name and each partner after `in Kooperation mit` (#5672). Other prose names performers or only a sponsor logo.
 *
 * When the house credits itself or its operator Saalbau Neukölln, the partners follow `mit`, and these can be the
 * performers. So such a partner counts only with a [COMPANY_MARKER] or on [KNOWN_PARTNERS], and the house never does.
 */
internal fun organiserPromoters(text: String): List<String> {
    HOUSE_COOPERATION.find(text)?.let { return houseCooperationPartners(text.substring(it.range.last + 1)) }
    val intro = ORGANISER_INTRO.find(text) ?: return emptyList()
    val credit = text.substring(intro.range.last + 1).substringBefore('/')
    val parts = credit.split(COOPERATION, limit = 2)
    if (intro.isGenitive() && AND.containsMatchIn(parts.first())) return emptyList()
    val partners = parts.getOrNull(1)?.split(PARTNER_SEPARATOR).orEmpty()
    return (listOf(parts.first()) + partners)
        .mapNotNull(::cleanPromoterPart)
        .filterNot { HOUSE.matches(it) }
        .distinct()
}

/**
 * The company partners of a house cooperation. A list is split on `, ` but on ` und ` only between two companies or
 * before an article, so `Wort und Herzschlag` stays one name and `Literatur LIVE und dem Ullstein Verlag` is two.
 */
private fun houseCooperationPartners(partners: String): List<String> =
    partners
        .split(SENTENCE_END, limit = 2)
        .first()
        .substringBefore('/')
        .split(LIST_COMMA)
        .flatMap(::splitCompaniesOnUnd)
        .mapNotNull(::cleanPromoterPart)
        .filter { COMPANY_MARKER.containsMatchIn(it) || it.lowercase() in KNOWN_PARTNERS }
        .filterNot { HOUSE.matches(it) }
        .distinct()

private fun splitCompaniesOnUnd(part: String): List<String> {
    val pieces = part.split(AND)
    return pieces.drop(1).fold(mutableListOf(pieces.first())) { names, next ->
        val last = names.last()
        val markers = listOf(last, next).count { COMPANY_MARKER.containsMatchIn(it) }
        val separate = markers == 2 || (markers == 1 && LEADING_ARTICLE.containsMatchIn(next))
        if (separate) names += next else names[names.lastIndex] = "$last und $next"
        names
    }
}

private fun cleanPromoterPart(part: String): String? =
    part
        .trim()
        .replace(LEADING_ARTICLE, "")
        .trimEnd(',', '.', '&', ' ')
        .blankToNull()

/** The one organiser phrasing that unambiguously names a promoter, with `von`, `vom`, `des` or `der`. */
private val ORGANISER_INTRO = Regex("""^\s*eine\s+veranstaltung\s+(?:vo[nm]|des|der)\s+""", RegexOption.IGNORE_CASE)

/**
 * True for a `des` or `der` credit. Its organiser can hold a joined pair, `der Robert Bosch Academy und Holtzbrinck Berlin`,
 * which no rule tells from a name with `und` in it, so such a credit names nobody.
 */
private fun MatchResult.isGenitive(): Boolean = value.trimEnd().lowercase().let { it.endsWith(" des") || it.endsWith(" der") }

/**
 * The house or its operator crediting itself with partners: `Eine Veranstaltung des Heimathafen Neukölln in Kooperation
 * mit`, `Eine Kooperation der Saalbau Neukölln Kultur & Veranstaltungs GmbH mit`.
 */
private val HOUSE_COOPERATION =
    Regex(
        """^\s*eine\s+(?:veranstaltung|kooperation)\s+(?:des|der|vom|von)\s+(?:heimathafen\s+neuk(?:ö|oe)lln|saalbau\s+neuk(?:ö|oe)lln.*?)""" +
            """\s+(?:in\s+(?:kooperation|zusammenarbeit)\s+)?mit\s+""",
        RegexOption.IGNORE_CASE
    )

/** Joins a `von` credit to its partners: `Altneuland Press in Kooperation mit der Heinrich-Böll-Stiftung`. */
private val COOPERATION = Regex("""\s+in\s+(?:kooperation|zusammenarbeit)\s+mit\s+""", RegexOption.IGNORE_CASE)

/** Separates the partners after [COOPERATION]: `Literatur LIVE, dem Heimathafen Neukölln und der Thalia Buchhandlung`. */
private val PARTNER_SEPARATOR = Regex(""",\s+|\s+und\s+""")

private val LIST_COMMA = Regex(""",\s+""")

private val AND = Regex("""\s+und\s+""")

/** A full stop that ends a sentence, not the one of an abbreviation: `Festwochen. Die Produktion …`, not `e.V. und`. */
private val SENTENCE_END = Regex("""(?<!\b\p{L})\.\s+(?=\p{Lu}\p{Ll})""")

/** A legal form or a publisher, which a person's name never carries. Case-sensitive: `UG`, not `ug`. */
private val COMPANY_MARKER = Regex("""(?<!\p{L})(?:GbR|g?GmbH|gUG|UG|u\.\s?G\.?|e\.\s?V\.?|Verlag\p{L}*)(?!\p{L})""")

/** The partners without a legal form in their name that are organisers, never performers. Lower case. */
private val KNOWN_PARTNERS = setOf("literatur live", "thalia buchhandlung")

/** Lower case only: a capital `Der` or `Die` starts a name, as in `Die Gorillas Show GbR`. */
private val LEADING_ARTICLE = Regex("""^\s*(?:der|die|das|dem|den|des)\s+""")

/** The venue, or the company that runs its building, named as its own partner. */
private val HOUSE = Regex("""heimathafen(?:\s+neuk(?:ö|oe)lln)?|saalbau\s+neuk(?:ö|oe)lln.*""", RegexOption.IGNORE_CASE)
