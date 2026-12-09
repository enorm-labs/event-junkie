package de.norm.events.genretag

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/**
 * Tests for [normalizeGenre] — the genre string normalization pipeline.
 *
 * Verifies synonym mapping, delimiter splitting, noise stripping,
 * deduplication, and fallback behavior for unknown genres.
 */
class GenreNormalizerTest {
    @Test
    fun `null input returns empty list`() {
        normalizeGenre(null).shouldBeEmpty()
    }

    @Test
    fun `blank input returns empty list`() {
        normalizeGenre("").shouldBeEmpty()
        normalizeGenre("   ").shouldBeEmpty()
    }

    @Test
    fun `single known genre maps to canonical name`() {
        normalizeGenre("Hip Hop").shouldContainExactly("Hip Hop")
        normalizeGenre("hip-hop").shouldContainExactly("Hip Hop")
        normalizeGenre("Rap").shouldContainExactly("Hip Hop")
    }

    @Test
    fun `the post-hardcore abbreviation is one tag with the spelled-out name`() {
        // Event 14562.
        normalizeGenre("Post-HC/Indie Rock").shouldContainExactlyInAnyOrder("Post-Hardcore", "Indie")
        normalizeGenre("post-hardcore").shouldContainExactly("Post-Hardcore")
    }

    @Test
    fun `an unknown shouted genre is stored de-shouted, and a short acronym is kept`() {
        normalizeGenre("TRANCE, HARDTECHNO, EBM").shouldContainExactly("Trance", "Hardtechno", "EBM")
        normalizeGenre("EARLY HARDCORE").shouldContainExactly("Early Hardcore")
        normalizeGenre("DARK-EBM").shouldContainExactly("Dark-EBM")
        normalizeGenre("ElectroClash").shouldContainExactly("Electroclash")
    }

    @Test
    fun `comma-separated genres are split and normalized`() {
        normalizeGenre("Pop Punk, Indie, Karaoke")
            .shouldContainExactlyInAnyOrder("Punk", "Indie", "Karaoke")
    }

    @Test
    fun `double-slash delimiter is handled`() {
        normalizeGenre("80s, 90s & 2000s Floor // Pop, Rock & Disco // Hip Hop & Urban Disco Floor // Karaoke Disco Floor")
            .shouldContainExactlyInAnyOrder("80s", "90s", "2000s", "Pop", "Rock", "Disco", "Hip Hop", "Karaoke")
    }

    @Test
    fun `ampersand delimiter splits correctly`() {
        normalizeGenre("80s, Disco & Hip Hop")
            .shouldContainExactlyInAnyOrder("80s", "Disco", "Hip Hop")
    }

    @Test
    fun `post-punk and gothic variants are normalized`() {
        normalizeGenre("Postpunk, Gothicrock, Darkwave, EBM und Synthpop etc.")
            .shouldContainExactlyInAnyOrder("Post-Punk", "Gothic Rock", "Darkwave", "EBM", "Synthpop")
    }

    @Test
    fun `alternative slash indie is normalized`() {
        normalizeGenre("Alternative / Indie")
            .shouldContainExactlyInAnyOrder("Alternative", "Indie")
    }

    @Test
    fun `indie variants map to Indie`() {
        normalizeGenre("Indie Pop").shouldContainExactly("Indie")
        normalizeGenre("Indie-Pop").shouldContainExactly("Indie")
        normalizeGenre("Indie Rock").shouldContainExactly("Indie")
    }

    @Test
    fun `jazz-fusion maps to Jazz`() {
        normalizeGenre("Jazz-Fusion").shouldContainExactly("Jazz")
    }

    @Test
    fun `reggae phrase is handled`() {
        val result = normalizeGenre("All kinds of Reggae - from then till now")
        result.shouldContainExactly("Reggae")
    }

    @Test
    fun `latin genres are normalized`() {
        normalizeGenre("Cumbia, Salsa, Latin Roots")
            .shouldContainExactly("Cumbia", "Salsa", "Latin")
    }

    @Test
    fun `electronic variants are normalized`() {
        normalizeGenre("Elektro-Fusion, House,Techno")
            .shouldContainExactlyInAnyOrder("Electronic", "House", "Techno")
    }

    @Test
    fun `new age is a genre in every spelling`() {
        isGenreLabel("new age") shouldBe true
        normalizeGenre("New Age, new-age, NEW AGE, Newage").shouldContainExactly("New Age")
    }

    @Test
    fun `duplicates are removed`() {
        normalizeGenre("Indie, Indie Rock, Indie Pop")
            .shouldContainExactly("Indie")
    }

    @Test
    fun `unknown genre is kept with title case`() {
        normalizeGenre("Noise")
            .shouldContainExactly("Noise")
    }

    @Test
    fun `descriptor labels are dropped while surrounding genres survive`() {
        // "Groove"/"Dirt"/"Progressive" are section labels a venue lists next to real
        // genres, not genres themselves — they must not leak as standalone tags.
        normalizeGenre("Funk, Soul, Groove").shouldContainExactlyInAnyOrder("Funk", "Soul")
        normalizeGenre("Dub, Grime, Bass, Dirt").shouldContainExactlyInAnyOrder("Dub", "Grime", "Bass")
        normalizeGenre("Jazz, Progressive, Fusion").shouldContainExactlyInAnyOrder("Jazz", "Fusion")
        // A compound built on the descriptor still resolves via the word-level synonym match.
        normalizeGenre("Progressive Rock").shouldContainExactly("Rock")
    }

    @Test
    fun `a bare Prog and the misspelt Goove are dropped like the descriptors they shorten and misspell (events 15827, 15835)`() {
        normalizeGenre("Prog, Trance").shouldContainExactly("Trance")
        normalizeGenre("Techno, Goove").shouldContainExactly("Techno")
        normalizeGenre("Prog Rock").shouldContainExactly("Prog-Rock")
        normalizeGenre("Prog House, Electro, Trance").shouldContainExactlyInAnyOrder("Progressive House", "Electro", "Trance")
        normalizeGenre("Hardgroove").shouldContainExactly("Hardgroove")
    }

    @Test
    fun `a mood, a vocal descriptor and a regional umbrella are dropped while the genres beside them survive`() {
        normalizeGenre("Hardwave, Night Drive").shouldContainExactly("Hardwave")
        normalizeGenre("House, Deep House, Tech house, funky vocals").shouldContainExactly("House")
        normalizeGenre("Techno / Melodic Techno / Deephouse").shouldContainExactlyInAnyOrder("Techno", "House")
        normalizeGenre("Dubby Deephouse").shouldContainExactly("House")
        normalizeGenre("Afrobeats, Amapiano, Dancehall, HipHop, UK Sounds, Soca")
            .shouldContainExactlyInAnyOrder("Afrobeats", "Amapiano", "Dancehall", "Hip Hop", "Soca")
        normalizeGenre("UK Garage").shouldContainExactly("UK Garage")
        normalizeGenre("Funk").shouldContainExactly("Funk")
        // Event 17214.
        normalizeGenre("Pop Anthems, Y2k, Brat Energy").shouldContainExactlyInAnyOrder("Pop", "2000s")
    }

    @Test
    fun `staging formats and framings are dropped rather than tagged as genres`() {
        // Audit T-4: these leaked into the genre-tag vocabulary from venues that file a staging
        // format in their genre field. `show`/`konzert` only veto the standalone word, so the
        // hyphenated compounds needed their own keys.
        normalizeGenre("Musik-Show").shouldBeEmpty()
        normalizeGenre("Musik-Kabarett").shouldBeEmpty()
        normalizeGenre("Comedy").shouldBeEmpty()
        normalizeGenre("Ballett").shouldBeEmpty()
        normalizeGenre("Tanz").shouldBeEmpty()
        normalizeGenre("Diskussion").shouldBeEmpty()
        normalizeGenre("Livepodcast").shouldBeEmpty()
        normalizeGenre("Kultur").shouldBeEmpty()
        normalizeGenre("Kunst").shouldBeEmpty()
        normalizeGenre("Tribute").shouldBeEmpty()
        normalizeGenre("Anime").shouldBeEmpty()
        normalizeGenre("Berlin").shouldBeEmpty()
    }

    // Audit T-10: Huxleys emits genres as de-slugified CSS classes, so the stylised spelling
    // arrives punctuation-free as "Kpop" while another venue writes "K-Pop" — two tag rows.
    @Test
    fun `folds the punctuation-stripped K-Pop spelling onto one tag`() {
        normalizeGenre("Kpop").shouldContainExactly("K-Pop")
        normalizeGenre("K-Pop").shouldContainExactly("K-Pop")
        normalizeGenre("k pop").shouldContainExactly("K-Pop")
    }

    // Huxleys' `event-tags-rb` loses the `&` in the slug (#4694).
    @Test
    fun `folds the slugged R&B spelling onto the R&B tag`() {
        normalizeGenre("Afrobeats, Rb").shouldContainExactly("Afrobeats", "R&B")
        normalizeGenre("Hip Hop, Rb, Trap").shouldContainExactly("Hip Hop", "R&B")
    }

    @Test
    fun `a word on the stop list is dropped without a flag, in any case and spelling`() {
        assertSoftly {
            listOf("Neuköllnical", "NEUKÖLLNICAL", "neuköllnical!", "Musik-Comedy", "Immersive Ausstellung").forEach {
                normalizeGenre(it).shouldBeEmpty()
                nonGenreTokens(it).shouldBeEmpty()
            }
        }
    }

    @Test
    fun `an unknown token is still flagged beside a listed word and a genre`() {
        normalizeGenre("Comedy, Techno, Lange Nacht der Museen").shouldContainExactly("Techno")
        nonGenreTokens("Comedy, Techno, Lange Nacht der Museen").shouldContainExactly("Lange Nacht der Museen")
        nonGenreTokens("").shouldBeEmpty()
        nonGenreTokens("  ").shouldBeEmpty()
    }

    @Test
    fun `nonGenreTokens names the dropped labels as written, and not the noise`() {
        nonGenreTokens("Lange Nacht der Museen, Techno").shouldContainExactly("Lange Nacht der Museen")
        nonGenreTokens("Lange Nacht der Museen, Soul, Lange Nacht der Museen").shouldContainExactly("Lange Nacht der Museen")
        nonGenreTokens("Berlin Techno").shouldBeEmpty()
        nonGenreTokens("from 22:00, x").shouldBeEmpty()
        nonGenreTokens(null).shouldBeEmpty()
    }

    @Test
    fun `the German and adjective House pairs give the tags the word match gives`() {
        normalizeGenre("Melodic House").shouldContainExactly("House")
        normalizeGenre("Organic House, Elektronische Musik").shouldContainExactly("House", "Electronic")
    }

    @Test
    fun `a real genre beside a dropped format still survives`() {
        // The stop-list must not swallow a label that also names a style.
        normalizeGenre("Berlin Techno").shouldContainExactly("Techno")
        normalizeGenre("Comedy, Soul").shouldContainExactly("Soul")
        normalizeGenre("Tribute, Rock").shouldContainExactly("Rock")
        normalizeGenre("house, community").shouldContainExactly("House")
    }

    @Test
    fun `hip hop soul rnb oldschool newschool`() {
        normalizeGenre("Hip Hop, Soul, RnB, Oldschool, Newschool")
            .shouldContainExactlyInAnyOrder("Hip Hop", "Soul", "R&B", "Old School", "New School")
    }

    @Test
    fun `world music variants`() {
        normalizeGenre("World Music, Indian, Urdu Rock")
            .shouldContainExactly("World Music")
    }

    @Test
    fun `single pop returns Pop`() {
        normalizeGenre("Pop").shouldContainExactly("Pop")
    }

    @Test
    fun `single rock returns Rock`() {
        normalizeGenre("Rock").shouldContainExactly("Rock")
    }

    @Test
    fun `funk and boogaloo compound label extracts matching genres`() {
        normalizeGenre("Superheavy Funky Soul & Boogaloo")
            .shouldContainExactlyInAnyOrder("Soul", "Funk")
    }

    @Test
    fun `new wave post punk are distinct`() {
        normalizeGenre("New Wave, Post Punk")
            .shouldContainExactlyInAnyOrder("New Wave", "Post-Punk")
    }

    @Test
    fun `metal is preserved`() {
        normalizeGenre("Metal").shouldContainExactly("Metal")
    }

    @Test
    fun `folk indie comma separated`() {
        normalizeGenre("Folk, Indie")
            .shouldContainExactlyInAnyOrder("Folk", "Indie")
    }

    @Test
    fun `electronica jazz trip-hop`() {
        normalizeGenre("Electronica, Jazz, Trip-Hop")
            .shouldContainExactlyInAnyOrder("Electronic", "Jazz", "Trip-Hop")
    }

    @Test
    fun `arbitrary casing and spacing variants resolve via normalized lookup key`() {
        // These exact spellings are not listed individually — they collapse to
        // the same normalized key (e.g. "hiphop", "postpunk") as the canonical entry.
        normalizeGenre("HIP HOP").shouldContainExactly("Hip Hop")
        normalizeGenre("Hip   Hop").shouldContainExactly("Hip Hop")
        normalizeGenre("POSTPUNK").shouldContainExactly("Post-Punk")
        normalizeGenre("Gothic-Rock").shouldContainExactly("Gothic Rock")
        normalizeGenre("Singer Songwriter").shouldContainExactly("Singer-Songwriter")
    }

    @Test
    fun `distinct new genres map to their own canonical tags`() {
        normalizeGenre("Blues").shouldContainExactly("Blues")
        normalizeGenre("Shoegaze").shouldContainExactly("Shoegaze")
        normalizeGenre("Emo").shouldContainExactly("Emo")
        normalizeGenre("Metalcore").shouldContainExactly("Metalcore")
        normalizeGenre("Melodic-Hardcore").shouldContainExactly("Melodic-Hardcore")
    }

    @Test
    fun `near-duplicate genres merge into existing canonical tags`() {
        normalizeGenre("Deutschpop").shouldContainExactly("Pop")
        normalizeGenre("Deutschrock").shouldContainExactly("Rock")
        normalizeGenre("Pop-Rock").shouldContainExactly("Rock")
        normalizeGenre("Trap").shouldContainExactly("Hip Hop")
    }

    @Test
    fun `non-genre event labels are dropped`() {
        // Cassiopeia reuses the genre field for event-format labels.
        normalizeGenre("Immersive Ausstellung").shouldBeEmpty()
        normalizeGenre("Release Party").shouldBeEmpty()
    }

    @Test
    fun `Festsaal event-format labels in the genre field are dropped`() {
        // Festsaal pushes event-kind / venue-type labels into its genre.title field.
        // "Open Air" and "Release Party" survive the per-word check (no single word is
        // stop-listed) but their normalized whole-token form is, so they still drop.
        normalizeGenre("LIVE PODCAST").shouldBeEmpty()
        normalizeGenre("Markt").shouldBeEmpty()
        normalizeGenre("Open Air").shouldBeEmpty()
    }

    @Test
    fun `unspaced slash alternatives are split so they don't fragment`() {
        // "Hip-Hop/Rap" (no spaces around the slash) must split to fold onto Hip Hop
        // rather than mint a distinct "Hip-Hop/Rap" tag.
        normalizeGenre("Hip-Hop/Rap").shouldContainExactly("Hip Hop")
        normalizeGenre("Techno/House")
            .shouldContainExactlyInAnyOrder("Techno", "House")
    }

    @Test
    fun `long freeform descriptors are dropped`() {
        // Too many words to plausibly be a genre name — leaks as a series label.
        normalizeGenre("Twenty One Pilots Special").shouldBeEmpty()
    }

    @Test
    fun `non-genre label mixed with a real genre keeps only the genre`() {
        normalizeGenre("Rock, Immersive Ausstellung")
            .shouldContainExactly("Rock")
        normalizeGenre("Twenty One Pilots Special, Pop")
            .shouldContainExactly("Pop")
    }

    @Test
    fun `standalone freeform fragments are dropped, and wave is kept as a genre`() {
        normalizeGenre("Beyond, Retro").shouldBeEmpty()
        normalizeGenre("Beyond, Retro, Wave").shouldContainExactly("Wave")
        nonGenreTokens("Beyond, Retro, Wave").shouldBeEmpty()
    }

    @Test
    fun `the bare word wave is the Wave tag in the family of the same name`() {
        normalizeGenre("wave").shouldContainExactly("Wave")
        normalizeGenre("new wave/postpunk, wave").shouldContainExactly("New Wave", "Post-Punk", "Wave")
        normalizeGenre("nndw/post-punk/wave").shouldContain("Wave")
        normalizeGenre("dream-pop/wave").shouldContain("Wave")
        genreFamily("wave") shouldBe GenreFamily.WAVE
    }

    @Test
    fun `the compound wave genres keep their own tags`() {
        normalizeGenre("Synth-Wave").shouldContainExactly("Synth-Wave")
        normalizeGenre("Hardwave").shouldContainExactly("Hardwave")
        normalizeGenre("New Wave").shouldContainExactly("New Wave")
        normalizeGenre("Darkwave").shouldContainExactly("Darkwave")
        normalizeGenre("Dark Wave").shouldContainExactly("Darkwave")
    }

    @Test
    fun `Kraut folds onto the Krautrock canonical tag`() {
        // The bare "Kraut" fragment must not fragment against its full "Krautrock" twin.
        normalizeGenre("Kraut").shouldContainExactly("Krautrock")
        normalizeGenre("Krautrock").shouldContainExactly("Krautrock")
        normalizeGenre("Kraut, ExperimentalRock, Electronica")
            .shouldContainExactlyInAnyOrder("Krautrock", "Rock", "Electronic")
    }

    @Test
    fun `Afrobeat folds onto the Afrobeats canonical tag`() {
        // Both spellings resolve to one tag, so "Afrobeat" and "Afrobeats" don't fragment.
        normalizeGenre("Afrobeat").shouldContainExactly("Afrobeats")
        normalizeGenre("HipHop, Afrobeat").shouldContainExactly("Hip Hop", "Afrobeats")
    }

    @Test
    fun `Drum and Bass spelling variants fold onto one canonical tag`() {
        // The name embeds a delimiter (" & ", "'n'"), so it must survive the split
        // and collapse to a single tag rather than fragmenting into "Drum" + "Bass".
        normalizeGenre("Drum'n'Bass").shouldContainExactly("Drum & Bass")
        normalizeGenre("Drum & Bass").shouldContainExactly("Drum & Bass")
        normalizeGenre("DnB").shouldContainExactly("Drum & Bass")
        normalizeGenre("DnB, UKG").shouldContainExactly("Drum & Bass", "UK Garage")
        normalizeGenre("D&B").shouldContainExactly("Drum & Bass")
        normalizeGenre("Techno, Drum & Bass, House")
            .shouldContainExactlyInAnyOrder("Techno", "Drum & Bass", "House")
    }

    @Test
    fun `Singer-Songwriter slash spelling folds onto one canonical tag`() {
        // "Singer-/Songwriter" embeds a "/" delimiter, so without the pre-pass it fragments
        // into the junk tags "Singer-" + "Songwriter"; it must resolve to one clean tag.
        normalizeGenre("Singer-/Songwriter").shouldContainExactly("Singer-Songwriter")
        normalizeGenre("Singer/Songwriter").shouldContainExactly("Singer-Songwriter")
        normalizeGenre("Singer-Songwriterin").shouldContainExactly("Singer-Songwriter")
        // Badehaus's typo on event 13245.
        normalizeGenre("Singer-Songwritter").shouldContainExactly("Singer-Songwriter")
        normalizeGenre("Singer-/Songwriter, Latin, Folk")
            .shouldContainExactlyInAnyOrder("Singer-Songwriter", "Latin", "Folk")
    }

    @Test
    fun `German Hip Hop maps to Hip Hop rather than being dropped`() {
        // A three-word label would fail the looksLikeGenre gate and be discarded; the
        // synonym entry recovers it as the canonical Hip Hop tag.
        normalizeGenre("German Hip Hop").shouldContainExactly("Hip Hop")
    }

    @Test
    fun `compound sub-genres fold into their parent tag`() {
        // camelCase / hyphenated sub-genres collapse to the head genre so they don't
        // fragment against their spaced twins from other venues.
        normalizeGenre("AfroHouse").shouldContainExactly("House")
        normalizeGenre("LatinHouse").shouldContainExactly("House")
        normalizeGenre("ElektroPop").shouldContainExactly("Pop")
        normalizeGenre("AltPop").shouldContainExactly("Pop")
        normalizeGenre("Queer-Pop").shouldContainExactly("Pop")
        normalizeGenre("NeoSoul").shouldContainExactly("Soul")
        normalizeGenre("IndieSoul").shouldContainExactly("Soul")
        normalizeGenre("AltRnB").shouldContainExactly("R&B")
        normalizeGenre("BluesRock").shouldContainExactly("Rock")
        normalizeGenre("ExperimentalRock").shouldContainExactly("Rock")
        normalizeGenre("Latin-Jazz").shouldContainExactly("Jazz")
        // Event 15933, Salin at Gretchen, had a tag of its own.
        normalizeGenre("AfroThaiFunk").shouldContainExactly("Funk")
        normalizeGenre("Global").shouldContainExactly("World Music")
    }

    @Test
    fun `Down Tempo and Downbeat map to Downtempo`() {
        normalizeGenre("Down Tempo").shouldContainExactly("Downtempo")
        normalizeGenre("Down Tempo Beats").shouldContainExactly("Downtempo")
        normalizeGenre("down-tempo").shouldContainExactly("Downtempo")
        normalizeGenre("Downtempo").shouldContainExactly("Downtempo")
        normalizeGenre("Downbeat").shouldContainExactly("Downtempo")
        normalizeGenre("Downbeat with Progressive Vibes").shouldContainExactly("Downtempo")
        normalizeGenre("Ambient, Down Tempo").shouldContainExactly("Ambient", "Downtempo")
        nonGenreTokens("Down Tempo Beats").shouldBeEmpty()
    }

    @Test
    fun `Deep Progressive maps to Progressive House while Progressive alone stays dropped`() {
        normalizeGenre("Deep Progressive").shouldContainExactly("Progressive House")
        nonGenreTokens("Deep Progressive").shouldBeEmpty()
        normalizeGenre("Progressive").shouldBeEmpty()
    }

    // Events 13801 and 13804: Schokoladen's hyphenated short forms.
    @Test
    fun `a misspelt genre lands on the genre it means`() {
        assertSoftly {
            normalizeGenre("Dicso").shouldContainExactly("Disco")
            normalizeGenre("Shoesgaze").shouldContainExactly("Shoegaze")
            normalizeGenre("Synthie").shouldContainExactly("Synthpop")
            normalizeGenre("R'n'r").shouldContainExactly("Rock'n'Roll")
        }
    }

    @Test
    fun `a format, a status or a place in the genre field is no genre`() {
        assertSoftly {
            listOf("Ausverkauft", "Buchpremiere", "Talkshow", "Märchen-Theater-Show", "Gespräch", "DJ Sets", "Leipzig", "Workshops").forEach {
                normalizeGenre(it).shouldBeEmpty()
                // Listed words, so dropped without a flag: flagging them sent BKA Theater's rows back to the worklist (#5030).
                nonGenreTokens(it).shouldBeEmpty()
            }
        }
    }

    @Test
    fun `a real style beside a format word still resolves`() {
        normalizeGenre("Techno, Ausverkauft").shouldContainExactly("Techno")
        normalizeGenre("Jazz Talk").shouldContainExactly("Jazz")
    }

    @Test
    fun `a canonical name written by a venue keeps its own tag`() {
        assertSoftly {
            normalizeGenre("Progressive House").shouldContainExactly("Progressive House")
            normalizeGenre("garage rock").shouldContainExactly("Garage-Rock")
            normalizeGenre("garage-rock").shouldContainExactly("Garage-Rock")
        }
    }

    @Test
    fun `strips the floor suffix on both sides of an und`() {
        assertSoftly {
            normalizeGenre("Hip Hop Floor und Techno Floor").shouldContainExactly("Hip Hop", "Techno")
            normalizeGenre("Floor und blues").shouldContainExactly("Blues")
        }
    }

    @Test
    fun `capitalizes an unknown genre before de-shouting it, so a second pass keeps it`() {
        assertSoftly {
            normalizeGenre("dUBSTEPPA").shouldContainExactly("Dubsteppa")
            normalizeGenre("Dubsteppa").shouldContainExactly("Dubsteppa")
        }
    }

    @Test
    fun `Goa and Goa Trance map to Goa, and the spaced hard styles fold onto their tags`() {
        normalizeGenre("Goa, Goa Trance").shouldContainExactly("Goa")
        normalizeGenre("Hard Trance, Hard Bounce").shouldContainExactly("Hardtrance", "Hardbounce")
        normalizeGenre("Hardtrance").shouldContainExactly("Hardtrance")
    }

    @Test
    fun `Progressive Psytrance maps to Psytrance`() {
        normalizeGenre("Progressive Psytrance").shouldContainExactly("Psytrance")
        nonGenreTokens("Progressive Psytrance").shouldBeEmpty()
    }

    @Test
    fun `genuinely distinct genres are still kept as their own tag`() {
        // Moderate folding must not swallow standalone genres that have no parent tag.
        normalizeGenre("Amapiano").shouldContainExactly("Amapiano")
        normalizeGenre("Grime").shouldContainExactly("Grime")
        normalizeGenre("Dub").shouldContainExactly("Dub")
    }

    @Test
    fun `or delimiter splits and drops the non-genre half`() {
        // "Tango or NonTango" previously fell through whole as one noisy tag.
        normalizeGenre("Tango or NonTango").shouldContainExactly("Tango")
    }

    @Test
    fun `punctuation and spacing variants fold into existing canonical tags`() {
        // Variants that previously fell through to as-is, creating duplicate tags
        // (e.g. "World" vs "World Music", "Singer Songwriter" vs "Singer-Songwriter").
        normalizeGenre("Electronic").shouldContainExactly("Electronic")
        normalizeGenre("Post-Punk").shouldContainExactly("Post-Punk")
        normalizeGenre("Singer Songwriter").shouldContainExactly("Singer-Songwriter")
        normalizeGenre("World").shouldContainExactly("World Music")
    }

    @Test
    fun `punk-rock spelling variants fold onto the Punk tag`() {
        // "PunkRock" and "Punk-Rock" previously fell through as two distinct as-is tags.
        normalizeGenre("PunkRock").shouldContainExactly("Punk")
        normalizeGenre("Punk-Rock").shouldContainExactly("Punk")
    }

    @Test
    fun `electropunk spelling variants fold onto one tag`() {
        // "Electropunk" (Festsaal) and "Elektro-punk" (Hole 44) previously fragmented.
        normalizeGenre("Electropunk").shouldContainExactly("Electropunk")
        normalizeGenre("EDM, elektro-punk").shouldContainExactly("EDM", "Electropunk")
    }

    @Test
    fun `multi-word German genres are kept rather than dropped by the word-count gate`() {
        // Hole 44 lists these; they are ≥2 words so the looksLikeGenre gate would drop them
        // without an explicit synonym.
        normalizeGenre("Neue Deutsche Welle").shouldContainExactly("NDW")
        normalizeGenre("Neue Deutsche Härte").shouldContainExactly("Neue Deutsche Härte")
    }

    @Test
    fun `formats found in genre_tag on staging are dropped`() {
        // The nine formats and two fragments #1309 found sitting in genre_tag as genres.
        listOf(
            "Ping Pong",
            "Tattoo",
            "Market",
            "Drag",
            "Burlesque",
            "Soli-Fest",
            "Kinderkonzert",
            "Jam Session",
            "Spoken Word",
            "Core",
            "BETON ARME"
        ).forEach { normalizeGenre(it).shouldBeEmpty() }
    }

    @Test
    fun `formats, audiences and split fragments found in genre_tag on production are dropped`() {
        listOf("Musical", "Queer", "Music", "Impro", "Underground", "Groovy", "Movement").forEach { normalizeGenre(it).shouldBeEmpty() }
        normalizeGenre("Drag-Show & Comedy").shouldBeEmpty()
        normalizeGenre("Boston/Garagerock").shouldContainExactly("Garage-Rock")
        normalizeGenre("rap, singer/solar-punk").shouldContainExactly("Hip Hop", "Punk")
        normalizeGenre("math & emotion, minimal & electro").shouldContainExactly("Math-Rock", "Minimal", "Electro")
        normalizeGenre("House & Movement").shouldContainExactly("House")
        nonGenreTokens("Musical, Queer, Drag-Show").shouldBeEmpty()
    }

    @Test
    fun `the one-off labels found on production after the stop-key pass are dropped or folded`() {
        normalizeGenre("Playing Ramones").shouldBeEmpty()
        normalizeGenre("Devils Music").shouldBeEmpty()
        normalizeGenre("indie-rock/post-punk, weirdo mutant punk, mmbrs milemarker").shouldContainExactly("Indie", "Post-Punk", "Punk")
        normalizeGenre("50`s Psycho").shouldContainExactly("Psychobilly")
    }

    @Test
    fun `the collage club's and the cabaret's words are dropped, and the styles beside them stay`() {
        normalizeGenre("art workshop, creative, social").shouldBeEmpty()
        normalizeGenre("Rock‘n’Roll Cabaret, Burlesque, Filth").shouldContainExactly("Rock'n'Roll")
        normalizeGenre("Drag, Whacking, DJs").shouldBeEmpty()
        normalizeGenre("Future Beats").shouldContainExactly("Future Beats")
    }

    @Test
    fun `the music veto keeps a style whose name ends in Music`() {
        normalizeGenre("World Music").shouldContainExactly("World Music")
        normalizeGenre("Brazilian Music").shouldContainExactly("Brazilian Music")
        normalizeGenre("Elektronische Musik").shouldContainExactly("Electronic")
    }

    @Test
    fun `a spelling pair folds onto one tag`() {
        listOf(
            "Dreampop" to "Dream-Pop",
            "Electropop" to "Electro-Pop",
            // KØPI, event 16922, and Privatclub, event 16944.
            "HC-Punk" to "Hardcore Punk",
            "Hardcore Punk" to "Hardcore",
            "SonicWaveArtPop" to "Art Pop",
            "Art Pop" to "Art-Pop",
            "Indie-Punk" to "IndiePunk",
            "Lofi" to "Lo Fi",
            "Power-Pop" to "Powerpop",
            "Street-Punk" to "Streetpunk",
            "Top40" to "Top 40"
        ).forEach { (first, second) -> normalizeGenre(first) shouldBe normalizeGenre(second) }
    }

    @Test
    fun `core vetoes the bare fragment only, never a compound genre`() {
        normalizeGenre("Metalcore").shouldContainExactly("Metalcore")
        normalizeGenre("Deathcore").shouldContainExactly("Deathcore")
        normalizeGenre("Hardcore").shouldContainExactly("Hardcore")
        normalizeGenre("Melodic-Hardcore").shouldContainExactly("Melodic-Hardcore")
    }

    @Test
    fun `Straight Edge Hardcore resolves to Hardcore while a bare Core stays dropped`() {
        normalizeGenre("Straight Edge Hardcore, Core").shouldContainExactly("Hardcore")
        nonGenreTokens("Straight Edge Hardcore, Core").shouldBeEmpty()
    }

    @Test
    fun `second spellings fold onto the tag that exists`() {
        normalizeGenre("Synthie-Pop").shouldContainExactly("Synthpop")
        normalizeGenre("Goth").shouldContainExactly("Gothic Rock")
        normalizeGenre("Gothic").shouldContainExactly("Gothic Rock")
        normalizeGenre("Dreamy Kuschelrock").shouldContainExactly("Rock")
        normalizeGenre("Acoustic-Guitar-Hasen-Liedermaching").shouldContainExactly("Singer-Songwriter")
        normalizeGenre("Liedermaching").shouldContainExactly("Singer-Songwriter")
    }

    @Test
    fun `a genre inside a long multi-word label still gives its tag`() {
        normalizeGenre("Party Schlager").shouldContainExactly("Schlager")
        normalizeGenre("Instrumental Trip Hop").shouldContainExactly("Trip-Hop")
        normalizeGenre("Nu Acoustic Jazz-Groove-Songs").shouldContainExactly("Jazz")
        normalizeGenre("1930s and 40s Swing Band").shouldContainExactly("Swing")
        normalizeGenre("von Rock´n´Roll bis Ska").shouldContainExactly("Rock'n'Roll", "Ska")
        normalizeGenre("Art-Pop, Digi Core").shouldContainExactly("Art-Pop", "Digicore")
    }

    @Test
    fun `a spaced hip hop inside a longer label gives Hip Hop (#5054)`() {
        normalizeGenre("Instrumental Hip Hop & Trip Hop").shouldContainExactly("Hip Hop", "Trip-Hop")
        nonGenreTokens("Instrumental Hip Hop & Trip Hop").shouldBeEmpty()
        normalizeGenre("Alternative Hip Hop").shouldContainExactly("Alternative", "Hip Hop")
        normalizeGenre("Instrumental hip  hop").shouldContainExactly("Hip Hop")
    }

    @Test
    fun `every spelling of hip hop is one tag`() {
        listOf("Hip Hop", "Hip-Hop", "HipHop", "hip  hop", "HIP HOP").forEach { normalizeGenre(it).shouldContainExactly("Hip Hop") }
    }

    @Test
    fun `a word that only contains hip or hop is not Hip Hop`() {
        normalizeGenre("Chip Hop").shouldContainExactly("Chip Hop")
        normalizeGenre("Hip Hopper").shouldContainExactly("Hip Hopper")
        normalizeGenre("Worship, Bebop").shouldContainExactly("Worship", "Bebop")
    }

    @Test
    fun `the labels around the new genres stay dropped`() {
        normalizeGenre("Party").shouldBeEmpty()
        normalizeGenre("Core").shouldBeEmpty()
        nonGenreTokens("Party Schlager, Party").shouldBeEmpty()
    }

    @Test
    fun `every Rock'n'Roll spelling folds onto one tag`() {
        listOf("RocknRoll", "Rock'n Roll", "Rock´n`Roll", "Pure Rock`n`Roll").forEach { normalizeGenre(it).shouldContainExactly("Rock'n'Roll") }
    }

    @Test
    fun `experimental is a genre word, and a compound keeps its own match`() {
        normalizeGenre("experimental singer, composer, multi-instrumentalist").filter(::isGenreLabel).shouldContainExactly("Experimental")
        normalizeGenre("Experimental Jazz").shouldContainExactly("Experimental", "Jazz")
        normalizeGenre("Experimental Hip Hop").shouldContainExactly("Hip Hop")
        normalizeGenre("Experimental-Pop").shouldContainExactly("Experimental-Pop")
        isGenreLabel("Experimental") shouldBe true
    }

    @Test
    fun `a hyphen part names a genre only when the whole token would be dropped`() {
        normalizeGenre("Synth-Wave").shouldContainExactly("Synth-Wave")
        normalizeGenre("Art-Pop").shouldContainExactly("Art-Pop")
        normalizeGenre("Groove-Songs").shouldContainExactly("Groove-Songs")
        normalizeGenre("Very Long Musik-Show").shouldBeEmpty()
    }

    @Test
    fun `contemporary art music labels are Classical, while the dance and the bare format stay dropped`() {
        normalizeGenre("Zeitgenössisches Konzert").shouldContainExactly("Classical")
        normalizeGenre("Alternative Pop, Global Sounds, Contemporary Vocal Music").shouldContain("Classical")
        normalizeGenre("Contemporary Vocal Music").shouldContainExactly("Classical")
        normalizeGenre("Zeitgenössischer Tanz").shouldBeEmpty()
        normalizeGenre("Konzert").shouldBeEmpty()
        nonGenreTokens("Zeitgenössisches Konzert, Zeitgenössischer Tanz").shouldBeEmpty()
    }
}
