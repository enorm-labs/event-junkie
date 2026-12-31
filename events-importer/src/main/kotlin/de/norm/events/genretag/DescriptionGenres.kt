package de.norm.events.genretag

import de.norm.events.common.stripMarkup

/**
 * The canonical genres an event's [description] names, in order of first mention, at most [limit] (ADR-047).
 *
 * Only the [GENRE_SYNONYMS] vocabulary counts, one word or two adjacent words at a time, so prose never mints a tag.
 * A sentence loses everything from a support or guest marker on, so "support for a metal band" tags nothing.
 * A key that is also an everyday word ([AMBIGUOUS_IN_PROSE]) is skipped, and so is a quoted title: "Whiskey Tango Foxtrot" is an album, not Tango.
 * A key that is also a plain adjective ([GENRE_ONLY_IN_MUSIC_CONTEXT]) counts only beside a genre or a music word (#5089).
 * An act whose name holds a genre word ([ACT_WITH_GENRE_WORD]) is masked, because a hits list bills nobody.
 * A `Sounds like:` line lists bands, so only its items made of genre words count: `70s Disco` does, `Panic! At The Disco` does not (#4359).
 */
fun descriptionGenres(
    description: String?,
    limit: Int = MAX_DESCRIPTION_GENRES
): List<String> {
    if (description.isNullOrBlank()) return emptyList()
    return preNormalize(stripMarkup(description).replace(QUOTED_TITLE, " ").replace(ACT_WITH_GENRE_WORD, " "))
        .lines()
        .flatMap { line -> REFERENCE_LABEL.find(line)?.let { referenceListGenres(line.substring(it.range.last + 1)) } ?: proseGenres(line) }
        .distinct()
        .take(limit)
}

/**
 * The decades a title or subtitle bills as a party: `80er/90er Party`, `Die 80er Party`, `90s-Party` (ADR-058).
 * A bare decade is prose ("since the 80s") and gives nothing, so the word `Party` must follow it.
 */
fun titleDecadeGenres(vararg texts: String?): List<String> =
    texts
        .filterNotNull()
        .flatMap { text -> DECADE_PARTY.findAll(text).toList() }
        .flatMap { match -> DECADE_TOKEN.findAll(match.groupValues[1]).map { GENRE_SYNONYMS[lookupKey(it.value)] } }
        .filterNotNull()
        .distinct()

/**
 * The genres a title or subtitle names in a hyphenated format word: `Jazz-Nacht`, `Bachata-Nacht`, `Nackt-Schlager-Ball`.
 * Only such a compound counts, so a title's other words still mint nothing. A key prose uses in another sense gives none: `House-Party`.
 * Before a [MUSIC_NOUNS] segment it does: `House-Tracks`.
 */
fun titleCompoundGenres(vararg texts: String?): List<String> =
    texts
        .filterNotNull()
        .flatMap { text -> text.split(WORD_BREAK) }
        .mapNotNull { word -> formatCompound(word)?.let { vocabularyGenre(it.first) } }
        .distinct()

private fun proseGenres(line: String): List<String> =
    line
        .split(SENTENCE_BREAK)
        .map { sentence -> SUPPORT_CLAUSE.find(sentence)?.let { sentence.take(it.range.first) } ?: sentence }
        .flatMap { sentence -> sentenceGenres(sentence) }

/** The genres of the list items that are only genre words, decades and descriptors; an item with any other word is a band. */
private fun referenceListGenres(list: String): List<String> =
    list
        .split(LIST_ITEM_BREAK)
        .filter { item ->
            item
                .split(WORD_BREAK)
                .map(::lookupKey)
                .filter { it.isNotEmpty() }
                .all { it in GENRE_SYNONYMS || it in LIST_DESCRIPTORS || DECADE.matches(it) }
        }.flatMap { sentenceGenres(it, genreList = true) }

/**
 * Two adjacent words first, so "hip hop" is one genre and "punk rock" is not also Rock. A comma ends the pair: "Indie, Punk und Pop" is three.
 * A pair with a function word is never a genre: "Reise in die Tausend" is not Indie.
 * Every item of a [genreList] is genre words, so a contextual key there needs no music word beside it.
 */
private fun sentenceGenres(
    sentence: String,
    genreList: Boolean = false
): List<String> {
    val keyed =
        sentence.split(',').flatMapIndexed { clause, part ->
            part
                .split(WORD_BREAK)
                .flatMap(::wordKeys)
                .filter { it.isNotEmpty() }
                .map { clause to it }
        }
    val words = keyed.map { it.second }

    /**
     * A decade key counts only when the next word of its clause is a genre: `2000er Pop`, `y2k pop`, `90s Hip Hop`.
     * Anywhere else it is prose: "since the 80s", "in the 90s she moved".
     */
    fun decadeBeforeGenre(index: Int): String? {
        val (clause, key) = keyed[index]
        if (!DECADE.matches(key) && key != "y2k") return null
        val next = keyed.getOrNull(index + 1)?.takeIf { it.first == clause } ?: return null
        return GENRE_SYNONYMS[key]?.takeIf { vocabularyGenre(next.second) != null }
    }

    val genres = mutableListOf<String>()
    var i = 0
    while (i < words.size) {
        val pair =
            words
                .getOrNull(i + 1)
                ?.takeIf { keyed[i].first == keyed[i + 1].first }
                ?.takeUnless { words[i] in PAIR_FUNCTION_WORDS || it in PAIR_FUNCTION_WORDS }
                ?.let { vocabularyGenre(words[i] + it) }
        if (pair != null) {
            genres += pair
            i += 2
        } else {
            (
                vocabularyGenre(words[i])
                    ?.takeIf { genreList || words[i] !in GENRE_ONLY_IN_MUSIC_CONTEXT || inMusicContext(words, i) }
                    ?: decadeBeforeGenre(i)
            )?.let { genres += it }
            i++
        }
    }
    return genres
}

/**
 * The lookup keys of one word. A hyphenated compound of a contextual key gives that key and the rest: `Industrial-Techno`, `Industrial-Pioniere`.
 * The first key keeps its hyphen, which marks it as music. A [formatCompound] gives its genre key and the rest: `K-POP-Party`.
 * Any other word gives its [styleKey], or the [styleKey] of its last hyphenated part: `Haie-Hyperpop` is Hyperpop (event 14991).
 * A genre in the first part is not read, so `Rock-Legende` and `Pop-Up` give nothing. Neither does a contextual last part (`post-industrial`),
 * a [DANCE_NIGHT_NOUNS] one (`Kinder-Disco`) or a [NOT_A_GENRE_COMPOUND] (`cross-country`).
 */
private fun wordKeys(word: String): List<String> {
    CONTEXTUAL_COMPOUND.matchEntire(word)?.let { return listOf(it.groupValues[1].lowercase() + "-", lookupKey(it.groupValues[2])) }
    formatCompound(word)?.let { return it.toList() }
    val key = lookupKey(word)
    val lastPart = word.substringAfterLast('-', missingDelimiterValue = "")
    val tailKey =
        lastPart
            .takeIf { it.isNotEmpty() && key !in NOT_A_GENRE_COMPOUND }
            ?.let { styleKey(lookupKey(it)) }
            ?.takeUnless { it in GENRE_ONLY_IN_MUSIC_CONTEXT || it in DANCE_NIGHT_NOUNS }
    return listOf(styleKey(key) ?: tailKey ?: key)
}

/**
 * [key] when the vocabulary knows it, or [key] without a [STYLE_SUFFIX] when the vocabulary knows the rest:
 * `Indiesound` is Indie, `krautrockartige` is Krautrock (event 14992). `null` otherwise.
 */
private fun styleKey(key: String): String? =
    when {
        key in GENRE_SYNONYMS -> key
        else -> STYLE_SUFFIX.find(key)?.let { key.substring(0, it.range.first) }?.takeIf { it in GENRE_SYNONYMS }
    }

/** Genre keys German also uses for a dance night, so a compound ending in one names the night: `Kinder-Disco`, `Kitschmas-Disco`. */
private val DANCE_NIGHT_NOUNS = setOf("disco")

/** Hyphenated words whose last part is a genre key and that name no genre: "tales of cross-country greyhound trips". */
private val NOT_A_GENRE_COMPOUND = setOf("crosscountry")

/** The endings that make a genre word describe a sound: `Indiesound`, `krautrockartig`, `krautrockartige`. */
private val STYLE_SUFFIX = Regex("""(?:sound|artig(?:e|en|er|es)?)$""")

/**
 * The genre key and the rest of a hyphenated word whose genre segments precede a [FORMAT_NOUNS] segment:
 * `K-POP-Party` is `kpop` and `party`, `Techno-Produzenten-Duo` is `techno` and `produzentenduo`. The longest key among the segments
 * before the noun wins, so `K-POP` is K-Pop and not Pop. A word the vocabulary knows whole is no compound.
 * A [MUSIC_NOUNS] segment keeps a hyphen on the key, which marks it as music: `House-Mix` is `house-` and `mix` (event 22489).
 */
private fun formatCompound(word: String): Pair<String, String>? {
    if ('-' !in word || lookupKey(word) in GENRE_SYNONYMS) return null
    val parts = word.split('-')
    val noun = parts.indexOfFirst { lookupKey(it) in FORMAT_NOUNS || lookupKey(it) in MUSIC_NOUNS }
    if (noun <= 0) return null
    val genreParts = parts.subList(0, noun)
    val key =
        (genreParts.size downTo 1).firstNotNullOfOrNull { size ->
            genreParts.windowed(size).map { lookupKey(it.joinToString("")) }.firstOrNull { it in GENRE_SYNONYMS }
        } ?: return null
    val mark = if (lookupKey(parts[noun]) in MUSIC_NOUNS) "-" else ""
    return key + mark to lookupKey(parts.drop(noun).joinToString(""))
}

/** The nouns that make a hyphenated word a format of the genre before them: `Jazz-Nacht`, `Rock-Band`, `Techno-Produzenten-Duo`. */
private val FORMAT_NOUNS = setOf("party", "partys", "nacht", "night", "ball", "duo", "band", "produzent", "produzenten", "produzentin")

/** The nouns that are music themselves, so the word before them is a genre also where prose uses it in another sense. */
private val MUSIC_NOUNS = setOf("mix", "track", "tracks", "klassiker", "hymne", "hymnen")

/**
 * A genre key or a music word is one of the two words on either side of [index], an `and` not counted.
 * Two, so a list item the vocabulary lacks does not hide its neighbour: "Post-Punk, Batcave, Industrial".
 */
private fun inMusicContext(
    words: List<String>,
    index: Int
): Boolean {
    val before = words.subList(0, index).filter { it !in LIST_CONNECTIVES }.takeLast(CONTEXT_WINDOW)
    val after = words.subList(index + 1, words.size).filter { it !in LIST_CONNECTIVES }.take(CONTEXT_WINDOW)
    return (before + after + after.zipWithNext { a, b -> a + b }).any { it in GENRE_SYNONYMS || it in MUSIC_CONTEXT_WORDS }
}

/** How many words on each side of a contextual key [inMusicContext] reads. */
private const val CONTEXT_WINDOW = 2

private fun vocabularyGenre(key: String): String? =
    when {
        key.endsWith("-") -> GENRE_SYNONYMS[key.dropLast(1)]
        key in AMBIGUOUS_IN_PROSE -> null
        else -> GENRE_SYNONYMS[key]
    }

/** Vocabulary keys that prose also uses as a plain word: "the Steel City's industrial ghosts", "the dancers' fast footwork". */
private val GENRE_ONLY_IN_MUSIC_CONTEXT = setOf("industrial", "footwork")

/** A hyphenated compound that starts with a [GENRE_ONLY_IN_MUSIC_CONTEXT] key. */
private val CONTEXTUAL_COMPOUND = Regex("""(${GENRE_ONLY_IN_MUSIC_CONTEXT.joinToString("|")})-(\p{L}.*)""", RegexOption.IGNORE_CASE)

/** Words that put a contextual key in music: a music noun ("industrial sound"), or a genre the vocabulary lacks ("Noise, Industrial, Drone"). */
private val MUSIC_CONTEXT_WORDS =
    setOf(
        "music",
        "musik",
        "sound",
        "sounds",
        "band",
        "bands",
        "act",
        "acts",
        "project",
        "projekt",
        "scene",
        "szene",
        "beats",
        "grooves",
        "textures",
        "electronics",
        "elektronik",
        "touches",
        "influences",
        "elements",
        "subculture",
        "subcultures",
        "noise",
        "drone",
        "electro",
        "grime"
    )

/** Words that join the items of a genre list. */
private val LIST_CONNECTIVES = setOf("and", "und", "&")

/** Words that join into a key only by accident: `in` + `die` is `indie`, `go` + `a` is `goa`. */
private val PAIR_FUNCTION_WORDS = setOf("in", "die", "go", "a")

/** How many genres one description may give an event. */
private const val MAX_DESCRIPTION_GENRES = 3

/** A line that opens with a list of bands the night sounds like: `Sounds like:`, `We love:`, `Für Fans von`. */
private val REFERENCE_LABEL =
    Regex("""^\s*(?:sounds?\s+like|we\s+love|f(?:ü|ue)r\s+fans\s+von|(?:for\s+)?fans\s+of|riyl|klingt\s+(?:wie|nach))\b\s*:?""", RegexOption.IGNORE_CASE)

/** What separates a reference list's items: `•`, `/`, `+`, `,`, `|`, `!`. An item never spans a sentence end. */
private val LIST_ITEM_BREAK = Regex("""\s*[•/+,|.!?;]\s*""")

/** Words a genre item of a reference list may carry beside its genre: `80s Party`, `Pop Hits`. */
private val LIST_DESCRIPTORS = setOf("party", "hits", "classics", "klassiker", "and", "und", "&")

/** A decade, `70s`, `80er` or `2000s`. */
private val DECADE = Regex("""\d0(?:s|er)|\d{3}0(?:s|er)""")

/** A decade with its suffix, `80er`, `90s`, `80's`, `2000er`; a bare year is not one. */
private const val DECADE_PATTERN = """(?<![\p{L}\d])(?:\d0|\d{3}0)(?:er|s|['’]s)(?![\p{L}\d])"""

private val DECADE_TOKEN = Regex(DECADE_PATTERN, RegexOption.IGNORE_CASE)

/** One or more decades joined by `/`, `&`, `,`, `und` or `and`, then `Party`. */
private val DECADE_PARTY =
    Regex(
        """((?:$DECADE_PATTERN\s*(?:/|&|,|\bund\b|\band\b)\s*)*$DECADE_PATTERN)[\s-]*part(?:y|ys|ies)\b""",
        RegexOption.IGNORE_CASE
    )

private val SENTENCE_BREAK = Regex("""[.!?;\n]+""")

/** Splits on whitespace and on punctuation that is not part of a key; `&`, `-` and `'` stay, so `R&B`, `Hip-Hop` and `Drum'n'Bass` stay one word. */
private val WORD_BREAK = Regex("""[\s,:()\[\]"„“”/|]+""")

/** A short quoted span, mostly an album, song or tour title; the closing mark may differ from the opening one ("…”). */
private val QUOTED_TITLE = Regex("""["„“‘«»][^"„“”‘’«»\n]{1,80}["“”’«»]""")

/** `Die besten Hits von … DAFT PUNK` made a 2010s party Punk (event 20140). */
private val ACT_WITH_GENRE_WORD = Regex("""\bdaft\s+punk\b""", RegexOption.IGNORE_CASE)

/** A support act or a guest; their genre is not the night's. */
private val SUPPORT_CLAUSE =
    Regex("""\b(?:support|supported|vorband|special\s+guests?|guests?|gäste|plus)\b|\+""", RegexOption.IGNORE_CASE)

/**
 * Vocabulary keys that prose uses in another sense ("around the world", "in full swing", "the 90s", "a downbeat mood").
 * Prose names the chart with `Top 40`: "13 UK Top 40 singles".
 */
private val AMBIGUOUS_IN_PROSE =
    setOf(
        "house",
        "world",
        "global",
        "indian",
        "wave",
        "swing",
        "mod",
        "hc",
        "synth",
        "alternative",
        "urban",
        "trap",
        "afro",
        "latin",
        "goth",
        "gothic",
        "emo",
        "80s",
        "80er",
        "90s",
        "90er",
        "2000s",
        "2000er",
        "2010s",
        "2010er",
        "00s",
        "y2k",
        "karaoke",
        "experimental",
        "oldschool",
        "newschool",
        "downbeat",
        "top40",
        // "a touch of glam", "the math of it", "short breaks", "the electronics", "the songwriter of the band" (#5592).
        "glam",
        "math",
        "breaks",
        "electronics",
        "songwriter"
    )
