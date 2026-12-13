package de.norm.events.scraper.lindenpark

/**
 * The act and the rest of a Lindenpark title, which bills `ACT – show or tour name`:
 * `CASTLE RAT – ‚Summon The Beasts‘ European Tour 2027`, `DJ RENGO • ANIVERSARIO PARTY No. IV feat. …`.
 *
 * - The act is the text before the first spaced dash, bullet, bar or `!`. Guests after `feat.` stay billed.
 * - A series name heads the title when the rest ends `mit <ACT>`: `LINDENPUNK – Stabil bleiben mit RAWSIDE`.
 * - A trailing year (`KEIMZEIT. 2027`), `auf Tour` and `uvm.` are no part of a name.
 * - A `Support:` line after a bar stays the rest, so the shared billing reads it as support, and so does a bracketed
 * guest, `(+ Special Guest: Paul Holland)`.
 */
internal data class LindenparkBilling(
    val act: String,
    val rest: String?
)

internal fun lindenparkBilling(title: String): LindenparkBilling {
    val parts = title.split(SEPARATOR, limit = 2)
    val head = parts[0]
    val rest =
        parts
            .getOrNull(1)
            ?.replace(GUEST_BRACKET, "+ $1")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
    val guests = rest?.let { FEATURING.find(it)?.value }
    val named = rest?.takeIf { guests == null }?.let { CLOSING_ACT.find(it)?.groupValues?.get(1) }
    val act = (named ?: head).let { if (guests != null) "$it $guests" else it }
    return LindenparkBilling(act.replace(NOT_A_NAME, "").trim().trimEnd('.', ' '), rest?.takeIf { guests == null && named == null })
}

private val SEPARATOR = Regex("""\s+[–•|!]\s*""")
private val GUEST_BRACKET = Regex("""\(\+\s*([^)]*)\)""")
private val FEATURING = Regex("""\bfeat\.\s+.+$""", RegexOption.IGNORE_CASE)
private val CLOSING_ACT = Regex("""\bmit\s+(\S.*)$""")
private val NOT_A_NAME = Regex("""(?:\s+u\.?\s?v\.?\s?m\.?|\.?\s+(?:19|20)\d{2}|\s+auf\s+tour)\s*$""", RegexOption.IGNORE_CASE)
