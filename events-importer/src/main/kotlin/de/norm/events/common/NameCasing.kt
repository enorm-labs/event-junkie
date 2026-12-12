package de.norm.events.common

// De-shouting shared by the artist and promoter normalizers (#304) and the relocation note reader (#2213).
//
// A venue website writes the same name "GREEN LUNG" or "Green Lung", "TV NOIR" or "TV Noir".
// Slugs are case-insensitive, so both spellings resolve to one row — but whichever import creates
// the row first fixes its display name, so a name can be stored SHOUTING forever. [deshoutWord]
// title-cases a shouted word and leaves four kinds of token alone:
//   - tokens already carrying a lowercase letter, so intentional styling survives ("DJ Koze",
//     "will.i.am", "GoGo");
//   - tokens with a digit or a "." / "/" / "$" — stylised names and dotted initialisms rather
//     than plain words ("MC5", "AC/DC", "R.E.M.");
//   - recognised acronyms in [ACRONYMS], so "DJ KOZE" becomes "DJ Koze" and not "Dj Koze", and
//     "TV NOIR" becomes "TV Noir" and not "Tv Noir";
//   - nothing else: a short all-caps token ("JJ", "HB") is a word here, and the caller decides
//     when a whole name is an initialism instead, via [isShortInitialism].
//
// The artist normalizer also reads the whole billing, via [isMixedCase] and [isCapitals], and keeps
// "HB&P Soundsystem" as written, and keeps a one-word initialism, symbols aside ([isStyledInitialism]).
// Otherwise a genuine all-caps name of three or more letters that is not in [ACRONYMS] ("MUNA",
// "NAFT") is title-cased here like any shouted word, since nothing here tells the two apart.
// MusicBrainz is the lookup table: an artist with an EXACT match takes MusicBrainz's spelling when it
// differs from the stored name in letter case only, and the slug stays (ArtistEnrichment, #2317). A
// promoter has no such lookup. Display-only either way: slugs are case-insensitive, so the resolved row is unaffected.

/**
 * Title-cases a shouted word (see [isShoutedWord]); returns any other token unchanged. A hyphen
 * joins words, so each part is de-shouted on its own: "K-POP" to "K-Pop", "DJ-SLOT" to "DJ-Slot"
 * (#1846). A `*` joins words too when each side has two letters or more: "BIGA*RANX" to "Biga*Ranx".
 * A star beside one letter censors a word, which stays whole ("F*CK" to "F*ck"). A token with a
 * digit or a stylising character stays whole, as before ("BLINK-182"). So does a token that styles
 * Latin letters with a letter of another script or a symbol ("KABΛNI", "BL△CK"): its lowercase is a
 * different letter, not the same name in small print.
 */
fun String.deshoutWord(): String =
    when {
        any { it.isDigit() || it in STYLISED_CHARS } || OTHER_SCRIPT_STYLING.containsMatchIn(this) -> this
        '-' in this -> split('-').joinToString("-") { it.deshoutPart() }
        else -> deshoutPart()
    }

/**
 * De-shouts a name word by word with [deshoutWord], splitting on single spaces after a trim:
 * "TC THE 3RD" to "TC The 3RD". A venue scraper calls it on a name it has already cut from the billing.
 */
fun deshout(name: String): String = name.trim().split(' ').joinToString(" ") { it.deshoutWord() }

private fun String.deshoutPart(): String {
    val starred = split('*')
    return when {
        starred.size > 1 && starred.all { part -> part.count(Char::isLetter) >= 2 } -> starred.joinToString("*") { it.deshoutPart() }
        isShoutedWord() -> titleCaseKeepingPunctuation()
        else -> this
    }
}

/**
 * Whether the token is a short initialism to keep verbatim: only letters, no lowercase, and at
 * most [SHORT_INITIALISM_MAX_LEN] characters long. Far more often an initialism than a shouted
 * word ("JJ", "MØ", "HB"), and it reads as a typo title-cased. Callers apply it to a whole name
 * rather than to every token, so a short word inside a longer shouted name still de-shouts
 * ("WARS OF ATTRITION" -> "Wars of Attrition").
 */
fun String.isShortInitialism(): Boolean = length <= SHORT_INITIALISM_MAX_LEN && any { it.isLetter() } && none { it.isLowerCase() || it.isDigit() }

/**
 * Whether a one-word name is an initialism to keep verbatim, its symbols set aside: `D@W` reads as `DW`, `F*CD` as `FCD` (#5126).
 * Its letters are a [isShortInitialism], or up to [VOWELLESS_INITIALISM_MAX_LEN] capitals with no vowel ("CCTV", "TZK"). A name
 * with a vowel can be a word ("MUNA", `FUNK@DELIC`) and stays a shouted one. Callers apply it to a whole name, never to every token.
 */
fun String.isStyledInitialism(): Boolean {
    if (any { it.isLowerCase() || it.isDigit() }) return false
    val letters = filter(Char::isLetter)
    val vowelless = letters.length <= VOWELLESS_INITIALISM_MAX_LEN && letters.all { it.isUpperCase() && it !in VOWELS }
    return letters.isNotEmpty() && (letters.isShortInitialism() || vowelless)
}

/**
 * Whether the token has a capital and a lowercase letter ("Soundsystem", "GreyZone"): a billing that
 * holds one is styled, not shouted. `ß` has no capital in common use, so "GROßE" is not mixed case.
 */
fun String.isMixedCase(): Boolean = any { it.isUpperCase() } && any { it.isCasedLowercase() }

/** Whether the token has letters and no lowercase one other than `ß` ("HB&P", "MC5", "GROßE"). */
fun String.isCapitals(): Boolean = any { it.isLetter() } && none { it.isCasedLowercase() }

private fun Char.isCasedLowercase(): Boolean = isLowerCase() && this != 'ß'

/** Max length of an all-caps token kept as an initialism rather than de-shouted. */
private const val SHORT_INITIALISM_MAX_LEN = 2

/** Max length of a vowelless all-caps token kept as an initialism ("TMBM"). */
private const val VOWELLESS_INITIALISM_MAX_LEN = 5

/** A Latin letter beside a letter of another script or a symbol, in either order ("KABΛNI", "BL△CK"). */
private val OTHER_SCRIPT_STYLING = Regex("""^(?=.*\p{IsLatin})(?=.*(?:[\p{L}&&[^\p{IsLatin}]]|[\p{Sm}\p{So}]))""")

/** The capitals that make a token pronounceable, `Y` among them ("SHY", "LYNX"). */
private val VOWELS = "AEIOUYÄÖÜÅØÆŒÉÈÊÁÀÂÍÌÎÓÒÔÚÙÛÝ".toSet()

/**
 * A token is a shouted word — safe to title-case — when it has letters, no lowercase, no
 * digit or "." / "/" / "$" (which mark stylised names and dotted initialisms), and is not
 * a recognised acronym. Punctuation like apostrophes, parentheses, "!" or "," does not exempt
 * it, so possessives and bracketed words de-shout too ("MURPHY'S" -> "Murphy's").
 */
private fun String.isShoutedWord(): Boolean =
    any { it.isLetter() } &&
        none { it.isLowerCase() } &&
        none { it.isDigit() || it in STYLISED_CHARS } &&
        uppercase() !in ACRONYMS

/**
 * Uppercases the first letter, lowercases the rest, leaving every non-letter character in place.
 * The letter after an Irish `O'` prefix stays capital too ("O'NEILL" -> "O'Neill", #2914). Any other
 * apostrophe lowers what follows: "MURPHY'S" -> "Murphy's", and "D'NICE" -> "D'nice", since stored
 * `D'` names use both styles.
 */
private fun String.titleCaseKeepingPunctuation(): String {
    val letters = StringBuilder()
    var capitalizeNext = true
    return buildString {
        for (ch in this@titleCaseKeepingPunctuation) {
            when {
                ch in APOSTROPHES -> append(ch).also { if (letters.toString() == "O") capitalizeNext = true }
                !ch.isLetter() -> append(ch)
                capitalizeNext -> append(ch.uppercaseChar()).also { capitalizeNext = false }
                else -> append(ch.lowercaseChar())
            }
            if (ch.isLetter()) letters.append(ch.uppercaseChar())
        }
    }
}

private val APOSTROPHES = setOf('\'', '\u2019')

/** Characters that mark a token as a stylised name or dotted initialism, not a plain word ("$ONO$"). */
private val STYLISED_CHARS = setOf('.', '/', '$')

/**
 * Acronyms/initialisms kept in their capitals when they appear as a standalone word,
 * so "DJ KOZE" de-shouts to "DJ Koze" rather than "Dj Koze". Deliberately tight —
 * a broader set risks freezing genuine words in caps — and extended as new music
 * acronyms surface. Compared case-insensitively (see [isShoutedWord]).
 */
private val ACRONYMS: Set<String> =
    setOf(
        "DJ",
        "MC",
        "VJ",
        "UK",
        "US",
        "USA",
        "FM",
        "AM",
        "TV",
        "EP",
        "LP",
        "NYC",
        "LA",
        "EDM",
        "DIY",
        "RIP",
        "FX",
        // Act names that are themselves initialisms — kept in caps so they aren't flattened.
        "FKJ",
        "AZ",
        "DBG",
        "LSD",
        "SDP",
        "UFO",
        // A DJ handle that is the act's own initials; without an entry the two-token
        // "DJ JC" reads as a shouted word and de-shouts to "DJ Jc" (the standalone
        // short-initialism rule only covers a single-token name).
        "JC",
        // Promoters that are themselves initialisms: the tour agency "KKT" and the concert arm
        // of the Anschutz group, "AEG Presents".
        "KKT",
        "AEG",
        "FKP",
        // Act names that are initialisms and lose their capitals as a shouted word (#2082): `UVB`
        // (Berghain), `Joe BRT` (Club der Visionäre), `DJ TC` (Matrix).
        "UVB",
        "BRT",
        "TC",
        // `Potsa Lotsa XL` (Maschinenhaus).
        "XL",
        // Acts split alone from a mixed-case title, which the billing rule never sees (#3641): silent green's `HMOT`,
        // Schokoladen's `D'CO` and `LVFT`. Not a correction: Soulcat's dub DJ `DCO` is another act.
        "HMOT",
        "D'CO",
        "LVFT",
        // The songwriter and comedian FIL (Philip Tägert), billed `FIL - MIT NEUER SHOW`; no other act uses the token.
        "FIL",
        // Studio IIII's `JAXX TMS` (#4224).
        "TMS",
        // The Berlin chamber of commerce in a promoter credit, `IHK Berlin` (#5000).
        "IHK",
        // Hole 44's tour promoter `Root PGR GmbH` (#5399).
        "PGR",
        // The Door bills its DJ duo shouted, `LINEUP: ABF, NOVCØ`, and writes `ABF Brothers` elsewhere.
        "ABF",
        // The Zitadelle bills `ZZ TOP`, which the title took as `Zz Top` before MusicBrainz named the band (event 17732).
        "ZZ"
    )

/**
 * An apostrophe typed as a backtick or an acute accent, folded to `'`: `Dingo`s Dream`,
 * `pris´n break`, `Rock`n`Roll` (#2174). Only between two letters, so a lone accent or a leading
 * `´s` stays. `'` is the form every stored name used before this. The slug is unchanged, because
 * the slugger turns all three characters into `-`.
 */
fun String.foldTypedApostrophes(): String = replace(TYPED_APOSTROPHE, "'")

private val TYPED_APOSTROPHE = Regex("""(?<=\p{L})[`\u00B4](?=\p{L})""")
