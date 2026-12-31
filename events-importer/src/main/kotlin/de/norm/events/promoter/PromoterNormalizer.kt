package de.norm.events.promoter

import de.norm.events.common.deshoutWord
import de.norm.events.common.foldTypedApostrophes
import de.norm.events.common.isCapitals
import de.norm.events.common.isStyledInitialism
import de.norm.events.common.withoutInvisibleFormatChars
import de.norm.events.slug.SlugGenerator

// Promoter-name canonicalization. One promoter is written many ways ("LOFT", "Loft Concerts
// GmbH"), so slugging the raw name fragments it; [canonicalPromoterName] reduces variants to one
// form before slugging, conservatively and deterministically:
// 1. Drop double quotes ("„Aufgeigen.at“") and a leading anniversary ("30 Jahre"), then strip a
// trailing run of legal-form and descriptor words (GmbH, UG, "Concerts", "Konzerte", "Music",
// "Events", …) and the conjunction that joined them. Trailing only, so "Concert Concept" stays intact.
// 2. De-shout a name in capitals ("SIMPLY QUIZ" to "Simply Quiz") with the artist normalizer's
// [deshoutWord], so its acronym list applies ("TV NOIR" to "TV Noir"). A name with a lowercase
// letter keeps its capitals as written ("HC Hainich", "GreyZone").
// 3. Fold known typos and spacing variants via a curated map ("Trinty" to "Trinity", "Allrooms"
// to "All Rooms"), keyed punctuation- and space-insensitively. Exact matches only; fuzzy
// matching would merge distinct promoters.
//
// At least one word is always kept, and never a residue nobody would search for: "Records"
// keeps its word, "36 Concerts" does not collapse to "36", "HB Music", "MFP Concerts" and "B&C
// Productions" keep their descriptor and capitals (#1361, #2757). A legal form still comes off an initialism ("KKT GmbH"
// is "KKT"). Accepted: a leading descriptor is not stripped, so "Konzertbüro Schoneberg" does
// not merge with "Schoneberg Konzerte" without a map entry. Artists are not normalized this
// way; stripping words from band names is unsafe.

/**
 * The canonical form of a promoter [raw] name (file header); the trimmed input when
 * normalization would leave nothing.
 */
fun canonicalPromoterName(raw: String): String = strippedPromoterName(raw).let { NAME_CORRECTIONS[it.normalizedKey()] ?: it }

/** [raw] stripped and de-shouted, before [NAME_CORRECTIONS] applies. */
private fun strippedPromoterName(raw: String): String {
    // Drop a trailing parenthetical ("Mind Enterprises GmbH (wf)") first, so the strip can reach
    // the legal-form words it was shielding.
    val withoutAnnotation =
        raw
            .withoutInvisibleFormatChars()
            .trim()
            .withoutTrailingParenthetical()
            .replace(DOUBLE_QUOTE_REGEX, "")
            // After the quotes go, so a backtick a quote stood beside is folded in this pass, not the next.
            .foldTypedApostrophes()
            .trim()
            .replace(LEADING_ANNIVERSARY_REGEX, "")
            .ifBlank { raw.trim() }
    val tokens =
        withoutAnnotation
            .split(WHITESPACE_REGEX)
            .filter { it.isNotBlank() }
            .toMutableList()
    if (tokens.isEmpty()) return raw.trim()

    // Drop the trailing run of strippable tokens, but keep a usable name: "36 Concerts" must not
    // become "36", nor "HB Music" the bare "HB". A parenthetical the run uncovers comes off too, and
    // the strip runs again, so "Foo (wf) GmbH" folds with "Foo GmbH (wf)".
    do {
        while (tokens.size > 1 && tokens.last().isStrippableTrailingWord() && tokens.dropLast(1).isUsableNameWithout(tokens.last())) {
            tokens.removeAt(tokens.lastIndex)
        }
        val joined = tokens.joinToString(" ")
        val uncovered = joined.withoutTrailingParenthetical()
        val shortened = uncovered != joined
        if (shortened) {
            tokens.clear()
            tokens += uncovered.split(WHITESPACE_REGEX)
        }
    } while (shortened)

    // A one-word initialism keeps its capitals, symbols included ("D@W", "F*CD", #5126), as an artist's does.
    if (tokens.size == 1 && tokens.first().isStyledInitialism()) return tokens.first()
    // A name with a lowercase letter is not shouted, so its capitals are initialisms: "HC Hainich" (#6627).
    if (!tokens.joinToString(" ").isCapitals()) return tokens.joinToString(" ")
    // The initialism the guard kept a descriptor for keeps its capitals ("HB Music", not "Hb
    // Music").
    val keepFirst = tokens.first().isLoneInitialism() && tokens.drop(1).all { it.isStrippableTrailingWord() }
    return tokens
        .mapIndexed { index, token -> if (index == 0 && keepFirst) token else token.deshoutWord() }
        .joinToString(" ")
        .ifBlank { raw.trim() }
}

/**
 * The parts of a credit that joins promoters with a spaced "&" ("Crunch Tapes & Positive
 * Transmitter"); empty when it joins none. "B&C Productions" has no space, so it is one name, and
 * neither is a credit [NAME_CORRECTIONS] names whole ("Grey & von Bronikowski GbR", #4916).
 */
fun coBilledPromoterParts(raw: String): List<String> =
    raw
        .takeUnless { strippedPromoterName(it).normalizedKey() in NAME_CORRECTIONS }
        .orEmpty()
        .split(CO_BILLING_REGEX)
        .map(String::trim)
        .filter(String::isNotEmpty)
        .takeIf { it.size > 1 }
        .orEmpty()

/**
 * The promoters a [raw] credit names: first its [cooperationPromoterParts], then of each its
 * [coBilledPromoterParts] when at least one of them, as canonicalized and slugged on import, is a
 * stored promoter ([isKnownSlug]); else that part whole.
 * A spaced "&" alone proves nothing: "Kollektiv Kunst & Krawall" is one promoter (#4323). A spaced
 * "×" does: "Duct Tape × Anytime" is two collectives, stored or not (#4917).
 */
fun splitCoBilledPromoter(
    raw: String,
    isKnownSlug: (String) -> Boolean
): List<String> =
    cooperationPromoterParts(raw).flatMap { credit ->
        val parts = coBilledPromoterParts(credit)
        val collaboration = COLLABORATION_SIGN_REGEX.containsMatchIn(credit)
        parts.takeIf { it.isNotEmpty() && (collaboration || it.any { part -> isKnownSlug(SlugGenerator.slugify(canonicalPromoterName(part))) }) }
            ?: listOf(credit)
    }

/** A spaced "&" or "×" (U+00D7); never the letter "x", which is part of names. */
private val CO_BILLING_REGEX = Regex("""\s+[&×]\s+""")

/** The multiplication sign a collaboration is written with, spaced: "Duct Tape × Anytime". */
private val COLLABORATION_SIGN_REGEX = Regex("""\s×\s""")

/** Without a trailing parenthetical, unless it is all that names something ("& (GSA)" keeps it). */
private fun String.withoutTrailingParenthetical(): String = replace(TRAILING_PAREN_REGEX, "").trim().takeIf { rest -> rest.any(Char::isLetterOrDigit) } ?: this

/**
 * Whether these tokens still name something once [stripped] comes off: a letter-bearing word,
 * and not a lone initialism left by a descriptor. A legal form leaves the initialism alone.
 */
private fun List<String>.isUsableNameWithout(stripped: String): Boolean =
    any { word -> word.any(Char::isLetter) } && !(size == 1 && first().isLoneInitialism() && stripped.normalizedKey() !in LEGAL_FORMS)

/**
 * Up to three capitals, optionally joined by "&", and nothing else: "HB", "MFP", "B&C" — an
 * initialism a descriptor belongs to (#2757).
 */
private fun String.isLoneInitialism(): Boolean {
    val parts = split('&')
    return parts.all { it.isNotEmpty() && it.all(Char::isLetter) } &&
        parts.sumOf { it.length } <= LONE_INITIALISM_MAX_LEN &&
        none(Char::isLowerCase)
}

private const val LONE_INITIALISM_MAX_LEN = 3

/**
 * Whether [raw] is not a promoter but something a source dropped into the promoter slot, three
 * shapes seen on staging (#1318): a name consisting entirely of [STRIP_WORDS] or punctuation
 * ("Event.", "Konzerts GmbH"); a lone token of one or two letters ("Ar", "Qu"); a name on
 * [NON_PROMOTER_NAMES]. A credit that slugs to nothing, such as the Cyrillic signs "Ьъ", has no
 * row to link to either (#4611). Runs before [canonicalPromoterName], which always keeps one word,
 * and reads the raw credit, so "MFP Concerts" is judged whole (#1361).
 */
fun isNonPromoterName(raw: String): Boolean {
    val tokens =
        raw
            .trim()
            .replace(TRAILING_PAREN_REGEX, "")
            .split(WHITESPACE_REGEX)
            .filter { it.isNotBlank() }
    // Keyed on the name without its presenter verb, so "… präsentieren:" still matches.
    val named = tokens.dropLastWhile { it.isStrippableTrailingWord() }.ifEmpty { tokens }
    return tokens.isEmpty() ||
        tokens.all { it.isStrippableTrailingWord() } ||
        tokens.singleOrNull()?.isTinyToken() == true ||
        named.joinToString(" ").normalizedKey() in NON_PROMOTER_NAMES ||
        SlugGenerator.slugify(canonicalPromoterName(raw)).isBlank()
}

/** One or two letters and nothing else: a fragment, not a name ("Ar", "Qu"). */
private fun String.isTinyToken(): Boolean = length <= 2 && all(Char::isLetter)

private fun String.normalizedKey(): String = lowercase().replace(NON_WORD_REGEX, "")

/** A token is strippable if, stripped of punctuation, it is empty (a connector like "&") or a known word. */
private fun String.isStrippableTrailingWord(): Boolean {
    val key = normalizedKey()
    return key.isEmpty() || key in STRIP_WORDS
}

private val WHITESPACE_REGEX = Regex("""\s+""")

/** A trailing parenthetical annotation (" (wf)", " (GSA)") appended to a promoter name. */
private val TRAILING_PAREN_REGEX = Regex("""\s*\([^)]*\)\s*$""")

/** Straight and typographic double quotes, which a credit wraps a brand in and no promoter keeps in its name. */
private val DOUBLE_QUOTE_REGEX = Regex("[\"„“”«»]")

/**
 * A leading anniversary, `30 Jahre COSMIC WALKERS` or `10 Years of …`: the promoter is the name after it (#5230). A number
 * that is part of the name has no `Jahre` or `Years` after it, so `36 Concerts` and `11FREUNDE` stay.
 */
private val LEADING_ANNIVERSARY_REGEX = Regex("""^\d+\.?\s+(?:jahre|years(?:\s+of)?)\s+(?=\S)""", RegexOption.IGNORE_CASE)

/**
 * Everything but a letter of any script, the accent on it and a digit. A key that dropped Cyrillic letters would read
 * `Агентство` as an empty connector and strip it (#4611).
 */
private val NON_WORD_REGEX = Regex("""[^\p{L}\p{M}\p{N}]""")

/**
 * Trailing words removed during canonicalization: German/English legal forms plus generic
 * descriptors. Kept tight to limit accidental merges.
 */
private val LEGAL_FORMS: Set<String> =
    setOf(
        "gmbh",
        "ggmbh",
        "mbh",
        "ug",
        // The non-profit UG.
        "gug",
        "gbr",
        "kg",
        "ohg",
        "ag",
        "ev",
        "ou",
        "oü",
        "ltd",
        "llc",
        "inc",
        "co",
        // "e.K.", the registered sole trader; the lookup drops the dots.
        "ek"
    )

private val STRIP_WORDS: Set<String> =
    LEGAL_FORMS +
        setOf(
            // Generic promoter descriptors
            "concert",
            "concerts",
            "konzert",
            "konzerte",
            "music",
            "musik",
            "events",
            "event",
            "booking",
            "agency",
            "agentur",
            "promotion",
            "promotions",
            "entertainment",
            "live",
            "records",
            "production",
            "productions",
            // Longer German forms that split one promoter into two rows on staging (#328). "Radio France
            // International" is why "international" is not here.
            "veranstaltungs",
            "veranstaltungsservice",
            "veranstaltungsbetriebs",
            "veranstaltungsgmbh",
            "konzertproduktionen",
            "kulturproduktionen",
            "konzertagentur",
            "konzertdirektion",
            "einzelunternehmer",
            // The conjunction a stripped pair leaves dangling: "Künstler und Veranstaltungs GmbH" (#2331).
            "und",
            "and",
            // Presenter verbs a promoter appends to its own name ("porcupine records & little league shows
            // prsnt:"); the colon is stripped before lookup. The English "presents" is absent: "AEG
            // Presents" is the company's name, and stripping it would leave "Aeg".
            "prsnt",
            "prsnts",
            "presenting",
            "präsentiert",
            "präsentieren"
        )

/**
 * Credits in the promoter slot that name no promoter (#1318): a bar night, a series label, a
 * show title, a curator's role, a sponsor's URL. Keyed like [NAME_CORRECTIONS]. A three-letter
 * fragment goes here by name, since length cannot separate it from "KKT", and only once the
 * whole credit was read: "Mfp" was "MFP Concerts" with its descriptor stripped (#1361).
 */
private val NON_PROMOTER_NAMES: Set<String> =
    setOf(
        "bum",
        "mup",
        "niemals",
        "nova",
        "slam",
        "kneipenabend",
        "sundaymatinee",
        "tagderklubkultur",
        "teamfeelfreeenergy",
        "kuratorinanikameier",
        "dasforgottenfemalecomposers",
        "thehilariousdeepamazingcomedy",
        "thehilariousdeepamazingberlincomedy",
        "peteredelwwwstummfilmkonzertede",
        // Columbia Theater credits the magazine as the presenter; it is a media partner (#2653).
        "metalde",
        // Party and show names, a performer and a comedy night in the promoter slot (/artist-cleanup).
        "dirtydancingparty",
        "fandomnight",
        "pianomanthomasbötig",
        "adultsonlycomedybyannaberos",
        "processpartyeffettonotte",
        // The second batch: two parties crediting themselves, an improv troupe that hosts its own night, the two hosts of
        // a bingo night and two people on a short-film night (/artist-cleanup).
        "atrpartyberlin",
        "girlstown",
        "girlstownparty",
        "thdimprotwinkieshohosdingdongs",
        "ingeborggiselasommer",
        "mariabotelhohugosousa"
    )

/**
 * Known corrections, keyed on the [String.normalizedKey] of the canonicalized name, so one entry
 * folds "All Rooms" / "Allrooms" / "ALLROOMS". Only unambiguously the same promoter: a wrong
 * entry silently merges two. Because the correction runs after stripping, an entry can pin a
 * fuller form: "LOFT", "Loft Concerts" and "Loft Concerts GmbH" reduce to "Loft", and the
 * "loft" entry restores "Loft Concerts".
 */
private val NAME_CORRECTIONS: Map<String, String> =
    mapOf(
        // "Music" is stripped, so "Trinity Music" and "Trinity" both reduce here; restores the trading
        // name (#1139).
        "trinity" to "Trinity Music",
        "trinty" to "Trinity Music",
        // Huxleys' taxonomy slug drops the first word of "Konzertbüro Schoneberg".
        "schoneberg" to "Konzertbüro Schoneberg",
        "konzertbüroschoneberg" to "Konzertbüro Schoneberg",
        "konzertbüroschonberg" to "Konzertbüro Schoneberg",
        "radioactve" to "Radioactive",
        "allrooms" to "All Rooms",
        // Insel credits the agency once as "All Roooms" (/artist-cleanup).
        "allroooms" to "All Rooms",
        "loft" to "Loft Concerts",
        // The strip leaves the bare "Reset" of "Reset Production e.K." (#3996).
        "reset" to "Reset Production",
        // Admiralspalast credits "Artist Production GmbH", and the strip leaves "Artist" (#7819).
        "artist" to "Artist Production",
        // The orchestras' company: the trailing "Berlin" shields its legal form from the strip (#3996).
        "rundfunkorchesterundchöreggmbhberlin" to "Rundfunk-Orchester und -Chöre",
        // Heimathafen names the choir before the company: "vom Rundfunkchor Berlin, Rundfunk Orchester und der Chöre gGmbH Berlin".
        "rundfunkchorberlinrundfunkorchesterundderchöreggmbhberlin" to "Rundfunk-Orchester und -Chöre",
        // "Live" is a strip word, so Heimathafen's reading series "Literatur LIVE" would store as "Literatur".
        "literatur" to "Literatur LIVE",
        // The initialism guard keeps "NXP Veranstaltungsbetriebs" whole; a mixed-case credit strips to "Nxp" (#3996).
        "nxp" to "NXP Veranstaltungsbetriebs",
        // What the strip leaves of a company credit, restored to the promoter's name (/artist-cleanup): "MB – Konzerte
        // GmbH", "Berlin Konzerte presents:", "Capital Music". "Capital" is not "Capitale".
        "mb" to "MB Konzerte",
        "berlin" to "New Berlin Konzerte",
        "capital" to "Capital Music",
        "bossa" to "Bossa FM",
        "comoestawallyproduccionesymanagementsl" to "Como Esta Wally",
        "so36" to "SO36",
        // Gretchen credits "Afro Haus & Purple Events"; the split leaves "Purple Events", and the strip "Purple".
        "purple" to "Purple Events",
        // Kantine am Berghain prints "Eine Veranstaltung von Beyond Booking", and the strip leaves "Beyond" (#4516).
        "beyond" to "Beyond Booking",
        // Admiralspalast credits "Soul Events", and the strip leaves "Soul" (#4757).
        "soul" to "Soul Events",
        // "FluxFM" (Columbia Theater, Frannz), "fluxfm" (Heimathafen) and "Flux FM" (Zitadelle, which
        // de-shouts to "Flux Fm") share this key.
        "fluxfm" to "FluxFM",
        // Frannz Club prints the station by its domain, "BYTE.FM"; it shares the key of "ByteFM" (#5701).
        "bytefm" to "ByteFM",
        // Frannz Club writes the station "StarFm", Columbia Theater "Star FM", its own spelling (#5670).
        "starfm" to "Star FM",
        // Admiralspalast credits the company's German arm; it is the reviewed "AEG Presents" (#5995).
        "aegpresentsgermany" to "AEG Presents",
        // Frannz Club writes the promoter "Thepick" on one night and "The Pick" on another (#6247).
        "thepick" to "The Pick",
        // Privatclub credits "Nowandever" in one word; it is the reviewed "Now And Ever" (/artist-cleanup).
        "nowandever" to "Now And Ever",
        // Bürgerhaus Neuenhagen credits the family-musical producer by its trading name, "Why Not - Events und
        // Kommunikation UG"; Admiralspalast as "Why Not" (#6521).
        "whynoteventsundkommunikation" to "Why Not",
        // Kulturhaus Peter Edel's cards credit the reviewed "Kinderphilharmonie" as "Kinderphilharmonie Berlin".
        "kinderphilharmonieberlin" to "Kinderphilharmonie",
        // The station spells itself in one lowercase word; one venue writes "Radio Eins".
        "radioeins" to "radioeins",
        // "tipBerlin", "tip Berlin" and Zitadelle's bare "Tip" are the city magazine; no other promoter
        // is called "Tip" (#304).
        "tipberlin" to "tipBerlin",
        "tip" to "tipBerlin",
        // Abbreviated and full trading name. The acronym list keeps "KKT" in capitals; the first entry
        // catches a "Kkt" stored before it did (#304).
        "kkt" to "KKT",
        "kktgmbhkikiskleinertourneeservice" to "KKT",
        // SO36 shouts the whole name, "HFMN CREW", so the de-shouter would lower the initialism too (#6664).
        "hfmncrew" to "HFMN Crew",
        "ldoworld" to "LDO World",
        // Pairs that split one promoter on staging (#328), the rest after the strip; each pins the
        // promoter's own spelling.
        "allroom" to "All Rooms",
        "atok" to "ATOK Berlin",
        "atokberlin" to "ATOK Berlin",
        "audiolithinternational" to "Audiolith",
        "streetlife" to "Streetlife International",
        // Listen Collective's booking name, written as one word, so the "agency" strip never reaches it (#3670).
        "listenagency" to "Listen",
        "fkpscorpio" to "FKP Scorpio",
        "greyzone" to "Greyzone Concerts",
        // Columbiahalle credits the GbR behind Greyzone in a long and a short form (#4916).
        "greyzoneconcertspromotiongreyvonbronikowski" to "Greyzone Concerts",
        "greyvonbronikowski" to "Greyzone Concerts",
        // Admiralspalast credits the GbR behind Kiezpoeten, named after its partners (/artist-cleanup).
        "kiezpoetenhabertbaderiskrautvölk" to "Kiezpoeten",
        // One car dealer, whose spaced "&" would otherwise split it in two (#5000).
        "rillerschnauck" to "Riller & Schnauck",
        // The person is not the company: "Konzertdirektion" is stripped above and restored here.
        "karstenjahnke" to "Karsten Jahnke Konzertdirektion",
        "känguruh" to "Känguruh Production",
        "kaenguruh" to "Känguruh Production",
        "messedupmagazine" to "Messed!Up Magazine",
        // Bi Nuu credits both magazines short: the German spelling, and Frontstage without "Magazine" (#5229).
        "messedupmagazin" to "Messed!Up Magazine",
        "frontstage" to "Frontstage Magazine",
        "musikblog" to "MusikBlog",
        "musikblogde" to "MusikBlog",
        "prkdreamhaus" to "PRK DreamHaus",
        "prkdreamhouse" to "PRK DreamHaus",
        "rausgeganger" to "Rausgegangen",
        "punkfilmfestivalberlin" to "punkfilmfest berlin",
        // Schokoladen misspells the festival once and shortens the collective's name once (#4733).
        "punkfimfest" to "punkfilmfest berlin",
        "psychberg" to "psychberg affairs",
        // Schokoladen also drops the city from the festival's name once (/artist-cleanup).
        "punkfilmfest" to "punkfilmfest berlin",
        // Berghain credits the festival as both "CTM" and "CTM Festival"; the de-shouter lowers the
        // latter to "Ctm Festival" (#2176).
        "ctm" to "CTM Festival",
        "ctmfestival" to "CTM Festival",
        // The spelling each promoter uses on its own site (#328, docs/promoters/REVIEWED.tsv), with a
        // stripped descriptor restored where it is part of the brand.
        "11freunde" to "11FREUNDE",
        "aokdiegesundheitskasse" to "AOK",
        "atocsoundlab" to "ATOC Soundlab",
        "aufdiegutetour" to "Auf die gute Tour",
        "aufnahmewiedergabe" to "aufnahme + wiedergabe",
        "berlinkonzerte" to "New Berlin Konzerte",
        "newberlin" to "New Berlin Konzerte",
        "bliss" to "Bliss Music",
        "boese" to "Boese Live",
        "bricks" to "BRICKS",
        "chnsw" to "CHNSW!",
        "diffus" to "DIFFUS",
        "dlf" to "Deutschlandfunk",
        "doomstar" to "Doomstar Bookings",
        "doomstarbookings" to "Doomstar Bookings",
        "gotobeat" to "Gotobeat",
        "headline" to "Headline Concerts",
        "ibb" to "IBB Booking",
        "kingstar" to "Kingstar Music",
        "kinkyhub" to "KinkyHub Berlin",
        // Festsaal Kreuzberg dots the acronym, Lido does not (#5538).
        "jawfamily" to "Jaw Family",
        "kulturalarm" to "kulturALARM",
        "kulturnews" to "kulturnews",
        "landstreicher" to "Landstreicher Konzerte",
        "larsberndt" to "Lars Berndt Events",
        "mawi" to "MAWI Concert",
        "mbkonzerte" to "MB Konzerte",
        "mct" to "MCT Agentur",
        "oxfancine" to "Ox-Fanzine",
        "powerline" to "Powerline Agency",
        "radiobob" to "RADIO BOB!",
        "radiofranceinternational" to "Radio France Internationale",
        "rockitsessions" to "Rockitsessions",
        "rudelsingendasoriginalausmünster" to "Rudelsingen",
        "schubert" to "Schubert Music",
        "semmel" to "Semmel Concerts",
        "stiftungwissensart" to "Stiftung Wissensart",
        "touringtunesspzoo" to "TouringTunes",
        "unreleased" to "Unreleased Berlin",
        "unreleasedberlin" to "Unreleased Berlin",
        "zart" to "Z|ART Agency",
        // Huxleys credits "JB Freie Musik presents": the strip took the descriptor and the de-shout read
        // the initials as a word, so the row was "Jb Freie" (#307).
        "jbfreie" to "JB Freie Musik",
        "jmaudio" to "JM Audio Entertainment",
        // Lido credits "Atoc Live"; the company is ATOC Soundlab (#1343).
        "atoc" to "ATOC Soundlab",
        "atoclive" to "ATOC Soundlab",
        // Credits whose descriptor the strip took and #1318 read as fragments (#1361); the initialisms
        // keep their descriptor now, and these restore rows stored before.
        "act" to "ACT Agency",
        "actagency" to "ACT Agency",
        "channel" to "Channel Music",
        "itd" to "ITD Events",
        "mfp" to "MFP Concerts",
        "spirit" to "Spirit Events",
        "leasingrent" to "LEASING&RENT OÜ",
        // Max-Schmeling-Halle credits "Join Live Events"; both descriptors go, and "Join" reads as a verb (#3577).
        "join" to "Join Live Events",
        // Badehaus credits the series "MEHR ALS MUSIK"; the strip took "Musik" and left "Mehr Als".
        "mehrals" to "Mehr Als Musik",
        // Admiralspalast credits "„Aufgeigen.at“ Künstler und Veranstaltungs GmbH"; the brand is the
        // domain (#2331).
        "aufgeigenatkünstler" to "Aufgeigen.at",
        // Admiralspalast typos, and the two Heesen companies whose concert brand is "Heesen Konzerte"
        // (#2653). "Konzerte" is stripped, so it is restored here.
        "concetbürozahlmann" to "Concertbüro Zahlmann",
        "heesen" to "Heesen Konzerte",
        "heesenmedia" to "Heesen Konzerte",
        "sonicbomm" to "Sonic Boom",
        // Domain credits: SO36's presenter calls itself by its domain, Peter Edel's names the DJ duo's site, and SO36
        // credits LCC Productions, New Berlin Konzerte and AL.Berlin by their sites.
        "berlinmusikerde" to "Berlinmusiker.de",
        "wwwlccproductionscom" to "LCC Productions",
        "lccproductionscom" to "LCC Productions",
        "wwwberlinkonzertede" to "New Berlin Konzerte",
        "berlinkonzertede" to "New Berlin Konzerte",
        "wwwdundjberlin" to "Dan & Jensai",
        "dundjberlin" to "Dan & Jensai",
        "httpswwwalberlincom" to "AL.Berlin",
        "wwwalberlincom" to "AL.Berlin",
        "alberlincom" to "AL.Berlin",
        // Spacing twins /artist-cleanup found: each venue writes the name its own way.
        "d2mberlin" to "d2m berlin",
        "crunchtapes" to "Crunch Tapes",
        "tingeltangel" to "TingelTangel",
        // Tempodrom credits the company; its brand is the first two words.
        "concertconceptveranstaltungsgmbhberlin" to "Concert Concept",
        "concertconceptveranstaltungsberlin" to "Concert Concept",
        // Urban Spree swaps the words, and the strip leaves "Concept" of "Concept Concert" (#5215).
        "concept" to "Concert Concept",
        // Cosmic Comedy credits the agency with its initials after a dash.
        "entertaintheworldetw" to "Entertain the World",
        "entertaintheworldetwmanagement" to "Entertain the World",
        // Admiralspalast credits "tRÄNENpALAST management GmbH", the company Tempodrom credits as "Tränenpalast" (#4587).
        // The key keeps the umlaut: the lookup drops punctuation, not "ä".
        "tränenpalastmanagement" to "Tränenpalast",
        // Waldbühne credits the opera house with the foundation that runs it (#5673).
        "staatsoperunterdenlindenstiftungoperinberlin" to "Staatsoper Unter den Linden",
        // Festsaal's presenter drops one "Label" from the battle-rap league's name.
        "dontletthelabelyou" to "Don't Let The Label Label You!",
        // Beate Uwe joins the collective to its EQUAL series; the crew is the promoter.
        "44hertzequal" to "44 Hertz",
        // Admiralspalast credits the organiser's person before the company; the company's own site is eventblu.de.
        "ülkücanözeventblu" to "Eventblu"
    )
