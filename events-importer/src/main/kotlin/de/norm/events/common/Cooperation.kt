package de.norm.events.common

/**
 * Joins an organiser to its partner, spaced on both sides: "A in Kooperation mit B", "A in Zusammenarbeit mit B". Here, not
 * in `promoter`, because a scraper splits its own credits on it too and may not depend on `promoter`.
 */
val COOPERATION_REGEX = Regex("""\s+in\s+(?:kooperation|zusammenarbeit)\s+mit\s+""", RegexOption.IGNORE_CASE)
