package de.norm.events.scraper

/**
 * Whether a venue's text says the night is closed to the public: `Eintritt nur für geladene Gäste` (Kesselhaus, #4422), a
 * `Geschlossene Gesellschaft`, a `Privatveranstaltung`. Nobody can buy a way in, so it is not imported.
 *
 * Pass the ticket or note text, not a bare title: Sartre's play is called `Geschlossene Gesellschaft`.
 */
fun isClosedToPublic(text: String?): Boolean = text != null && CLOSED_TO_PUBLIC.containsMatchIn(text)

private val CLOSED_TO_PUBLIC =
    Regex(
        listOf(
            """\bnur\s+f(?:ü|ue)r\s+(?:geladene|eingeladene)\s+g(?:ä|ae)ste\b""",
            """\bgeschlossene\s+gesellschaft\b""",
            """\bprivat\s*veranstaltung\b""",
            """\bprivate\s+veranstaltung\b"""
        ).joinToString("|"),
        RegexOption.IGNORE_CASE
    )

/**
 * Whether a title is only a closure notice: `closed`, `SORRY WE ARE CLOSED`, `closed for Christmas`, `heute geschlossen`.
 * Soulcat, The Door and Minimal Bar post their closed days as calendar entries, and none is a night (#6253).
 * A title that only contains the word is no notice: `Closed Captions`.
 */
fun isClosureNotice(title: String?): Boolean = title != null && CLOSURE_NOTICE.matches(title.trim().trimEnd { it == '!' || it == '.' })

private val CLOSURE_NOTICE =
    Regex(
        """(?:sorry,?\s+)?(?:(?:we\s+are\s+|we['’]re\s+)?closed(?:\s+for\s+\p{L}+(?:\s+\p{L}+){0,3})?|(?:heute\s+)?geschlossen)""",
        RegexOption.IGNORE_CASE
    )
