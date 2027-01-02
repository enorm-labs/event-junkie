package de.norm.events.genretag

import de.norm.events.common.deshoutWord
import io.github.oshai.kotlinlogging.KotlinLogging

private val logger = KotlinLogging.logger {}

// Genre normalization shared by the admin API and the scraper pipeline: free-text genre strings
// become canonical tag names for the frontend's filter, while the raw text stays on the event.

/**
 * Synonym mapping from a normalized lookup key to canonical tag names. Keys go through
 * [lookupKey], lowercased with every separator stripped, so `"hiphop"` matches "Hip Hop",
 * "hip-hop" and "HIPHOP"; keep new keys normalized. The map encodes only semantic merges string
 * normalization cannot derive ("rap"/"urban" to Hip-Hop, "boogaloo" to Funk, "bachata"/"reggaeton"
 * to Latin). Canonical names are title case.
 */
internal val GENRE_SYNONYMS: Map<String, String> =
    mapOf(
        // Hip Hop family
        // Misspellings venues print, folded onto the genre they mean (#4924).
        "dicso" to "Disco",
        "shoesgaze" to "Shoegaze",
        "raggaeton" to "Latin",
        "synthie" to "Synthpop",
        "elektro" to "Electro",
        "electronia" to "Electronic",
        "rnr" to "Rock'n'Roll",
        "hiphop" to "Hip-Hop",
        "germanhiphop" to "Hip-Hop",
        "rap" to "Hip-Hop",
        "deutschrap" to "Hip-Hop",
        "urban" to "Hip-Hop",
        "experimentalhiphop" to "Hip-Hop",
        "trap" to "Hip-Hop",
        // Rock family
        "rock" to "Rock",
        "alternativerock" to "Rock",
        "altrock" to "Rock",
        // Word-level, so one venue's "Dreamy Kuschelrock" lands on Rock rather than on its own tag.
        "kuschelrock" to "Rock",
        "poprock" to "Rock",
        "bluesrock" to "Rock",
        "deutschrock" to "Rock",
        "experimentalrock" to "Rock",
        "rawknroll" to "Rock",
        // [lookupKey] strips the apostrophes, so "Rock´n´Roll", "Rock'n Roll" and "RocknRoll" share this key.
        "rocknroll" to "Rock'n'Roll",
        "garagerock" to "Garage-Rock",
        "garagernr" to "Garage-Rock",
        "kraut" to "Krautrock",
        "krautrock" to "Krautrock",
        "psych" to "Psychedelic",
        "alternative" to "Alternative",
        "alternativeindie" to "Alternative",
        // Indie family
        "indie" to "Indie",
        "indiepop" to "Indie",
        "indierock" to "Indie",
        "janglepop" to "Indie",
        "shoegaze" to "Shoegaze",
        // A club style beside Melodic Techno, not Indie rock (event 22584).
        "indiedance" to "Indie Dance",
        // Pop family
        "pop" to "Pop",
        // Huxleys emits de-slugified CSS classes, so "Kpop" arrives punctuation-free while another venue
        // writes "K-Pop"; [lookupKey] strips the hyphen, so both share this key.
        "kpop" to "K-Pop",
        "deutschpop" to "Pop",
        "popmusik" to "Pop",
        "altpop" to "Pop",
        "elektropop" to "Pop",
        "queerpop" to "Pop",
        "avantgardepop" to "Pop",
        "avantpop" to "Pop",
        "artpop" to "Art-Pop",
        // Privatclub's Lucy Dreams name their own sound; it folds onto the subgenre it ends in (event 16944).
        "sonicwaveartpop" to "Art-Pop",
        "hyperpop" to "Hyperpop",
        "poppunk" to "Punk",
        "synthpop" to "Synthpop",
        "synthiepop" to "Synthpop",
        "synth" to "Synthpop",
        "schlager" to "Schlager",
        // Punk
        "punk" to "Punk",
        "punkrock" to "Punk",
        // KØPI's d-beat, also as its German "D-Takt", and its slang for a fast punk beat (events 20284, 20285).
        "dbeat" to "D-Beat",
        "dtakt" to "D-Beat",
        "tupatupa" to "Punk",
        "ska" to "Ska",
        "emo" to "Emo",
        // Electropunk (folds the "Electropunk"/"Elektro-punk" spellings onto one tag)
        "electropunk" to "Electropunk",
        "elektropunk" to "Electropunk",
        // Metal / heavy
        "metal" to "Metal",
        "metalcore" to "Metalcore",
        "melodichardcore" to "Melodic-Hardcore",
        "hc" to "Hardcore",
        "hcpunk" to "Hardcore",
        "hardcorepunk" to "Hardcore",
        // Whole-token, so the three-word style passes the word-count gate; a bare `hardcore` key would split "Hardcore Techno".
        "straightedgehardcore" to "Hardcore",
        // Delimiter-less compound label some venues write concatenated (Wild at Heart)
        "stonerpsychedelicmetal" to "Metal",
        "stoner" to "Stoner-Rock",
        "stonerrock" to "Stoner-Rock",
        // Drugstore's radar and Köpi's bills glue the words and add an adjective. The spaced forms already reach Metal word by word.
        "blackmetal" to "Metal",
        "deathmetal" to "Metal",
        "thrashmetal" to "Metal",
        "blackthrashmetal" to "Metal",
        "antifascistblackmetal" to "Metal",
        "postblackmetal" to "Metal",
        "experimentalblackgaze" to "Metal",
        "oldschooldeathmetal" to "Metal",
        "psychdoom" to "Psych Doom",
        "fuzzedoutpsychdoom" to "Psych Doom",
        // Whole-token, or the word-level `synth` makes it Synthpop.
        "dungeonsynth" to "Dungeon Synth",
        // Electronic family
        "electronic" to "Electronic",
        // German prose names the style as a phrase; the pair keeps "elektronische Gitarre" untagged (#4899).
        "elektronischemusik" to "Electronic",
        "elektronischermusik" to "Electronic",
        "electronica" to "Electronic",
        "elektrofusion" to "Electronic",
        "synthesizerinstrumental&melodicelectronica" to "Electronic",
        "techno" to "Techno",
        "house" to "House",
        // A pair, so prose's "Opera House" stays untagged while "Melodischer House" reads as the style (#4899).
        "melodichouse" to "House",
        "melodischerhouse" to "House",
        "organichouse" to "House",
        "organischerhouse" to "House",
        // The glued spelling, so KitKat's "Deephouse" and Liquidrom's "Dubby Deephouse" land where "Deep House" does (event 16484).
        "deephouse" to "House",
        "ambient" to "Ambient",
        // Word-level, so a note such as "experimental singer, composer" gives the night a genre (#3583).
        "experimental" to "Experimental",
        // Collapsed from "Trip Hop" and "Digi Core" by [preNormalize], so the word-level match sees one word.
        "triphop" to "Trip-Hop",
        "digicore" to "Digicore",
        "newage" to "New Age",
        "afrohouse" to "House",
        "latinhouse" to "House",
        // Collapsed from "Down Tempo" by [preNormalize]; Liquidrom's "Downbeat with Progressive Vibes" is the same slow floor (#4044).
        "downtempo" to "Downtempo",
        "downbeat" to "Downtempo",
        // Whole-token, so `progressive` alone stays a vetoed descriptor (#4044).
        "deepprogressive" to "Progressive House",
        "progressivehouse" to "Progressive House",
        "proghouse" to "Progressive House",
        // M-BIA's Wix `musicStyle`; whole-token for the same reason (#4230).
        "progressivepsytrance" to "Psytrance",
        // Goa trance, the psytrance root; "Goa Trance" collapses to `goatrance`.
        "goa" to "Goa",
        "goatrance" to "Goa",
        // The spaced spellings M-BIA's Wix styles use fold onto the tags that already have a family (#4230).
        "hardtrance" to "Hardtrance",
        "hardbounce" to "Hardbounce",
        // Juke is the Chicago dance music footwork grew from, and venues bill the two as one style (#7736).
        "footwork" to "Footwork",
        "juke" to "Footwork",
        // Drum & Bass (delimiter-embedding name; see DRUM_AND_BASS_REGEX pre-pass)
        "drumnbass" to "Drum & Bass",
        "dnb" to "Drum & Bass",
        // The initialism VOID Club prints (event 15252); the spelled-out tag already has a family.
        "ukg" to "UK Garage",
        "ukgarage" to "UK Garage",
        // Post-punk / dark wave family
        "postpunk" to "Post-Punk",
        // Word by word, Schokoladen's "Psychedelic Post-Rock" (event 14988) lands on it too.
        "postrock" to "Post-Rock",
        "posthardcore" to "Post-Hardcore",
        "posthc" to "Post-Hardcore",
        "newwave" to "New Wave",
        "darkwave" to "Darkwave",
        // The bare word is the broad family ("dream-pop/wave"), not New Wave.
        "wave" to "Wave",
        "ebm" to "EBM",
        "industrial" to "Industrial",
        "gothicrock" to "Gothic Rock",
        "goth" to "Gothic Rock",
        "gothic" to "Gothic Rock",
        // Soul / Funk / R&B family
        "soul" to "Soul",
        "neosoul" to "Soul",
        "indiesoul" to "Soul",
        "funk" to "Funk",
        "boogaloo" to "Funk",
        "r&b" to "R&B",
        "rnb" to "R&B",
        // Huxleys' slug drops the `&`, so its de-slugified class arrives as "Rb", as "Kpop" does (#4694).
        "rb" to "R&B",
        "altrnb" to "R&B",
        // Jazz / Blues
        "jazz" to "Jazz",
        "jazzfusion" to "Jazz",
        "latinjazz" to "Jazz",
        "blues" to "Blues",
        "swing" to "Swing",
        "swingdance" to "Swing",
        // Folk
        "folk" to "Folk",
        // A dance to a band that plays Scottish and Irish traditional music (event 22841).
        "ceilidh" to "Folk",
        "americana" to "Americana",
        "country" to "Country",
        "bluegrass" to "Bluegrass",
        "singersongwriter" to "Singer-Songwriter",
        "singersongwriterin" to "Singer-Songwriter",
        // "Liedermaching" is the German Liedermacher scene. "Acoustic-Guitar-Hasen-Liedermaching" is a
        // single token, so word-level matching never sees the word alone.
        "liedermaching" to "Singer-Songwriter",
        "acousticguitarhasenliedermaching" to "Singer-Songwriter",
        // Reggae
        "reggae" to "Reggae",
        "reggea" to "Reggae",
        // Neue Deutsche Welle / Härte, German new-wave and industrial-metal. Multi-word, so the ≤2-word
        // looksLikeGenre gate would drop them. (lookupKey drops the ä, hence "neuedeutschehrte".)
        "ndw" to "NDW",
        "neuedeutschewelle" to "NDW",
        "neuedeutschehrte" to "Neue Deutsche Härte",
        "ndh" to "Neue Deutsche Härte",
        // One-off chart-party compounds: Quasimodo's "Alltime Favorites", VOID's "Anime & Cartoon Hits", Cassiopeia's "Movie Anthems".
        "alltimefavorites" to "Charts",
        "cartoonhits" to "Charts",
        "movieanthems" to "Charts",
        // Schokoladen's "alt-indie".
        "altindie" to "Indie",
        // A spelling, a fragment or a one-off compound the genre cleanup found, onto the tag it names.
        "blackmetalpunk" to "Metal",
        // Cassiopeia's "Melodic-Black/Death-Metal" splits at the slash.
        "melodicblack" to "Metal",
        "guiltypleasures" to "Charts",
        "industial" to "Industrial",
        "modernsongwriting" to "Singer-Songwriter",
        // B-Flat's "Jazz & Rockelementen".
        "rockelementen" to "Rock",
        "weltmusik" to "World Music",
        "weltmusikbrasil" to "World Music",
        "freeimprovisation" to "Free Improvisation",
        "freieimprovisation" to "Free Improvisation",
        "queerindie" to "Indie",
        // Orangerie's "70s Jazz-Fusio", cut off by the venue.
        "jazzfusio" to "Fusion",
        // Tango
        "tango" to "Tango",
        // South West Asian and North African, as Badehaus bills a night "Swana FLINTA Edition"; the family map places it already.
        "swana" to "SWANA",
        // Latin family — the Latin-dance styles a club bills per floor (Havanna: "Salsa, Merengue &
        // Bachata", "Reggaeton, Latin-Pop") fold onto the one Latin tag. Cumbia and Salsa bill enough
        // nights of their own to keep a subgenre tag each, in the Latin family (#6219).
        "cumbia" to "Cumbia",
        "salsa" to "Salsa",
        "latin" to "Latin",
        "latinroots" to "Latin",
        "latinpop" to "Latin",
        "reggaeton" to "Latin",
        "merengue" to "Latin",
        "bachata" to "Latin",
        "samba" to "Latin",
        "bossanova" to "Latin",
        // Afrobeats
        "afro" to "Afrobeats",
        "afrobeat" to "Afrobeats",
        "afrobeats" to "Afrobeats",
        // Classical — the venues' German label and the English one fold together.
        "klassik" to "Classical",
        "classical" to "Classical",
        // Contemporary art music, as BKA Theater and Gretchen label it (#3608). Whole-token only: a word-level
        // `zeitgenössisch` would make "Zeitgenössischer Tanz" a music genre. [lookupKey] drops the ö.
        "zeitgenssischeskonzert" to "Classical",
        "contemporaryvocalmusic" to "Classical",
        // World Music
        "world" to "World Music",
        "worldmusic" to "World Music",
        "global" to "World Music",
        "indian" to "World Music",
        "urdurock" to "World Music",
        // Disco
        "disco" to "Disco",
        "discotunes" to "Disco",
        // Karaoke
        "karaoke" to "Karaoke",
        // Decades / party labels
        "80s" to "80s",
        "80er" to "80s",
        "90s" to "90s",
        "90er" to "90s",
        "2000s" to "2000s",
        "2000er" to "2000s",
        "00s" to "2000s",
        "y2k" to "2000s",
        "2010s" to "2010s",
        "2010er" to "2010s",
        // Mod
        "mod" to "Mod",
        // Oldschool / Newschool
        "oldschool" to "Old School",
        "newschool" to "New School",
        // Spelling pairs that reached production as two tags each. [lookupKey] already gives each pair one key.
        "dreampop" to "Dream-Pop",
        "electropop" to "Electropop",
        "indiepunk" to "Indie-Punk",
        "lofi" to "Lofi",
        "powerpop" to "Power-Pop",
        "streetpunk" to "Streetpunk",
        "top40" to "Charts",
        // Whole-token, so the `music` veto below keeps this one.
        "brazilianmusic" to "Brazilian Music",
        // Wild at Heart's "50`s Psycho"; [lookupKey] drops the backtick.
        "50spsycho" to "Psychobilly",
        // Wild at Heart's "Kick-Ass-Rock": the `kickass` veto reads spaced words only, and a hyphen-part veto would drop
        // "Singer-Songwriter".
        "kickassrock" to "Rock",
        // One spelling per subgenre, title case with a hyphen, and a venue's one-off compound folded onto the
        // subgenre it names (#5592). Whole-token keys, except the words [AMBIGUOUS_IN_PROSE] keeps out of descriptions.
        "postgrunge" to "Post-Grunge",
        "cinematicdreampop" to "Dream-Pop",
        "noisedreampop" to "Dream-Pop",
        "hardrock" to "Hard-Rock",
        "jazzrock" to "Jazz-Rock",
        "glam" to "Glam-Rock",
        "glamrock" to "Glam-Rock",
        "math" to "Math-Rock",
        "mathrock" to "Math-Rock",
        "noiserock" to "Noise-Rock",
        "fuzznoiserock" to "Noise-Rock",
        "desertrock" to "Desert-Rock",
        "progrock" to "Prog-Rock",
        "expprogrock" to "Prog-Rock",
        "70sprogrock" to "Prog-Rock",
        "countryrock" to "Country-Rock",
        "poeticcountryrock" to "Country-Rock",
        "countrybluesrock" to "Country-Rock",
        "expindie" to "Indie",
        "expindierock" to "Indie",
        "lofiindiepop" to "Indie",
        "indiemusik" to "Indie",
        "collegerock" to "Indie",
        // Schokoladen's one-off compounds for event 17685.
        "jangleindie" to "Indie",
        "twisttweepop" to "Indie",
        "krautwave" to "Wave",
        "grungegaze" to "Shoegaze",
        "grungerock" to "Grunge",
        "psychedelia" to "Psychedelic",
        "psychedelicsounds" to "Psychedelic",
        "psychrock" to "Psychedelic",
        "queerpsychrock" to "Psychedelic",
        "psychpop" to "Psychedelic",
        "neopsychedelia" to "Neo-Psychedelia",
        "surfbeat" to "Surf",
        "60sbeat" to "Beat",
        "groovybeat" to "Beat",
        "funkrockpop" to "Pop",
        "alternativepop" to "Pop",
        "ghostpop" to "Pop",
        "arabpop" to "Arab-Pop",
        "experimentalpop" to "Experimental-Pop",
        "folkpop" to "Folk-Pop",
        "noisepop" to "Noise-Pop",
        "citypop" to "City-Pop",
        "japanesecitypop" to "City-Pop",
        "schlagerpop" to "Schlager",
        "popschlager" to "Schlager",
        "partyschlager" to "Schlager",
        "indieschlager" to "Schlager",
        "antifolk" to "Anti-Folk",
        "psychfolk" to "Psych-Folk",
        "expfolk" to "Folk",
        "folkcountryindie" to "Folk",
        "countrybluegrass" to "Bluegrass",
        "songwriter" to "Singer-Songwriter",
        "bluestrash" to "Blues",
        "funkjazz" to "Jazz",
        "artfunk" to "Funk",
        "electrofunk" to "Electro-Funk",
        "nudisco" to "Nu-Disco",
        "souljazz" to "Soul-Jazz",
        "acousticfusion" to "Fusion",
        "afrothaifunk" to "Funk",
        "neofunksoul" to "Soul",
        "rockinsoul" to "Soul",
        "psychsoul" to "Psych-Soul",
        "afrocuban" to "Afro-Cuban",
        "bossa" to "Latin",
        "neomexican" to "Latin",
        "balkanbeats" to "Balkan",
        "punkpop" to "Punk",
        "punkska" to "Ska-Punk",
        "skapunk" to "Ska-Punk",
        "jamaicanska" to "Ska",
        "garagepunk" to "Garage-Punk",
        "garagepunkpsych" to "Garage-Punk",
        "eggpunk" to "Egg-Punk",
        "akustikpunk" to "Folk-Punk",
        // Schokoladen's "Akustik JazzPunk" (event 17091).
        "jazzpunk" to "Jazz-Punk",
        "akustikjazzpunk" to "Jazz-Punk",
        "bewegungspunk" to "Punk",
        "solopunk" to "Punk",
        "solarpunk" to "Punk",
        "astropunk" to "Punk",
        "coldpunk" to "Punk",
        "powerpunk" to "Punk",
        "noisyjazzpunk" to "Jazz-Punk",
        "rnrmetalpunk" to "Punk",
        "metalhcpunk" to "Punk",
        "postdigitalpunk" to "Post-Punk",
        "garagepostpunk" to "Post-Punk",
        "shoegazepostpunk" to "Post-Punk",
        "indiepunknoise" to "Indie-Punk",
        "sludgehardcore" to "Hardcore",
        "stenchcrust" to "Crust",
        "beatdown" to "Beatdown Hardcore",
        "beatdownhardcore" to "Beatdown Hardcore",
        "deathdoom" to "Death-Doom",
        "blackdeathdoom" to "Death-Doom",
        "rockmetal" to "Metal",
        "heavynoise" to "Noise",
        "nowave" to "No-Wave",
        "nndw" to "NDW",
        "breaks" to "Breakbeat",
        "breakbeat" to "Breakbeat",
        "breakbeats" to "Breakbeat",
        "bassmusic" to "Bass",
        "electronics" to "Electronic",
        "electrominimal" to "Minimal",
        "minimalistic" to "Minimal",
        "deepelectro" to "Electro",
        "darkelectro" to "Dark Electro",
        "darkelectronics" to "Dark Electro",
        "jazzybreakshouse" to "House",
        "afro&house" to "House",
        "leftfieldgrooves" to "Leftfield",
        "dadasynthlofi" to "Lofi",
        "indietronica" to "Indietronica",
        "indieelectronic" to "Indietronica",
        "electroclash" to "Electroclash",
        "ukbass" to "UK Bass",
        "clubrap" to "Hip-Hop",
        "livebeatbox" to "Beatbox",
        "rocknrollcabaret" to "Rock'n'Roll",
        // Wild at Heart's "Hoochie Coochie Trashabilly", three words, so only a known word keeps it.
        "trashabilly" to "Trashabilly"
    )

/**
 * Non-genre tokens some venues push into the genre field, event-format labels and series names,
 * which must never become a tag; Cassiopeia reuses the field for arbitrary labels ("Immersive
 * Ausstellung", "… Special"). Stored as [lookupKey] keys and matched per word
 * ([looksLikeGenre]), so `ausstellung` drops "Immersive Ausstellung" and "Ausstellung" alike. A
 * word here only vetoes a token with no recognised genre in it: "Retro Pop" still resolves to
 * Pop via the word-level match, which runs first. A listed word is a judged non-genre, so it
 * is dropped without a `NON_GENRE_TOKEN` flag ([nonGenreTokens], #5030): listing a word silences
 * it on the worklist. Keep tight; extend from the worklist and the `Dropping non-genre …` logs.
 */
private val NON_GENRE_TOKENS: Set<String> =
    setOf(
        // Event-format / listing labels
        "special",
        "immersive",
        "ausstellung",
        "exhibition",
        "vernissage",
        "lesung",
        "reading",
        "party",
        "festival",
        "show",
        "konzert",
        "concert",
        "presents",
        "present",
        "podcast",
        // BKA Theater's show night (`bka_theater:4751`).
        "livepodcast",
        "markt",
        "support",
        "openair",
        "warmup",
        "aftershow",
        "release",
        "releaseparty",
        // KØPI marks a home-town band "Local" and splits "Angry & Fast Punk" at the ampersand (events 20284, 20287).
        "local",
        "angry",
        // Freeform fragments observed leaking as standalone tags
        "beyond",
        "retro",
        "nontango",
        // Descriptors a venue lists alongside real genres ("Funk, Soul, Groove"; "Dub, Grime, Bass,
        // Dirt"; "Jazz, Progressive, Fusion"). "Groove Metal" / "Progressive Rock" still resolve via the
        // word-level match. A bare "Prog" shortens "Progressive", and Crack Bellmer bills it at a trance
        // night ("Prog, Trance"); "Goove" is that venue's misspelling of "Groove".
        "dirt",
        "groove",
        "goove",
        "progressive",
        "prog",
        "kickass",
        // A mood ("Hardwave, Night Drive"), a vocal note ("Tech house, funky vocals") and a regional umbrella
        // ("Dancehall, HipHop, UK Sounds, Soca"); "UK Garage" still resolves.
        "nightdrive",
        "funkyvocals",
        "uksounds",
        // A mood Cassiopeia lists beside its styles ("Pop Anthems, Y2k, Brat Energy", event 17214).
        "brat",
        // Audience / theme / series labels Gretchen pushes into the genre field. [lookupKey] strips
        // non-ASCII letters: "Männerparty" is "mnnerparty", "FLINTA*" is "flinta".
        "flinta",
        // Orangerie Neukölln's "house, community" (CURA Berlin).
        "community",
        "mnnerparty",
        "fetish",
        "berbenautika",
        // Staging formats venues file in a genre field. `show`/`konzert`/`lesung` above veto only the
        // standalone word, so the hyphenated compounds need their own keys ("Musik-Show" is
        // "musikshow"). A mixed label naming a real style still resolves first.
        "musikshow",
        "musikkabarett",
        "kabarett",
        "comedy",
        "tanz",
        "ballett",
        "diskussion",
        "kultur",
        "kunst",
        "tribute",
        // A city is a place, not a style; "Berlin Techno" still resolves to Techno.
        "berlin",
        // A season is a theme, not a style; "Christmas Jazz" still resolves to Jazz.
        "christmas",
        "xmas",
        // A medium whose soundtrack spans every style, and a night's anime openings (Privatclub, event 17799).
        "anime",
        "animeintros",
        // Formats that reached genre_tag on staging (#1309). Whole-token keys: "Jam Session" is
        // `jamsession`, and "Metalcore" resolves via the synonym map before `core` could veto it.
        "pingpong",
        "tattoo",
        "market",
        "drag",
        "burlesque",
        "solifest",
        "kinderkonzert",
        "jamsession",
        "spokenword",
        "core",
        "betonarme",
        // Formats, statuses, places and stray words that reached genre_tag on production (#4924). [lookupKey] strips
        // umlauts: "Gespräch" is `gesprch`.
        "artistik",
        "artworkshop",
        "ausverkauft",
        "bestofrevue",
        "buchpremiere",
        "buchpremieren",
        "comicperformance",
        "comicshow",
        "communityevent",
        "deraco",
        "djs",
        "djsets",
        "events",
        "fashion",
        "fetisch",
        "filmscreening",
        "gesprch",
        "improtheater",
        "improvisationstheater",
        "kabaretttheater",
        "kindertheater",
        "kneipenquiz",
        "kochshow",
        "latenight",
        "leipzig",
        "leseshow",
        "lesungen",
        "liveband",
        "london",
        "luxembourg",
        "modernestheater",
        "mrchentheatershow",
        "musikcomedy",
        "neuerzirkus",
        "neujahrsrevue",
        "neukllnical",
        "panel",
        "performances",
        "poetry",
        "poledance",
        "polittalk",
        "puppencomedy",
        "puppenshow",
        "puppenspiel",
        "releasekonzert",
        "revue",
        "satire",
        "shows",
        "silvesterparty",
        "standup",
        "storytelling",
        "talk",
        "talkshow",
        "valentinstagsmatinee",
        "verffentlichung",
        "video",
        "vinylsession",
        "vollplaybacktheater",
        "wine",
        "workshop",
        "workshops",
        // Formats, audiences, empty words and split fragments that reached genre_tag on production. "Musical" is a staging
        // format the `SHOW` type already carries; "Boston", "Singer" and "Emotion" are halves of "Boston/Garagerock",
        // "singer/solar-punk" and "math & emotion".
        "musical",
        "music",
        "queer",
        "dragshow",
        "impro",
        "underground",
        "emotion",
        "movement",
        "groovy",
        "boston",
        "singer",
        // Wild at Heart's "Playing Ramones" names a tribute set, and Schokoladen's "mmbrs milemarker" credits a band's members.
        "playing",
        "mmbrs",
        // Orangerie Neukölln's collage club bills "art workshop, creative, social"; a cabaret bills "Filth"; "Whacking" is a dance.
        "creative",
        "social",
        "filth",
        "whacking",
        // A band's own coinage beside its genres: Schokoladen's "Doom/Sludge/Post-Noir" (event 14988) and
        // "Post-HC/Robocore/Stoner/Doppelcore/Math" (event 17090).
        "postnoir",
        "robocore",
        "doppelcore",
        // Cassiopeia's Fandom Night puts the stars it plays in the genre field: "Lady Gaga, Pitbull & Ariana Grande".
        "ladygaga",
        "pitbull",
        "arianagrande",
        // A place (Schokoladen's "punkrock, Potsdam"), a line-up format and a mood (Liquidrom's "Mixed Chill").
        "potsdam",
        "pianotrio",
        "mixedchill",
        // Formats: Crack Bellmer's "collage session", Huxleys' "Live Hoerspiel", an open stage's "voice art, word art".
        // A decade the `&` left alone ("1930s & 40s Swing Band"), a stray word ("Acid & Art"), moods and descriptors at
        // Orangerie, a place, and a star (B-Flat's "Jazz & Hendrix").
        "collagesession",
        "coverset",
        "livehoerspiel",
        "livelooping",
        "voiceart",
        "wordart",
        "clubbing",
        "1930s",
        "art",
        "celebration",
        "cozy",
        "eclectic",
        "nostalgic",
        "dsseldorf",
        "hendrix"
    )

/**
 * True when [label] is a genre the vocabulary knows, as a whole (`R&B`) or by one of its words
 * (`Psychedelic Rock`). For a source whose tags mix genres with formats and rooms (Heimathafen's
 * `events_tag`, #313): a tag that resolves is a genre, one that does not is a format, so the
 * fall-through that keeps an unknown short token is not offered here.
 */
fun isGenreLabel(label: String): Boolean = lookupKey(label) in GENRE_SYNONYMS || label.split(WHITESPACE_RUN).any { lookupKey(it) in GENRE_SYNONYMS }

private val WHITESPACE_RUN = Regex("""\s+""")
private val NOT_LOOKUP_KEY_CHAR = Regex("[^a-z0-9&]")

/**
 * Normalizes a raw token to a [GENRE_SYNONYMS] key: lowercased, everything but `a-z`, `0-9` and
 * `&` stripped ("Hip Hop", "hip-hop", "HIPHOP" to "hiphop"). `&` stays so "R&B"/"rnb" differ.
 */
internal fun lookupKey(raw: String): String = raw.lowercase().replace(NOT_LOOKUP_KEY_CHAR, "")

/**
 * Delimiters splitting a raw genre string: `, ` ("Pop, Rock, Indie"); `/`, spaced or not
 * ("Alternative / Indie", "Hip-Hop/Rap", "80s Floor // Hip Hop Floor"); `&` ("80s, Disco & Hip
 * Hop"); ` or ` / ` oder ` / ` vs ` ("Tango or NonTango"). `/` always splits, since no genre
 * embeds a bare slash; `&` and the word separators can ("R&B"), so they split only when
 * surrounded by spaces. Case-insensitive.
 */
private val GENRE_DELIMITERS = Regex("""[,/]|\s(?:&|or|oder|vs)\s""", RegexOption.IGNORE_CASE)

/**
 * Genre names whose canonical spelling embeds a [GENRE_DELIMITERS] character (" & " in "Drum &
 * Bass", "'n'" in "Drum'n'Bass"), collapsed to one delimiter-free token before the split so they
 * resolve via [GENRE_SYNONYMS] ("drumnbass").
 */
private val DRUM_AND_BASS_REGEX =
    Regex(
        """\bdrum\s*['’]?\s*n\s*['’]?\s*bass\b|\bdrum\s*&\s*bass\b|\bdrum\s+and\s+bass\b|\bd\s*&\s*b\b|\bdnb\b""",
        RegexOption.IGNORE_CASE
    )

/**
 * "Singer-Songwriter" is often written "Singer-/Songwriter" or "Singer/Songwriter", and `/` is
 * a hard delimiter, so it would become "Singer-" + "Songwriter". Collapsed to the hyphen-only
 * spelling before the split ("singersongwriter").
 */
private val SINGER_SONGWRITER_REGEX = Regex("""\bsinger[\s/-]*songwrit+er(in)?\b""", RegexOption.IGNORE_CASE)

/**
 * Two-word genre names collapsed to one word, so "Instrumental Trip Hop", "Instrumental Hip Hop",
 * "Dark Indie Dance" and "Down Tempo Beats" resolve word by word and "Digi Core" escapes the `core` veto. The hip hop
 * collapse takes only a space, since a hyphenated "Hip-Hop" already resolves as one word (#5054).
 */
private val HIP_HOP_REGEX = Regex("""\bhip\s+hop\b""", RegexOption.IGNORE_CASE)
private val TRIP_HOP_REGEX = Regex("""\btrip[\s-]+hop\b""", RegexOption.IGNORE_CASE)
private val DIGICORE_REGEX = Regex("""\bdigi[\s-]+core\b""", RegexOption.IGNORE_CASE)
private val INDIE_DANCE_REGEX = Regex("""\bindie[\s-]+dance\b""", RegexOption.IGNORE_CASE)
private val DOWNTEMPO_REGEX = Regex("""\bdown[\s-]+tempo\b""", RegexOption.IGNORE_CASE)

private val TRAILING_ETC = Regex("""\s+etc\.?$""", RegexOption.IGNORE_CASE)
private val SPACED_UND = Regex("""\s+und\s+""", RegexOption.IGNORE_CASE)

/** Collapses delimiter-embedding genre names to a split-safe spelling before tokenization. */
internal fun preNormalize(rawGenre: String): String =
    rawGenre
        .replace(DRUM_AND_BASS_REGEX, "Drum'n'Bass")
        .replace(SINGER_SONGWRITER_REGEX, "Singer-Songwriter")
        .replace(TRIP_HOP_REGEX, "Triphop")
        .replace(HIP_HOP_REGEX, "Hiphop")
        .replace(DIGICORE_REGEX, "Digicore")
        .replace(DOWNTEMPO_REGEX, "Downtempo")
        .replace(INDIE_DANCE_REGEX, "Indiedance")

/**
 * Suffixes appended to genre names in listings ("Hip Hop Floor", "Pop Disco Floor"), stripped
 * before normalization. Longer suffixes first, so "Pop Disco Floor" strips to "Pop".
 */
private val NOISE_SUFFIXES = listOf("disco floor", "floor")

/**
 * Parses a raw genre string into a deduplicated list of canonical tag names: split on the
 * delimiters, noise suffixes stripped, looked up case-insensitively. A token matching nothing is
 * kept in title case, so an unseen genre is captured without a map change.
 *
 * @param logUnknown false for a genre the code declares, such as a house genre: its unknown token is no news on the cluster.
 * @return canonical genre tag names, empty when the input is null or blank.
 *
 * ```
 * normalizeGenre("Pop Punk, Indie, Karaoke")                     → ["Punk", "Indie", "Karaoke"]
 * normalizeGenre("Postpunk, Gothicrock, EBM und Synthpop etc.")  → ["Post-Punk", "Gothic Rock", "EBM", "Synthpop"]
 * normalizeGenre(null)                                           → []
 * ```
 */
fun normalizeGenre(
    rawGenre: String?,
    logUnknown: Boolean = true
): List<String> = splitMixedGenres(genreTokens(rawGenre).flatMap { token -> resolveGenre(token, logUnknown) }.distinct())

/**
 * The tokens of [rawGenre] that [normalizeGenre] drops because they name no genre ([looksLikeGenre]),
 * as the venue wrote them, less the ones [NON_GENRE_TOKENS] already names. The import flags them
 * for the data-quality worklist (#320). A listed word was judged when it was listed, so it is
 * dropped without a flag (#5030): flagging it put the same rows back on the worklist after every import.
 */
fun nonGenreTokens(rawGenre: String?): List<String> = genreTokens(rawGenre).filter { resolveGenreOrNull(it) == null && !it.isListedNonGenre }.distinct()

/** [rawGenre] split on the delimiters, with the noise suffixes stripped. */
private fun genreTokens(rawGenre: String?): List<String> {
    if (rawGenre.isNullOrBlank()) return emptyList()

    return preNormalize(rawGenre)
        .split(GENRE_DELIMITERS)
        .map { it.trim() }
        .filter { it.isNotBlank() }
        .map { stripNoise(it) }
        .filter { it.isNotBlank() }
        // Re-split after noise stripping — stripNoise may introduce new commas
        // (e.g. "EBM und Synthpop" → "EBM, Synthpop") — and strip each part again, so the
        // "Floor" before an "und" goes too ("Hip Hop Floor und Techno Floor").
        .flatMap { it.split(",") }
        .map { stripNoise(it.trim()) }
        .filter { it.isNotBlank() }
}

/**
 * Strips noise suffixes and filler words: "Hip Hop & Urban Disco Floor" to "Hip Hop & Urban",
 * trailing "etc.".
 */
private fun stripNoise(token: String): String {
    var cleaned =
        token
            .replace(TRAILING_ETC, "")
            .replace(SPACED_UND, ", ")
            .trim()

    for (suffix in NOISE_SUFFIXES) {
        if (cleaned.endsWith(suffix, ignoreCase = true)) {
            cleaned = cleaned.dropLast(suffix.length).trim()
        }
    }
    return cleaned
}

/** [resolveGenreOrNull], with a log line for a token that names no genre. */
private fun resolveGenre(
    token: String,
    logUnknown: Boolean
): List<String> = resolveGenreOrNull(token, logUnknown) ?: emptyList<String>().also { logger.info { "Dropping non-genre token '$token'" } }

/**
 * Resolves one cleaned token to canonical names, in order: direct synonym lookup; word-level
 * matching returning all matched genres ("Superheavy Funky Soul & Boogaloo" to ["Funk",
 * "Soul"]); else kept as a new genre only if it [looksLikeGenre]. Noise such as a lone letter or
 * a time ("from 8pm") returns an empty list. A token that is not a genre returns null.
 */
private fun resolveGenreOrNull(
    token: String,
    logUnknown: Boolean = true
): List<String>? {
    val lower = token.lowercase().trim()

    if (lower.length < 2) return emptyList()
    if (lower.startsWith("all kinds of")) {
        val genre =
            GENRE_SYNONYMS[
                lookupKey(
                    lower
                        .substringAfter("all kinds of")
                        .trim()
                        .split(" ")
                        .first()
                )
            ]
        return listOfNotNull(genre)
    }
    if (lower.startsWith("from ")) return emptyList()

    GENRE_SYNONYMS[lookupKey(lower)]?.let { return listOf(it) }

    val words = lower.split(WHITESPACE_RUN)
    val matched = words.mapNotNull { GENRE_SYNONYMS[lookupKey(it)] }.distinct()
    if (matched.isNotEmpty()) return matched

    // No synonym match: keep as a new genre only if it plausibly names one, so format labels never
    // leak into genre_tag. A dropped token still gives the genre a hyphen part names ("Jazz-Groove-Songs");
    // a kept compound such as "Synth-Wave" is not split, or it would become Synthpop.
    if (!looksLikeGenre(token)) {
        return words
            .flatMap { it.split('-') }
            .mapNotNull { GENRE_SYNONYMS[lookupKey(it)] }
            .distinct()
            .ifEmpty { null }
    }
    if (logUnknown) logger.info { "No synonym match for genre token '$token', using as-is" }
    val titleCased =
        token.split(" ").joinToString(" ") { word ->
            // Every hyphen part capitalized, the one subgenre spelling (#5592), and before the de-shout, so "dUBSTEP" is "Dubstep".
            word
                .split('-')
                .joinToString("-") { part -> part.replaceFirstChar { it.uppercaseChar() }.deshoutGenrePart() }
        }
    return listOf(titleCased)
}

/**
 * De-shouts one hyphen part of a genre word, so VOID Club's `TRANCE` is stored as `Trance` (#2924).
 * A part of [GENRE_ACRONYM_MAX_LEN] letters or fewer stays as written: EBM, NDH and the EBM of
 * `DARK-EBM` are acronyms far more often than shouted words.
 */
private fun String.deshoutGenrePart(): String = if (length <= GENRE_ACRONYM_MAX_LEN) this else deshoutWord()

private const val GENRE_ACRONYM_MAX_LEN = 3

/**
 * Heuristic gate for the [resolveGenre] fall-through. A token qualifies when it contains a
 * letter; is at most [MAX_GENRE_WORDS] words ("Noise", "Trip-Hop", "New Wave", where "Twenty
 * One Pilots Special" runs long); contains no [NON_GENRE_TOKENS] word; and does not itself
 * normalize to a [NON_GENRE_TOKENS] entry ("Open Air" to `openair`, "Release Party" to
 * `releaseparty`), which the per-word check misses.
 */
private fun looksLikeGenre(token: String): Boolean =
    token.trim().split(WHITESPACE_RUN).count { it.isNotBlank() } <= MAX_GENRE_WORDS && !token.isListedNonGenre && token.any { it.isLetter() }

/** True when the token or one of its words is a [NON_GENRE_TOKENS] key, by [lookupKey]. */
private val String.isListedNonGenre: Boolean
    get() = lookupKey(this) in NON_GENRE_TOKENS || split(WHITESPACE_RUN).any { lookupKey(it) in NON_GENRE_TOKENS }

/** Maximum word count for a fall-through token to still be treated as a genre name. */
private const val MAX_GENRE_WORDS = 2
