package de.norm.events.artist

import de.norm.events.scraper.EventSource
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/**
 * The cases are drawn from real artist names seen across the venue importers,
 * where the same act appears ALL-CAPS on one site and mixed case on another.
 */
class ArtistNormalizerTest {
    @Test
    fun `de-shouts all-caps act names to a clean display form`() {
        assertSoftly {
            canonicalArtistName("GREEN LUNG") shouldBe "Green Lung"
            canonicalArtistName("NESS") shouldBe "Ness"
            canonicalArtistName("THE BUTLERS") shouldBe "The Butlers"
            canonicalArtistName("EL FLECHA NEGRA") shouldBe "El Flecha Negra"
        }
    }

    @Test
    fun `an ARTIST_SLUG_OVERRIDES entry gives a second act its own slug, in any letter case`() {
        assertSoftly {
            artistSlugFor("Göre") shouldBe "goere"
            artistSlugFor("GÖRE") shouldBe "goere"
            // The act that held the slug first keeps it.
            artistSlugFor("Gore") shouldBe "gore"
            artistSlugFor("moé", "maschinenhaus:-P4skis7gSwqEw2uywwZ") shouldBe "moe-2"
            artistSlugFor("MOÉ") shouldBe "moe-2"
            artistSlugFor("moe", "migas:moe") shouldBe "moe"
            artistSlugFor("MOE.", "gretchen:3635") shouldBe "moe"
            // A name without an entry slugs its canonical form, as before.
            artistSlugFor("OXO86") shouldBe "oxo-86"
        }
    }

    @Test
    fun `a source-scoped entry sends one source's billing of a shared name to its own slug`() {
        assertSoftly {
            artistSlugFor("MASCHINE", "admiralspalast:2026-10-24-maschine") shouldBe "maschine-2"
            // Another source, and the admin API with no source, keep the plain slug.
            artistSlugFor("Maschine", "derweissehase:2026-10-10-maschine") shouldBe "maschine"
            artistSlugFor("Maschine") shouldBe "maschine"
            // The scope is the prefix, not a substring of the event id.
            artistSlugFor("Maschine", "derweissehase:admiralspalast:1") shouldBe "maschine"
        }
    }

    @Test
    fun `OHM's V dot takes a slug of its own and the dark-wave act keeps v`() {
        assertSoftly {
            artistSlugFor("V.", "ohm:2026-09-24-la-casita") shouldBe "v-2"
            artistSlugFor("V.", "schokoladen:e20260904") shouldBe "v"
            artistSlugFor("V.") shouldBe "v"
            artistSlugFor("V", "lido:2026-12-26-she-past-away") shouldBe "v"
        }
    }

    @Test
    fun `VOID Club's Vero_ takes a slug of its own and the rapper keeps vero`() {
        assertSoftly {
            artistSlugFor("Vero_", "void_club:2026-09-25-5-years-animarum") shouldBe "vero-2"
            artistSlugFor("Vero", "aeden:2026-09-05-same-floor") shouldBe "vero"
            artistSlugFor("Vero_") shouldBe "vero"
        }
    }

    @Test
    fun `Huxleys' Wilco takes a slug of its own and the DJ keeps wilco`() {
        assertSoftly {
            artistSlugFor("WILCO", "huxleys:2027-06-26-wilco") shouldBe "wilco-2"
            artistSlugFor("Wilco", "tempodrom:wilco_2027-06-26_20") shouldBe "wilco-2"
            artistSlugFor("Wilco", "frannz:10100") shouldBe "wilco"
            artistSlugFor("Wilco") shouldBe "wilco"
        }
    }

    @Test
    fun `Crack Bellmer's Kiss is the DJ The Kiss and the band keeps kiss`() {
        assertSoftly {
            artistSlugFor("Kiss", "crack_bellmer:somewhere-to-belong-venus-x-korrupt-techno") shouldBe "the-kiss"
            artistSlugFor("KISS", "uber_arena:2027-05-01-kiss") shouldBe "kiss"
            artistSlugFor("Kiss") shouldBe "kiss"
            canonicalArtistName("Kiss") shouldBe "Kiss"
        }
    }

    @Test
    fun `Alte Kantine's Toxic and VOID Club's Dreadnought are the DJs and a namesake keeps the bare slug (#7954)`() {
        assertSoftly {
            artistSlugFor("toxic", "${EventSource.ALTE_KANTINE.sourceIdPrefix}2026-12-26") shouldBe "dj-toxic"
            artistSlugFor("TOXIC", "${EventSource.LIDO.sourceIdPrefix}toxic") shouldBe "toxic"
            artistSlugFor("toxic") shouldBe "toxic"
            artistSlugFor("DREADNOUGHT", "${EventSource.VOID_CLUB.sourceIdPrefix}2026-12-26") shouldBe "dj-dreadnought"
            artistSlugFor("Dreadnought", "${EventSource.LIDO.sourceIdPrefix}dreadnought") shouldBe "dreadnought"
            artistSlugFor("Vero_", "${EventSource.VOID_CLUB.sourceIdPrefix}2026-12-26") shouldBe "vero-2"
        }
    }

    @Test
    fun `Frannz's Bensh and Ritter Butzke's Zugzwang are the DJs and a namesake keeps the bare slug`() {
        assertSoftly {
            artistSlugFor("BENSH", "${EventSource.FRANNZ.sourceIdPrefix}10171") shouldBe "dj-bensh"
            artistSlugFor("DJ Bensh", "${EventSource.FRANNZ.sourceIdPrefix}10169") shouldBe "dj-bensh"
            artistSlugFor("BENSH", "${EventSource.LIDO.sourceIdPrefix}bensh") shouldBe "bensh"
            artistSlugFor("ZUGZWANG", "${EventSource.RITTER_BUTZKE.sourceIdPrefix}050227-BZZBZZTECHNOXRITTERBUTZKE") shouldBe "dj-zugzwang"
            artistSlugFor("Zugzwang", "${EventSource.LIDO.sourceIdPrefix}zugzwang") shouldBe "zugzwang"
        }
    }

    @Test
    fun `each club's DJ Boris takes its club's row and the band keeps boris (#6530)`() {
        assertSoftly {
            artistSlugFor("Boris", "${EventSource.BERGHAIN.sourceIdPrefix}12480") shouldBe "boris-berghain"
            artistSlugFor("BORIS", "${EventSource.DER_WEISSE_HASE.sourceIdPrefix}2026-12-19-damonenball") shouldBe "boris-weisser-hase"
            artistSlugFor("Boris", "${EventSource.DUNCKER.sourceIdPrefix}2026-12-15-dark-monday") shouldBe "boris-duncker"
            artistSlugFor("Boris", "${EventSource.GOLDEN_GATE.sourceIdPrefix}2026-12-18-creme-club-afterhour") shouldBe "boris-golden-gate"
            artistSlugFor("Boris", "${EventSource.BINUU.sourceIdPrefix}2026-10-30-boris") shouldBe "boris"
            artistSlugFor("Boris", "kantine_am_berghain:12481") shouldBe "boris"
            artistSlugFor("Boris") shouldBe "boris"
        }
    }

    @Test
    fun `Gretchen and Berghain bill the Metalheadz DJ Storm and the party DJ keeps dj-storm (#7977)`() {
        assertSoftly {
            artistSlugFor("DJ Storm", "${EventSource.GRETCHEN.sourceIdPrefix}3624") shouldBe "dj-storm-2"
            artistSlugFor("DJ STORM", "${EventSource.BERGHAIN.sourceIdPrefix}80802") shouldBe "dj-storm-2"
            artistSlugFor("DJ Storm", "${EventSource.MAXXIM.sourceIdPrefix}12508") shouldBe "dj-storm"
            artistSlugFor("DJ Storm", "${EventSource.MATRIX.sourceIdPrefix}1") shouldBe "dj-storm"
            artistSlugFor("DJ Storm") shouldBe "dj-storm"
            artistSlugFor("Boris", "${EventSource.BERGHAIN.sourceIdPrefix}12480") shouldBe "boris-berghain"
        }
    }

    @Test
    fun `Bi Nuu's MIKE takes mike-2 and Hole 44's MIKE dot keeps mike (event 20480)`() {
        assertSoftly {
            artistSlugFor("Mike", "${EventSource.BINUU.sourceIdPrefix}sfoahe68nmqdcms") shouldBe "mike-2"
            artistSlugFor("MIKE.", "hole44:2026-10-01-mike") shouldBe "mike"
            artistSlugFor("Mike") shouldBe "mike"
        }
    }

    @Test
    fun `Schokoladen's and Neue Zukunft's Spy take rows of their own and Duncker's DJ keeps spy (#7275)`() {
        assertSoftly {
            artistSlugFor("Spy", "${EventSource.SCHOKOLADEN.sourceIdPrefix}e20270115") shouldBe "spy-2"
            artistSlugFor("SPY", "${EventSource.NEUE_ZUKUNFT.sourceIdPrefix}0292de53-cc1a-4fc7-ad12-835cdd8b823c") shouldBe "spy-3"
            artistSlugFor("Spy", "${EventSource.DUNCKER.sourceIdPrefix}1903161600687863") shouldBe "spy"
            artistSlugFor("Spy") shouldBe "spy"
        }
    }

    @Test
    fun `every source scope is the sourceId prefix of a real source`() {
        val prefixes = EventSource.entries.map { it.sourceIdPrefix }.toSet()
        sourceScopedArtistSlugPrefixes.filterNot { it in prefixes }.shouldBeEmpty()
    }

    @Test
    fun `folds a backtick typed as an apostrophe`() {
        canonicalArtistName("Dingo`s Dream") shouldBe "Dingo's Dream"
    }

    @Test
    fun `drops invisible format characters`() {
        assertSoftly {
            canonicalArtistName("\u2060Miro Pajic") shouldBe "Miro Pajic"
            canonicalArtistName("\u2060\u2060C‘est Clerc") shouldBe "C‘est Clerc"
            canonicalArtistName("Some\u00ADAct\u200B") shouldBe "SomeAct"
        }
    }

    @Test
    fun `preserves intentional mixed casing`() {
        assertSoftly {
            canonicalArtistName("Green Lung") shouldBe "Green Lung"
            canonicalArtistName("GreyZone") shouldBe "GreyZone"
            canonicalArtistName("will.i.am") shouldBe "will.i.am"
            canonicalArtistName("El Flecha Negra") shouldBe "El Flecha Negra"
        }
    }

    @Test
    fun `keeps short all-caps tokens as acronyms`() {
        assertSoftly {
            canonicalArtistName("DJ KOZE") shouldBe "DJ Koze"
            canonicalArtistName("MC SOLAAR") shouldBe "MC Solaar"
            canonicalArtistName("UK SUBS") shouldBe "UK Subs"
            // Act names that are themselves initialisms.
            canonicalArtistName("FKJ") shouldBe "FKJ"
            canonicalArtistName("AZ") shouldBe "AZ"
            canonicalArtistName("DBG") shouldBe "DBG"
            // An initialism handle inside a multi-token name, where the standalone
            // short-initialism rule does not apply (Matrix bills "DJ JC & DJ GUS").
            canonicalArtistName("DJ JC") shouldBe "DJ JC"
            canonicalArtistName("JAXX TMS") shouldBe "Jaxx TMS"
            // Short all-caps tokens with digits are acronym-like too.
            canonicalArtistName("MC5") shouldBe "MC5"
            canonicalArtistName("UB40") shouldBe "UB40"
        }
    }

    @Test
    fun `keeps a standalone two-letter all-caps name verbatim rather than title-casing it`() {
        assertSoftly {
            // A single short all-caps name is an initialism/stylisation, not a shouted word.
            canonicalArtistName("JJ") shouldBe "JJ"
            canonicalArtistName("EV") shouldBe "EV"
            canonicalArtistName("YU") shouldBe "YU"
            canonicalArtistName("MØ") shouldBe "MØ"
            // Scoped to the whole name: a short word inside a multi-word name still de-shouts.
            canonicalArtistName("WARS OF ATTRITION") shouldBe "Wars Of Attrition"
            // Three-plus letters with a vowel stay a title-cased shouted word (accepted residual).
            canonicalArtistName("JUMI") shouldBe "Jumi"
        }
    }

    @Test
    fun `leaves stylised tokens with digits, dots or slashes untouched`() {
        assertSoftly {
            canonicalArtistName("AC/DC") shouldBe "AC/DC"
            canonicalArtistName("R.E.M.") shouldBe "R.E.M."
            canonicalArtistName("H2O") shouldBe "H2O"
            canonicalArtistName("HGICH.T") shouldBe "HGICH.T"
        }
    }

    @Test
    fun `de-shouts words with attached punctuation, keeping the punctuation in place`() {
        assertSoftly {
            // Possessives and contractions — the apostrophe must not freeze the word in caps.
            canonicalArtistName("MURPHY'S LAW") shouldBe "Murphy's Law"
            canonicalArtistName("FLAMIN' GROOVIES") shouldBe "Flamin' Groovies"
            // An Irish O' prefix keeps the capital after it (#2914).
            canonicalArtistName("LISA O'NEILL") shouldBe "Lisa O'Neill"
            // Trailing/leading punctuation, commas and parentheses.
            canonicalArtistName("AGATHA IS DEAD!") shouldBe "Agatha Is Dead!"
            canonicalArtistName("SICKBOYRARI (BLACK KRAY)") shouldBe "Sickboyrari (Black Kray)"
            canonicalArtistName("EARTH, WIND & FIRE") shouldBe "Earth, Wind & Fire"
        }
    }

    // Production minted `Lsd & The Search for God`, `Sdp & …`, `Ufo 361`, `$Ono$ Cliq` and
    // `Lexy & K-paul` from shouted billings (#1846).
    @Test
    fun `keeps an acronym, a stylised token and each part of a hyphenated name`() {
        assertSoftly {
            canonicalArtistName("LSD & The Search for God") shouldBe "LSD & The Search for God"
            canonicalArtistName("SDP & THE CAPITAL DANCE ORCHESTRA") shouldBe "SDP & The Capital Dance Orchestra"
            canonicalArtistName("UFO 361") shouldBe "UFO 361"
            canonicalArtistName("\$ONO\$ CLIQ") shouldBe "\$ONO\$ Cliq"
            canonicalArtistName("LEXY & K-PAUL") shouldBe "Lexy & K-Paul"
            canonicalArtistName("K-POP FOREVER!") shouldBe "K-Pop Forever!"
            canonicalArtistName("KING NO-ONE") shouldBe "King No-One"
            // Each part meets the acronym list on its own.
            canonicalArtistName("WILDCARD DJ-SLOT") shouldBe "Wildcard DJ-Slot"
            canonicalArtistName("RAFA-FX") shouldBe "Rafa-FX"
            // A digit still keeps the whole token as written.
            canonicalArtistName("BLINK-182") shouldBe "BLINK-182"
        }
    }

    // #2082: initialisms the acronym list lacked, a colon inside a token, a stylisation, and `$`.
    @Test
    fun `keeps the capitals the plausibility check found flattened`() {
        assertSoftly {
            canonicalArtistName("UVB") shouldBe "UVB"
            canonicalArtistName("Joe BRT") shouldBe "Joe BRT"
            canonicalArtistName("DJ TC (Blactro)") shouldBe "DJ TC (Blactro)"
            canonicalArtistName("FORMAT:B") shouldBe "Format:B"
            canonicalArtistName("CCOSMO") shouldBe "CCOSMO"
            canonicalArtistName("A\$AP Rocky") shouldBe "A\$AP Rocky"
            canonicalArtistName("DJ LITO BOLTON") shouldBe "DJ Lito Bolton"
        }
    }

    // Säälchen bills `MICHA`, and the artist writes it so (#3623).
    @Test
    fun `keeps MICHA in capitals however it is billed, and leaves a longer name alone`() {
        assertSoftly {
            canonicalArtistName("MICHA") shouldBe "MICHA"
            canonicalArtistName("Micha") shouldBe "MICHA"
            canonicalArtistName("micha") shouldBe "MICHA"
            canonicalArtistName("Micha Moor") shouldBe "Micha Moor"
            canonicalArtistName("MICHAEL") shouldBe "Michael"
            canonicalArtistName("Michael") shouldBe "Michael"
        }
    }

    // The Door bills `LINEUP: ABF, NOVCØ` in capitals, and the same duo as `ABF Brothers`.
    @Test
    fun `keeps ABF in capitals, alone or beside a word`() {
        assertSoftly {
            canonicalArtistName("ABF") shouldBe "ABF"
            canonicalArtistName("ABF BROTHERS") shouldBe "ABF Brothers"
            canonicalArtistName("ABF Brothers") shouldBe "ABF Brothers"
            artistSlugFor("ABF") shouldBe "abf"
        }
    }

    // silent green bills `Andrea Pensado + HMOT + bela`, Schokoladen `… + D'CO (…)` and `… + LVFT (…)`; each act is split off alone (#3641).
    @Test
    fun `keeps HMOT, D'CO and LVFT in capitals, alone or in a shouted billing`() {
        assertSoftly {
            canonicalArtistName("HMOT") shouldBe "HMOT"
            canonicalArtistName("D'CO") shouldBe "D'CO"
            canonicalArtistName("LVFT") shouldBe "LVFT"
            canonicalArtistName("HMOT LIVE") shouldBe "HMOT Live"
            // A spelling the venue styles itself is kept, as for every other entry.
            canonicalArtistName("Hmot") shouldBe "Hmot"
            // Soulcat's dub DJ `DCO` is another act, and still de-shouts to its own slug.
            canonicalArtistName("DCO") shouldBe "Dco"
            artistSlugFor("DCO") shouldBe "dco"
            artistSlugFor("D'CO") shouldBe "d-co"
        }
    }

    @Test
    fun `keeps FIL in capitals`() {
        canonicalArtistName("FIL") shouldBe "FIL"
        artistSlugFor("FIL") shouldBe "fil"
    }

    // Weekend billed `HB&P Soundsystem` (#3480) and The Door `ABF & Friends` (#3501), stored as `Hb&p …` and `Abf …` (#3507).
    @Test
    fun `keeps the initialisms of a billing that is not shouted`() {
        assertSoftly {
            canonicalArtistName("HB&P Soundsystem") shouldBe "HB&P Soundsystem"
            canonicalArtistName("ABF & Friends") shouldBe "ABF & Friends"
            canonicalArtistName("NVST b2b Ben Klock") shouldBe "NVST b2b Ben Klock"
            // A billing in capitals throughout is shouted, as before.
            canonicalArtistName("HB&P SOUNDSYSTEM") shouldBe "Hb&p Soundsystem"
            canonicalArtistName("NVST B2B BEN KLOCK") shouldBe "Nvst B2B Ben Klock"
            // Lowercase alone is not mixed case, so `b2b` does not stop a de-shout.
            canonicalArtistName("NVST b2b MUNA") shouldBe "Nvst b2b Muna"
            // `ß` has no capital in common use, so it does not make a billing mixed case.
            canonicalArtistName("GROßE FREIHEIT") shouldBe "GROßE Freiheit"
            // A Cyrillic billing in capitals de-shouts like a Latin one.
            canonicalArtistName("ВУИНДЛИЯ") shouldBe "Вуиндлия"
            // Two all-caps words side by side are a shouted name, also across a `&` (SO36, V089).
            canonicalArtistName("Kai & Funky von TON STEINE SCHERBEN") shouldBe "Kai & Funky von Ton Steine Scherben"
            canonicalArtistName("PÖBEL & GESOCKS Live") shouldBe "Pöbel & Gesocks Live"
            // A mixed-case word keeps its styling, even beside an acronym (Bergwerk-Club, #6506).
            canonicalArtistName("MC FLOW-matic") shouldBe "MC FLOW-matic"
            canonicalArtistName("BOW-tanic") shouldBe "BOW-tanic"
            // A long billing: each lone initialism stays, each shouted run de-shouts.
            canonicalArtistName("THE ORB & Friends Featuring KLF And MGMT With Special Guests DJ KOZE") shouldBe
                "The Orb & Friends Featuring KLF And MGMT With Special Guests DJ Koze"
        }
    }

    @Test
    fun `never strips a word from a band name`() {
        assertSoftly {
            // Words a promoter normalizer would strip are load-bearing in band names.
            canonicalArtistName("THE RECORDS") shouldBe "The Records"
            canonicalArtistName("ARCADE FIRE CONCERTS") shouldBe "Arcade Fire Concerts"
        }
    }

    @Test
    fun `normalizes surrounding and internal whitespace`() {
        canonicalArtistName("  GREEN   LUNG  ") shouldBe "Green Lung"
    }

    @Test
    fun `falls back to the trimmed input for blank names`() {
        canonicalArtistName("   ") shouldBe ""
    }

    // Audit T-10: the Berlin punk band is written "OXO86" by SO36 and "Oxo 86" by Huxleys. Its
    // digit keeps it out of the de-shouter (a stylised token), so the spellings never converged
    // and the act sat in two artist rows.
    @Test
    fun `folds a curated spelling variant onto one act`() {
        assertSoftly {
            canonicalArtistName("OXO86") shouldBe "Oxo 86"
            canonicalArtistName("Oxo 86") shouldBe "Oxo 86"
            canonicalArtistName("oxo86") shouldBe "Oxo 86"
        }
    }

    @Test
    fun `completes a surname the Waldbühne bills alone`() {
        assertSoftly {
            canonicalArtistName("MAFFAY") shouldBe "Peter Maffay"
            canonicalArtistName("OERDING") shouldBe "Johannes Oerding"
            canonicalArtistName("Peter Maffay") shouldBe "Peter Maffay"
        }
    }

    @Test
    fun `does not fold two acts that merely share a normalized key`() {
        // "Paul K" is a DJ billed at Ritter Butzke, "Paulk" a live act at Badehaus — same letters,
        // different acts. Only a curated entry may merge artists, and there is none for these.
        assertSoftly {
            canonicalArtistName("Paul K") shouldBe "Paul K"
            canonicalArtistName("Paulk") shouldBe "Paulk"
        }
    }

    @Test
    fun `folds the duplicates the artist cleanup confirmed onto one spelling`() {
        assertSoftly {
            canonicalArtistName("DJ Buttchin") shouldBe "Buttchin"
            canonicalArtistName("DJ Don Rogall") shouldBe "Don Rogall"
            canonicalArtistName("DJ BEN WASHINGTON") shouldBe "Ben Washington"
            canonicalArtistName("sterni") shouldBe "Sterni"
            canonicalArtistName("Bluesky") shouldBe "Blue Sky"
            canonicalArtistName("TraumaMia") shouldBe "Trauma Mia"
            canonicalArtistName("Uppercuts") shouldBe "The Uppercuts"
            canonicalArtistName("The Uppercuts") shouldBe "The Uppercuts"
            canonicalArtistName("Dark Tenor") shouldBe "The Dark Tenor"
            canonicalArtistName("MAKARA MARCEL") shouldBe "Makara"
            canonicalArtistName("MAKARA") shouldBe "Makara"
            canonicalArtistName("Trust The Girl") shouldBe "DJ Trust.The.Girl"
            canonicalArtistName("Little A") shouldBe "DJ Little A"
            canonicalArtistName("DJ little a") shouldBe "DJ Little A"
            canonicalArtistName("Schmolli") shouldBe "DJ Schmolli"
            canonicalArtistName("DJ Schmolli") shouldBe "DJ Schmolli"
            canonicalArtistName("Plattenpia") shouldBe "Platten Pia"
            canonicalArtistName("DEAN is HOME") shouldBe "DEANisHOME"
            canonicalArtistName("Djoy") shouldBe "D'Joy"
            canonicalArtistName("KJ.11 (Knallspiel Belgium)") shouldBe "KJ.11"
            canonicalArtistName("DeeNoeRee") shouldBe "DJ DeeNoeRee"
            canonicalArtistName("DJ BOW-tanic") shouldBe "BOW-tanic"
            canonicalArtistName("DJ Fuckshimself") shouldBe "DJ Fucks Himself"
            canonicalArtistName("DJ Fucks Himself") shouldBe "DJ Fucks Himself"
            canonicalArtistName("Sundara") shouldBe "Sun Dara"
            canonicalArtistName("Zicke Kuh") shouldBe "Zickekuh"
            canonicalArtistName("Peeling Flesh") shouldBe "PeelingFlesh"
            canonicalArtistName("Neo Beo") shouldBe "NeoBeo"
            canonicalArtistName("BonjourBen") shouldBe "Bonjour Ben"
            canonicalArtistName("Fat Lip") shouldBe "fatlip"
            canonicalArtistName("FATLIP") shouldBe "fatlip"
            canonicalArtistName("The Time Rag Department") shouldBe "Time Rag Department"
            canonicalArtistName("Time Rag Department") shouldBe "Time Rag Department"
            canonicalArtistName("Future Moon") shouldBe "Futuremoon"
            // A bare name every venue could bill gets no correction (V392): these twins merge only in the migration.
            canonicalArtistName("toxic") shouldBe "toxic"
            canonicalArtistName("Dreadnought") shouldBe "Dreadnought"
            canonicalArtistName("ANKE HACHFELD (Mila Mar)") shouldBe "Anke Hachfeld"
            // Different acts that share a key stay apart.
            canonicalArtistName("DJ Gus") shouldBe "DJ Gus"
            canonicalArtistName("K-Lone") shouldBe "K-Lone"
        }
    }

    // Bar Tausend's `CCTV`, Gretchen's `SML`, SO36's `TZK`, ufaFabrik's `BTMK` and Kesselhaus's `TMBM` were stored title-cased.
    @Test
    fun `keeps a one-word name of up to five capitals without a vowel`() {
        assertSoftly {
            canonicalArtistName("CCTV") shouldBe "CCTV"
            canonicalArtistName("SML") shouldBe "SML"
            canonicalArtistName("TZK") shouldBe "TZK"
            canonicalArtistName("BTMK") shouldBe "BTMK"
            canonicalArtistName("TMBM") shouldBe "TMBM"
            canonicalArtistName("LMP") shouldBe "LMP"
            // A name with a vowel, or of more words, still de-shouts.
            canonicalArtistName("ASH") shouldBe "Ash"
            canonicalArtistName("CCTV LIVE") shouldBe "Cctv Live"
            canonicalArtistName("WARS OF ATTRITION") shouldBe "Wars Of Attrition"
            // A spelling the venue styles itself is kept.
            canonicalArtistName("Kwsk") shouldBe "Kwsk"
            artistSlugFor("CCTV") shouldBe "cctv"
        }
    }

    // Astra bills `BIGA*RANX`, and its prose writes `Biga*Ranx`.
    @Test
    fun `de-shouts each part of a name a star joins`() {
        canonicalArtistName("BIGA*RANX") shouldBe "Biga*Ranx"
        artistSlugFor("BIGA*RANX") shouldBe "biga-ranx"
    }

    // Names #4440 would copy onto a shouted title (/artist-cleanup).
    @Test
    fun `writes the capitals and spellings the acts use themselves`() {
        assertSoftly {
            canonicalArtistName("MUNA") shouldBe "MUNA"
            canonicalArtistName("Muna") shouldBe "MUNA"
            canonicalArtistName("RØRY") shouldBe "RØRY"
            canonicalArtistName("TÄRA") shouldBe "TÄRA"
            canonicalArtistName("SIND") shouldBe "SIND"
            canonicalArtistName("WHAT") shouldBe "WHAT"
            canonicalArtistName("DOSIS") shouldBe "DOSIS"
            canonicalArtistName("MR. HURLEY UND DIE PULVERAFFEN") shouldBe "Mr. Hurley & Die Pulveraffen"
            canonicalArtistName("D*B*S") shouldBe "DxBxSx"
            canonicalArtistName("JULIAN TSF") shouldBe "Julian TSF"
            canonicalArtistName("Z@P") shouldBe "Z@P"
            canonicalArtistName("FUNK@DELIC") shouldBe "Funk@delic"
            canonicalArtistName("D*B*S*") shouldBe "DxBxSx"
            canonicalArtistName("TOKTOK VS. SOFFY O") shouldBe "Toktok vs. Soffy O."
            // The word stays a word inside a longer name.
            canonicalArtistName("SIND WIR SCHON DA") shouldBe "Sind Wir Schon Da"
            canonicalArtistName("NICK CAVE") shouldBe "Nick Cave"
            artistSlugFor("RØRY") shouldBe "rory"
            artistSlugFor("TÄRA") shouldBe "tara"
        }
    }

    @Test
    fun `folds the merges the operator confirmed onto the survivor`() {
        assertSoftly {
            artistSlugFor("DonTom") shouldBe "don-tom"
            artistSlugFor("Lady Bird") shouldBe "ladybird"
            artistSlugFor("DJ M.o.E") shouldBe "m-o-e"
            artistSlugFor("Django Reinhardt Orchestra") shouldBe "the-django-reinhardt-orchestra"
            artistSlugFor("Rave d Amor") shouldBe "rave-d-amor"
            // moe., the US jam band, keeps its own row.
            artistSlugFor("moe.") shouldBe "moe"
        }
    }

    @Test
    fun `folds the V225 merges onto the survivor and leaves the two kept pairs apart`() {
        assertSoftly {
            artistSlugFor("DJ Oberst Panizza") shouldBe "oberst-panizza"
            artistSlugFor("DJ JONAS POPPE") shouldBe "jonas-poppe"
            artistSlugFor("DJ gina d’orio") shouldBe "gina-d-orio"
            artistSlugFor("DJ Lars Vegas") shouldBe "lars-vegas"
            canonicalArtistName("DJ Manu Beatz") shouldBe "Manu Beatz"
            canonicalArtistName("MANU BEATZ") shouldBe "Manu Beatz"
            artistSlugFor("DJ Miss Parker") shouldBe "miss-parker"
            artistSlugFor("DJ Testbild") shouldBe "testbild"
            canonicalArtistName("Muffcase") shouldBe "Muff Case"
            canonicalArtistName("LUSHLAB") shouldBe "Lush Lab"
            canonicalArtistName("Traum Trax") shouldBe "TraumTrax"
            canonicalArtistName("RifRaf") shouldBe "Rif Raf"
            // No shared rule strips `DJ `, so the pairs the operator kept apart stay two rows.
            artistSlugFor("DJ Rokit") shouldBe "dj-rokit"
            artistSlugFor("DJ PayPaul") shouldBe "dj-paypaul"
        }
    }

    @Test
    fun `folds the V229 merges onto the survivor and leaves another DJ alone`() {
        assertSoftly {
            canonicalArtistName("DJ Louie Wray") shouldBe "Louie Wray"
            canonicalArtistName("Panamamama") shouldBe "Panama Mama"
            artistSlugFor("DJ Louie Wray") shouldBe "louie-wray"
            artistSlugFor("Panamamama") shouldBe "panama-mama"
            // Wild at Heart's other DJ on the same line keeps the prefix that tells him apart.
            artistSlugFor("DJ Peter") shouldBe "dj-peter"
        }
    }

    @Test
    fun `folds the V244 merges onto the survivor and keeps the pair the operator kept apart`() {
        assertSoftly {
            artistSlugFor("DJ DefJam") shouldBe "defjam"
            artistSlugFor("DJ Bat") shouldBe "bat"
            artistSlugFor("DJ Selekta Mik") shouldBe "selekta-mik"
            artistSlugFor("DJ Angelic Sintesis") shouldBe "angelic-sintesis"
            artistSlugFor("DJ Hauke_Pauke") shouldBe "dj-haukepauke"
            artistSlugFor("RabbiGreen") shouldBe "rabbi-green"
            canonicalArtistName("DJ High Score") shouldBe "High Score"
            canonicalArtistName("Rabbi Green") shouldBe "Rabbi Green"
            artistSlugFor("Dj Rokit") shouldBe "dj-rokit"
        }
    }

    @Test
    fun `folds the V279 merges onto the survivor and keeps a DJ apart from the act of the same name`() {
        assertSoftly {
            artistSlugFor("DJ Hey, my Commander") shouldBe "hey-my-commander"
            artistSlugFor("DJ Stan") shouldBe "stan"
            artistSlugFor("DJ Mig") shouldBe "mig"
            artistSlugFor("DJ Isamel Nagera") shouldBe "isamel-nagera"
            artistSlugFor("DJ Onef") shouldBe "dj-one-f"
            artistSlugFor("DJ Barox") shouldBe "barox"
            artistSlugFor("young oldmann") shouldBe "youngoldmann"
            artistSlugFor("Ellie Phunk") shouldBe "elliephunk"
            artistSlugFor("Dj Volvox") shouldBe "volvox"
            artistSlugFor("DJ Mala") shouldBe "dj-mala"
            artistSlugFor("DJ Spy") shouldBe "dj-spy"
        }
    }

    @Test
    fun `folds the V286 merges onto the survivor and keeps the DJ the operator kept apart`() {
        assertSoftly {
            canonicalArtistName("Jugo Ürgens") shouldBe "Jugo Ürdens"
            canonicalArtistName("JUGO ÜRGENS") shouldBe "Jugo Ürdens"
            artistSlugFor("Jugo Ürgens") shouldBe "jugo-urdens"
            artistSlugFor("Jugo Ürdens") shouldBe "jugo-urdens"
            canonicalArtistName("Big Band Kameleon") shouldBe "Bigband Kameleon"
            artistSlugFor("BIG BAND KAMELEON") shouldBe "bigband-kameleon"
            canonicalArtistName("Satysfyre") shouldBe "Satys Fyre"
            artistSlugFor("Satysfyre") shouldBe "satys-fyre"
            artistSlugFor("DJ Amuze") shouldBe "dj-amuze"
        }
    }

    @Test
    fun `folds the V322 merges onto the survivor and keeps an act with other letters apart`() {
        assertSoftly {
            artistSlugFor("21 Vibez") shouldBe "21vibez"
            canonicalArtistName("21 Vibez") shouldBe "21Vibez"
            artistSlugFor("2f4R gone") shouldBe "2f4rgone"
            canonicalArtistName("2f4R gone") shouldBe "2F4RGONE"
            artistSlugFor("Amok 77") shouldBe "dj-amok77"
            artistSlugFor("DJ Amok77") shouldBe "dj-amok77"
            artistSlugFor("Jay Kosy") shouldBe "jaykosy"
            artistSlugFor("DJ Yum Yum") shouldBe "dj-yumyum"
            artistSlugFor("Rabibti áTable") shouldBe "rabibti-a-table"
            canonicalArtistName("Rabibti à table") shouldBe "Rabibti à table"
            artistSlugFor("Eleptic") shouldBe "e-leptic"
            canonicalArtistName("e.leptic") shouldBe "e.leptic"
            // Real acts one letter away keep their own rows.
            artistSlugFor("Amok") shouldBe "amok"
            artistSlugFor("Yum Yum") shouldBe "yum-yum"
            artistSlugFor("Epileptic") shouldBe "epileptic"
        }
    }

    @Test
    fun `folds Hafenbar's DJ UPEK onto the row with the full stops`() {
        assertSoftly {
            listOf("DJ UPEK", "DJ Upek", "DJ U.P.E.K", "DJ U.P.E.K.").forEach {
                canonicalArtistName(it) shouldBe "DJ U.P.E.K"
                artistSlugFor(it) shouldBe "dj-u-p-e-k"
            }
        }
    }

    @Test
    fun `folds the short spellings of Stephan Graf von Bothmer onto one row`() {
        assertSoftly {
            listOf("Stephan v. Bothmer", "Stephan Graf v. Bothmer", "Stephan Graf von Bothmer").forEach {
                canonicalArtistName(it) shouldBe "Stephan Graf von Bothmer"
                artistSlugFor(it) shouldBe "stephan-graf-von-bothmer"
            }
            canonicalArtistName("Stephan Bothmer") shouldBe "Stephan Bothmer"
        }
    }

    @Test
    fun `folds Zur Klappe's Pascal Voltaire onto the DJ's own spelling (event 22771)`() {
        listOf("Pascal Voltaire", "Pascale Voltaire").forEach { canonicalArtistName(it) shouldBe "Pascale Voltaire" }
    }

    @Test
    fun `folds the misspelled Vildjharta onto the band's own spelling`() {
        assertSoftly {
            listOf("Vildjharta", "VILDJHARTA", "Vildhjarta", "VILDHJARTA").forEach {
                canonicalArtistName(it) shouldBe "Vildhjarta"
                artistSlugFor(it) shouldBe "vildhjarta"
            }
        }
    }

    @Test
    fun `folds the barred Click Click onto the plain spelling and leaves ClickClickDecker alone (#7978)`() {
        assertSoftly {
            listOf("Click | Click", "CLICK | CLICK", "Click Click").forEach {
                canonicalArtistName(it) shouldBe "Click Click"
                artistSlugFor(it) shouldBe "click-click"
            }
            artistSlugFor("ClickClickDecker") shouldBe "clickclickdecker"
        }
    }

    // The lookup key keeps every letter, so a billing in another script never collapses onto a correction (#4611).
    @Test
    fun `keys a correction on every letter of the billing`() {
        assertSoftly {
            canonicalArtistName("τέσemfνπ") shouldBe "τέσemfνπ"
            canonicalArtistName("чwhatч") shouldBe "чwhatч"
            canonicalArtistName("Wħat") shouldBe "Wħat"
            // A combining accent is part of the letter it sits on, and is composed with it (#6175).
            canonicalArtistName("Wha\u0301t") shouldBe "Wh\u00E1t"
            // Punctuation and spacing still fold away.
            canonicalArtistName("E.M.F.") shouldBe "EMF"
            canonicalArtistName("Rø Ry") shouldBe "RØRY"
        }
    }
}
