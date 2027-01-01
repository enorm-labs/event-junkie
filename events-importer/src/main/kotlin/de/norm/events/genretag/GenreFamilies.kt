package de.norm.events.genretag

import de.norm.events.genretag.GenreFamily.CHARTS
import de.norm.events.genretag.GenreFamily.CLASSICAL
import de.norm.events.genretag.GenreFamily.ELECTRONIC
import de.norm.events.genretag.GenreFamily.FOLK
import de.norm.events.genretag.GenreFamily.HIP_HOP
import de.norm.events.genretag.GenreFamily.JAZZ_BLUES
import de.norm.events.genretag.GenreFamily.LATIN_WORLD
import de.norm.events.genretag.GenreFamily.METAL
import de.norm.events.genretag.GenreFamily.POP
import de.norm.events.genretag.GenreFamily.PUNK
import de.norm.events.genretag.GenreFamily.ROCK
import de.norm.events.genretag.GenreFamily.SOUL_FUNK
import de.norm.events.genretag.GenreFamily.WAVE

/**
 * Which [GenreFamily] each genre tag belongs to, keyed by the tag's slug (#363).
 *
 * Keyed by slug rather than name so the casing a venue shouts in ("HARDTECHNO", "Hardtechno")
 * does not matter: both spellings are one tag with one slug. The map is knowledge, like
 * `GENRE_SYNONYMS` in the same module, and moves with it if #323 decides on tables.
 *
 * Every canonical name `GENRE_SYNONYMS` produces has a family — `GenreFamiliesTest` asserts it.
 * A tag that reaches the database by the `looksLikeGenre` fall-through, and that neither this map
 * nor the fallback in [genreFamily] places, has no family and shows in neither filter select.
 * `GenreFamilyReconciler` logs those on every start, which is the list to extend this map — or
 * `NON_GENRE_TOKENS` — from.
 */
private val GENRE_FAMILIES: Map<String, GenreFamily> =
    mapOf(
        // Electronic — the club floor, from house to the hardcore-techno end of the spectrum
        "electronic" to ELECTRONIC,
        "techno" to ELECTRONIC,
        "house" to ELECTRONIC,
        "electro" to ELECTRONIC,
        "electroclash" to ELECTRONIC,
        "drum-bass" to ELECTRONIC,
        "jungle" to ELECTRONIC,
        "trance" to ELECTRONIC,
        "psytrance" to ELECTRONIC,
        // Club styles the venues bill under their own names (#4924).
        "balearic" to ELECTRONIC,
        "french-touch" to ELECTRONIC,
        // Broken beat is a London club style; the trailing `beats` would file it under hip-hop.
        "broken-beats" to ELECTRONIC,
        "breakbeat" to ELECTRONIC,
        "breakbeats" to ELECTRONIC,
        // "Melodic, Deep, Afro&House": melodic house and techno, beside Deep.
        "melodic" to ELECTRONIC,
        "donk" to ELECTRONIC,
        "electronics" to ELECTRONIC,
        "future-beats" to ELECTRONIC,
        "idm" to ELECTRONIC,
        "leftfield" to ELECTRONIC,
        "leftfield-grooves" to ELECTRONIC,
        "makina" to ELECTRONIC,
        "minimal" to ELECTRONIC,
        "minimalistic" to ELECTRONIC,
        "neorave" to ELECTRONIC,
        "new-beat" to ELECTRONIC,
        "retrowave" to ELECTRONIC,
        "schranz" to ELECTRONIC,
        "speed-garage" to ELECTRONIC,
        "tech" to ELECTRONIC,
        "tekno" to ELECTRONIC,
        "goa" to ELECTRONIC,
        "fullon" to ELECTRONIC,
        "proggy" to ELECTRONIC,
        "offbeat" to ELECTRONIC,
        "hardtrance" to ELECTRONIC,
        "hardtechno" to ELECTRONIC,
        "hardgroove" to ELECTRONIC,
        "hard-dance" to ELECTRONIC,
        "indie-dance" to ELECTRONIC,
        "hardbounce" to ELECTRONIC,
        "bounce" to ELECTRONIC,
        "gabber" to ELECTRONIC,
        "harder-styles" to ELECTRONIC,
        "hardtekk" to ELECTRONIC,
        "tekkno" to ELECTRONIC,
        "uptempo" to ELECTRONIC,
        "speedcore" to ELECTRONIC,
        "terror" to ELECTRONIC,
        "early-hardcore" to ELECTRONIC,
        "digi-core" to ELECTRONIC,
        "digicore" to ELECTRONIC,
        "hardwave" to ELECTRONIC,
        "bass" to ELECTRONIC,
        "basshall" to ELECTRONIC,
        "dubstep" to ELECTRONIC,
        "breaks" to ELECTRONIC,
        "footwork" to ELECTRONIC,
        "uk-funky" to ELECTRONIC,
        "edm" to ELECTRONIC,
        "acid" to ELECTRONIC,
        "ambient" to ELECTRONIC,
        "new-age" to ELECTRONIC,
        "deep" to ELECTRONIC,
        "hypnotic" to ELECTRONIC,
        "tribal" to ELECTRONIC,
        "club" to ELECTRONIC,
        "lofi" to ELECTRONIC,
        "phonk" to ELECTRONIC,
        "amapiano" to ELECTRONIC,
        "noise" to ELECTRONIC,
        "experimental" to ELECTRONIC,
        "guitartronica" to ELECTRONIC,
        "indietronica" to ELECTRONIC,
        "tech-house" to ELECTRONIC,
        "progressive-house" to ELECTRONIC,
        "downtempo" to ELECTRONIC,
        "uk-garage" to ELECTRONIC,
        "neurofunk" to ELECTRONIC,
        "trip-hop" to ELECTRONIC,
        "italo" to ELECTRONIC,
        "rave" to ELECTRONIC,
        "riddim" to ELECTRONIC,
        "speedhouse" to ELECTRONIC,
        "breakz" to ELECTRONIC,
        "tearout" to ELECTRONIC,
        "steppers" to ELECTRONIC,
        "dark" to ELECTRONIC,
        "cinematic" to ELECTRONIC,
        // Hip Hop & R&B
        "hip-hop" to HIP_HOP,
        "r-b" to HIP_HOP,
        "rb" to HIP_HOP,
        "grime" to HIP_HOP,
        "horrorcore" to HIP_HOP,
        "old-school" to HIP_HOP,
        "new-school" to HIP_HOP,
        "beatbox" to HIP_HOP,
        // Gretchen's beat-scene nights; no synonym, or Liquidrom's "Down Tempo Beats" would gain the tag.
        "beats" to HIP_HOP,
        "pluggnb" to HIP_HOP,
        // Pop
        "pop" to POP,
        "synthpop" to POP,
        "dungeon-synth" to ELECTRONIC,
        "synthie-pop" to POP,
        "electropop" to POP,
        "k-pop" to POP,
        "hyperpop" to POP,
        "art-pop" to POP,
        "dreampop" to POP,
        "power-pop" to POP,
        "schlager" to POP,
        "citypop" to POP,
        "partyschlager" to POP,
        "schlagerpop" to POP,
        "kammerpop" to POP,
        "ethno-pop" to POP,
        "a-cappella" to POP,
        // Rock & Indie
        "rock" to ROCK,
        "indie" to ROCK,
        "indie-musik" to ROCK,
        "alternative" to ROCK,
        "shoegaze" to ROCK,
        "garage-rock" to ROCK,
        // One word, so the trailing-word rule cannot find `rock` in it.
        "teufelrock" to ROCK,
        // The bare word bills garage rock ("BluesRock, Garage"). A synonym would turn "UK Garage" into rock word by word.
        "krautrock" to ROCK,
        "deutschrock" to ROCK,
        "mittelalterrock" to ROCK,
        "grunge-rock" to ROCK,
        "grunge-gaze" to ROCK,
        "post-grunge" to ROCK,
        "psychedelic" to ROCK,
        "collegerock" to ROCK,
        "funkrockpop" to ROCK,
        "glam" to ROCK,
        "grunge" to ROCK,
        "hardrock" to ROCK,
        "jazzrock" to ROCK,
        "math" to ROCK,
        "powerpop" to ROCK,
        "psychedelia" to ROCK,
        "neopsychedelia" to ROCK,
        "70s-prog-rock" to ROCK,
        "60s-beat" to ROCK,
        "beat" to ROCK,
        "mod" to ROCK,
        "surf" to ROCK,
        "rockabilly" to ROCK,
        "rockchanson" to ROCK,
        "rock-n-roll" to ROCK,
        "motorbilly" to ROCK,
        "trashabilly" to ROCK,
        "crossover" to ROCK,
        "prog" to ROCK,
        // Punk & Hardcore
        "punk" to PUNK,
        "hardcore" to PUNK,
        "post-hardcore" to PUNK,
        "melodic-hardcore" to PUNK,
        "emo" to PUNK,
        "street-punk" to PUNK,
        // The head-word rule would file `d-beat` under Beat and `indie-punk-noise` under Noise.
        "akustikpunk" to PUNK,
        "beatdown" to PUNK,
        "crust" to PUNK,
        "d-beat" to PUNK,
        "deutschpunk" to PUNK,
        "indie-punk-noise" to PUNK,
        "indiepunk" to PUNK,
        "powerpunk" to PUNK,
        "punkabilly" to PUNK,
        "screamo" to PUNK,
        "stench-crust" to PUNK,
        "stench" to PUNK,
        "streetpunk" to PUNK,
        "oi" to PUNK,
        "horrorpunk" to PUNK,
        "surf-punk" to PUNK,
        "cowpunk" to PUNK,
        "garage-punk-psych" to PUNK,
        "electropunk" to PUNK,
        "psychobilly" to PUNK,
        "ska" to PUNK,
        "oi-punk" to PUNK,
        // Metal
        "metal" to METAL,
        "blackdeathdoom" to METAL,
        "blackened-crust" to METAL,
        "blackened-doom" to METAL,
        "deathdoom" to METAL,
        "grindcore" to METAL,
        "sludge" to METAL,
        "doom" to METAL,
        "metalcore" to METAL,
        "metal-hc-punk" to METAL,
        "deathcore" to METAL,
        "djent" to METAL,
        "nu-metal" to METAL,
        "power-metal" to METAL,
        "neue-deutsche-harte" to METAL,
        "post-metal" to METAL,
        "psych-doom" to METAL,
        // Post-Punk & Wave
        "post-punk" to WAVE,
        "coldwave" to WAVE,
        "nndw" to WAVE,
        "garage-post-punk" to WAVE,
        "new-wave" to WAVE,
        "wave" to WAVE,
        "darkwave" to WAVE,
        "ebm" to WAVE,
        "industrial" to WAVE,
        "gothic-rock" to WAVE,
        "gothic" to WAVE,
        "goth" to WAVE,
        "ndw" to WAVE,
        // Soul, Funk & Disco
        "soul" to SOUL_FUNK,
        "funk" to SOUL_FUNK,
        "neo-funk-soul" to SOUL_FUNK,
        "psych-soul" to SOUL_FUNK,
        "disco" to SOUL_FUNK,
        "gospel" to SOUL_FUNK,
        "popcorn" to SOUL_FUNK,
        "slow-jams" to SOUL_FUNK,
        // Jazz & Blues
        "jazz" to JAZZ_BLUES,
        "free-improvisation" to JAZZ_BLUES,
        "blues" to JAZZ_BLUES,
        "fusion" to JAZZ_BLUES,
        "afrojazz" to JAZZ_BLUES,
        "hard-bop" to JAZZ_BLUES,
        "neo-bop" to JAZZ_BLUES,
        "post-bop" to JAZZ_BLUES,
        "swing" to JAZZ_BLUES,
        "ragtime" to JAZZ_BLUES,
        "brass" to JAZZ_BLUES,
        // Folk & Songwriter
        "folk" to FOLK,
        "roots" to FOLK,
        "antifolk" to FOLK,
        "songwriter" to FOLK,
        "indie-folk" to FOLK,
        "chamber-folk" to FOLK,
        "psychfolk" to FOLK,
        "folk-country-indie" to FOLK,
        "singer-songwriter" to FOLK,
        "neofolk" to FOLK,
        "humppa" to FOLK,
        "americana" to FOLK,
        "country" to FOLK,
        "country-blues" to FOLK,
        "country-bluegrass" to FOLK,
        "bluegrass" to FOLK,
        "poetic-country-rock" to FOLK,
        "chanson" to FOLK,
        "country-trash" to FOLK,
        // Latin, Reggae & World
        "latin" to LATIN_WORLD,
        "cumbia" to LATIN_WORLD,
        "salsa" to LATIN_WORLD,
        "afrobeats" to LATIN_WORLD,
        "reggae" to LATIN_WORLD,
        "afrocuban" to LATIN_WORLD,
        "bossa" to LATIN_WORLD,
        "brazilian-music" to LATIN_WORLD,
        "fado" to LATIN_WORLD,
        "guaracha" to LATIN_WORLD,
        "maghreb" to LATIN_WORLD,
        "neo-mexican" to LATIN_WORLD,
        "raggamuffin" to LATIN_WORLD,
        "rocksteady" to LATIN_WORLD,
        "exotica" to LATIN_WORLD,
        "dancehall" to LATIN_WORLD,
        "dub" to LATIN_WORLD,
        "dembow" to LATIN_WORLD,
        "soca" to LATIN_WORLD,
        "mpb" to LATIN_WORLD,
        "tango" to LATIN_WORLD,
        "balkan" to LATIN_WORLD,
        "klezmer" to LATIN_WORLD,
        "qawwali" to LATIN_WORLD,
        "rebetiko" to LATIN_WORLD,
        "tuareg" to LATIN_WORLD,
        "world-music" to LATIN_WORLD,
        "north-african" to LATIN_WORLD,
        "swana" to LATIN_WORLD,
        "poncha" to LATIN_WORLD,
        // Classical & Chamber
        "classical" to CLASSICAL,
        "kammermusik" to CLASSICAL,
        // Charts & Decades — chart hits and decade floors, the labels a party night bills itself with
        "charts" to CHARTS,
        "oldies" to CHARTS,
        "hits" to CHARTS,
        "classics" to CHARTS,
        "dance-classics" to CHARTS,
        "alltime-favorites" to CHARTS,
        "movie-anthems" to CHARTS,
        "cartoon-hits" to CHARTS,
        "dance" to CHARTS,
        "euro-dance" to CHARTS,
        "high-energy" to CHARTS,
        "karaoke" to CHARTS,
        "80s" to CHARTS,
        "90s" to CHARTS,
        "2000s" to CHARTS,
        "2010s" to CHARTS,
        "60s" to CHARTS
    )

/**
 * The family of the genre tag with this [slug], or `null` when no rule finds one (#4924). In order: the slug's own
 * entry; the slug without hyphens or underscores, for a spelling variant (`dream-pop`); a trailing run of its words, longest first,
 * since a compound's last word names the kind (`garage-post-punk` is `post-punk`); then each other word from the
 * right (`bass-music`). A word may also name its family through a synonym (`psych` is Psychedelic).
 */
fun genreFamily(slug: String): GenreFamily? {
    familyOfPart(slug)?.let { return it }
    GENRE_FAMILIES[slug.replace(WORD_JOINER, "")]?.let { return it }
    val words = slug.split(WORD_JOINER).filter { it.isNotEmpty() }
    val trailingRuns = (1 until words.size).map { words.drop(it).joinToString("-") }
    val otherWords = words.dropLast(1).asReversed()
    return (trailingRuns + otherWords).firstNotNullOfOrNull(::familyOfPart)
}

private fun familyOfPart(part: String): GenreFamily? = GENRE_FAMILIES[part] ?: GENRE_SYNONYMS[lookupKey(part)]?.let { GENRE_FAMILIES[slugOfCanonical(it)] }

/** The slug a canonical name such as `Rock'n'Roll` or `Hip Hop` gets: its letters and digits, joined by hyphens. */
private fun slugOfCanonical(name: String): String =
    name
        .lowercase()
        .split(NON_SLUG)
        .filter { it.isNotEmpty() }
        .joinToString("-")

private val NON_SLUG = Regex("""[^a-z0-9]+""")

/** The slugger keeps an underscore, so `Indie_Punk` is `indie_punk`. */
private val WORD_JOINER = Regex("""[-_]""")

/**
 * `Garage` and `Crossover` each name two styles, so the tags beside them decide. Garage beside an electronic tag is
 * UK garage, otherwise garage rock. Crossover beside a jazz tag says no more than Jazz does; alone it is crossover thrash.
 */
internal fun splitMixedGenres(tags: List<String>): List<String> {
    if (GARAGE !in tags && CROSSOVER !in tags) return tags
    val families = (tags - setOf(GARAGE, CROSSOVER)).mapNotNull { genreFamily(slugOfCanonical(it)) }.toSet()
    return tags
        .mapNotNull { tag ->
            when (tag) {
                GARAGE -> if (ELECTRONIC in families) "UK Garage" else "Garage-Rock"
                CROSSOVER -> tag.takeUnless { JAZZ_BLUES in families }
                else -> tag
            }
        }.distinct()
}

private const val GARAGE = "Garage"
private const val CROSSOVER = "Crossover"
