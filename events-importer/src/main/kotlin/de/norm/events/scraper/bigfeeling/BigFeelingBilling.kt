package de.norm.events.scraper.bigfeeling

/**
 * The acts in a BigFeeling title. A night that names its lineup after `mit` or `w/.` bills those acts
 * (`Schlagernacht Bernau mit Marianne Rosenberg, Claudia Jung, Marie Reim u.w.`), and a band's line-up word is not an act
 * (`Youn Sun Nah & Trio`). Any other title is the billing as it stands.
 */
internal fun bigFeelingBilling(title: String): String {
    val lineup = LINEUP.find(title)?.groupValues?.get(1)
    return (lineup ?: title)
        .replace(MORE_ACTS, "")
        .replace(ENSEMBLE, "")
        .trim()
}

/**
 * Whether [description] bills a classical orchestra: a `Konzertorchester`, `Sinfonieorchester`, `Staatsorchester` or
 * `Kammerorchester`, or a `Philharmonie`. A bare `Orchester` does not count, because a film-music or tribute night names one too.
 */
internal fun billsAnOrchestra(description: String?): Boolean = description != null && ORCHESTRA.containsMatchIn(description)

/** The postponement a title carries after the name, `Heino - VERSCHOBEN VOM 22.11.2026`, which is no part of it. */
internal fun withoutPostponement(title: String): String = title.replace(POSTPONED, "").trim()

private val LINEUP = Regex("""\s(?:mit|w/\.?)\s+(?:(?:der|den|dem)\s+(?:Familie\s+)?)?(.+)$""", RegexOption.IGNORE_CASE)
private val MORE_ACTS = Regex("""\s+(?:u\.\s?w\.|u\.\s?v\.\s?m\.|und viele mehr)\s*$""", RegexOption.IGNORE_CASE)
private val ENSEMBLE = Regex("""\s*&\s*(?:Trio|Quartett|Quintett|Band)$""", RegexOption.IGNORE_CASE)
private val ORCHESTRA = Regex("""\b\p{L}*(?:Konzert|Sinfonie|Symphonie|Staats|Kammer)orchester\b|\bPhilharmoni(?:e|ker)\b""", RegexOption.IGNORE_CASE)
private val POSTPONED = Regex("""\s+[-–]\s+VERSCHOBEN\b.*$""", RegexOption.IGNORE_CASE)
