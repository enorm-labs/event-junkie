package de.norm.events.promoter

import de.norm.events.scraper.hostingCrewsFromTitle
import de.norm.events.slug.SlugGenerator
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/**
 * The cases are drawn from real promoter names seen across the venue importers,
 * where the same promoter appears abbreviated on one site and with a full trading
 * name on another.
 */
class PromoterNormalizerTest {
    @Test
    fun `merges abbreviated and full trading-name variants of the same promoter`() {
        assertSoftly {
            // "Loft" reduces to a single word, then a NAME_CORRECTIONS entry pins the fuller
            // preferred brand name so every variant resolves to "Loft Concerts".
            canonicalPromoterName("LOFT") shouldBe "Loft Concerts"
            canonicalPromoterName("Loft Concerts") shouldBe "Loft Concerts"
            canonicalPromoterName("Loft Concert GmbH") shouldBe "Loft Concerts"
            canonicalPromoterName("Loft Concerts GmbH") shouldBe "Loft Concerts"
            canonicalPromoterName("UNDERCOVER") shouldBe "Undercover"
            canonicalPromoterName("Undercover GmbH") shouldBe "Undercover"
            // The stripped "Music" is restored by a correction entry, so the trading name is the
            // display form from every source (#1139).
            canonicalPromoterName("TRINITY") shouldBe "Trinity Music"
            canonicalPromoterName("Trinity Music") shouldBe "Trinity Music"
            canonicalPromoterName("Trinity Music GmbH") shouldBe "Trinity Music"
            canonicalPromoterName("Trinty") shouldBe "Trinity Music"
            // A leading descriptor is kept, and the slug-derived form folds onto it.
            canonicalPromoterName("Konzertbüro Schoneberg") shouldBe "Konzertbüro Schoneberg"
            canonicalPromoterName("Schoneberg") shouldBe "Konzertbüro Schoneberg"
            canonicalPromoterName("KONZERTBÜRO SCHONEBERG") shouldBe "Konzertbüro Schoneberg"
            canonicalPromoterName("LANDSTREICHER") shouldBe "Landstreicher Konzerte"
            canonicalPromoterName("Landstreicher Konzerte") shouldBe "Landstreicher Konzerte"
            canonicalPromoterName("Landstreicher Konzerte GmbH") shouldBe "Landstreicher Konzerte"
            canonicalPromoterName("Boese") shouldBe "Boese Live"
            canonicalPromoterName("Boese Live") shouldBe "Boese Live"
            // The radio station is spelled three ways across sources, and the spaced form
            // de-shouts to "Flux Fm"; all four share one key and fold onto its own casing.
            canonicalPromoterName("FluxFM") shouldBe "FluxFM"
            canonicalPromoterName("fluxfm") shouldBe "FluxFM"
            canonicalPromoterName("Flux FM") shouldBe "FluxFM"
            canonicalPromoterName("FLUXFM") shouldBe "FluxFM"
            // #5701: Frannz Club bills ByteFM by its domain.
            canonicalPromoterName("BYTE.FM") shouldBe "ByteFM"
            canonicalPromoterName("ByteFM") shouldBe "ByteFM"
            // #5995: Admiralspalast credits AEG Presents by its German arm.
            canonicalPromoterName("AEG Presents Germany") shouldBe "AEG Presents"
        }
    }

    @Test
    fun `folds a backtick typed as an apostrophe`() {
        canonicalPromoterName("Luv`n Musiq") shouldBe "Luv'n Musiq"
    }

    @Test
    fun `drops invisible format characters`() {
        canonicalPromoterName("\u2060Loooop\uFEFF") shouldBe "Loooop"
    }

    @Test
    fun `folds a backtick that stood beside a double quote`() {
        canonicalPromoterName("Rock`\"n Roll Club") shouldBe "Rock'n Roll Club"
    }

    @Test
    fun `de-shouts all-caps labels but preserves intentional mixed casing`() {
        assertSoftly {
            canonicalPromoterName("SIMPLY QUIZ") shouldBe "Simply Quiz"
            canonicalPromoterName("THE SWAG") shouldBe "The Swag"
            canonicalPromoterName("FANIA BRAVA") shouldBe "Fania Brava"
            // Mixed casing is a deliberate style choice — leave it alone.
            canonicalPromoterName("LassMaMachen") shouldBe "LassMaMachen"
            canonicalPromoterName("amSTARt") shouldBe "amSTARt"
        }
    }

    @Test
    fun `folds known typos and spelling variants onto their correct spelling`() {
        assertSoftly {
            canonicalPromoterName("Trinty") shouldBe "Trinity Music"
            canonicalPromoterName("TRINTY") shouldBe "Trinity Music"
            // The correction applies after descriptor-stripping and de-shouting.
            canonicalPromoterName("Trinty Music GmbH") shouldBe "Trinity Music"
            canonicalPromoterName("Radioactve") shouldBe "Radioactive"
            canonicalPromoterName("Radioactve Events") shouldBe "Radioactive"
            // The correctly spelled name resolves to the same canonical form.
            canonicalPromoterName("Trinity Music") shouldBe "Trinity Music"
        }
    }

    @Test
    fun `folds spacing and casing variants of the same name onto one spelling`() {
        // A single correction-map entry, keyed on the space-insensitive form, merges the first three; Insel's typo has its own.
        assertSoftly {
            listOf("All Rooms", "Allrooms", "ALLROOMS", "All Roooms").forEach { canonicalPromoterName(it) shouldBe "All Rooms" }
        }
    }

    @Test
    fun `does not strip a descriptor word that is not trailing`() {
        // "Concert" is load-bearing here (it's the promoter "Concert Concept"),
        // and only trailing descriptors are stripped, so the name is left intact.
        canonicalPromoterName("Concert Concept") shouldBe "Concert Concept"
    }

    @Test
    fun `folds the swapped credit Urban Spree writes onto Concert Concept`() {
        canonicalPromoterName("Concept Concert") shouldBe "Concert Concept"
    }

    @Test
    fun `strips a leading anniversary and keeps a number that is part of the name`() {
        assertSoftly {
            canonicalPromoterName("30 Jahre COSMIC WALKERS") shouldBe "Cosmic Walkers"
            canonicalPromoterName("25. Jahre Cosmic Walkers") shouldBe "Cosmic Walkers"
            canonicalPromoterName("10 years Cosmic Walkers") shouldBe "Cosmic Walkers"
            canonicalPromoterName("10 Years of Cosmic Walkers") shouldBe "Cosmic Walkers"
            canonicalPromoterName("36 Concerts") shouldBe "36 Concerts"
            canonicalPromoterName("11FREUNDE") shouldBe "11FREUNDE"
            canonicalPromoterName("20TOKENS") shouldBe "20TOKENS"
            canonicalPromoterName("30 Jahre") shouldBe "30 Jahre"
            canonicalPromoterName("Cosmic Walkers 30 Jahre") shouldBe "Cosmic Walkers 30 Jahre"
        }
    }

    @Test
    fun `credits Cosmic Walkers for the KitKat title that marks its anniversary`() {
        val crews = hostingCrewsFromTitle("The Mystic Rose meets EAT STATIC & 30 Jahre COSMIC WALKERS", setOf("KitKatClub"))
        crews.map(::canonicalPromoterName) shouldBe listOf("The Mystic Rose", "Eat Static", "Cosmic Walkers")
    }

    @Test
    fun `never strips a promoter down to nothing`() {
        assertSoftly {
            // A promoter named purely of descriptor words keeps its single word.
            canonicalPromoterName("Records") shouldBe "Records"
            canonicalPromoterName("Concerts") shouldBe "Concerts"
        }
    }

    @Test
    fun `keeps a trailing descriptor when the remaining name has no letters`() {
        // Stripping "Concerts" off "36 Concerts" would leave the bare number "36",
        // which is not a usable promoter name — so the descriptor is kept.
        assertSoftly {
            canonicalPromoterName("36 Concerts") shouldBe "36 Concerts"
            canonicalPromoterName("36 Concerts GmbH") shouldBe "36 Concerts"
            // A letter-bearing name still strips its trailing descriptor as before.
            canonicalPromoterName("Loft 36 Concerts") shouldBe "Loft 36"
        }
    }

    @Test
    fun `normalizes surrounding and internal whitespace`() {
        canonicalPromoterName("  Loft   Concerts  ") shouldBe "Loft Concerts"
    }

    @Test
    fun `strips a trailing parenthetical annotation before descriptor-stripping`() {
        assertSoftly {
            // The "(wf)" annotation shielded "GmbH" from the trailing-descriptor strip.
            canonicalPromoterName("MIND Enterprises GmbH (wf)") shouldBe "MIND Enterprises"
            canonicalPromoterName("Live Nation (GSA)") shouldBe "Live Nation"
        }
    }

    @Test
    fun `strips a parenthetical the descriptor strip uncovers, so the name folds whichever comes last`() {
        assertSoftly {
            canonicalPromoterName("MIND Enterprises (wf) GmbH") shouldBe "MIND Enterprises"
            canonicalPromoterName("Live Nation (GSA) –") shouldBe "Live Nation"
            canonicalPromoterName("Loft Gxhjfyw (Gsa)") shouldBe "Loft Gxhjfyw"
        }
    }

    @Test
    fun `keeps a parenthetical when it is all that names the promoter`() {
        assertSoftly {
            canonicalPromoterName("& (GSA) Music GmbH") shouldBe "& (Gsa)"
            canonicalPromoterName("& (Gsa)") shouldBe "& (Gsa)"
        }
    }

    @Test
    fun `flags bare generic labels as non-promoter names`() {
        assertSoftly {
            // Pure descriptor labels a source drops into the promoter slot — not real promoters.
            isNonPromoterName("Event.") shouldBe true
            isNonPromoterName("Konzert") shouldBe true
            isNonPromoterName("Concerts GmbH") shouldBe true
            isNonPromoterName("   ") shouldBe true
            // Anything with a distinctive word is a real promoter and kept.
            isNonPromoterName("Concert Concept") shouldBe false
            isNonPromoterName("Loft Concerts GmbH") shouldBe false
            isNonPromoterName("MIND Enterprises GmbH (wf)") shouldBe false
        }
    }

    // #1318: the rows a review found in the promoter slot that name no promoter.
    @Test
    fun `flags fragments and titles a source prints as the promoter`() {
        assertSoftly {
            // One or two letters, whatever the case.
            isNonPromoterName("Ar") shouldBe true
            isNonPromoterName("QU") shouldBe true
            // Three letters only by name: "KKT", "IBB" and "MCT" are promoters, and so were
            // "Itd" and "Mfp" once the whole credit was read (#1361).
            isNonPromoterName("Bum") shouldBe true
            isNonPromoterName("KKT") shouldBe false
            isNonPromoterName("IBB") shouldBe false
            isNonPromoterName("ITD Events") shouldBe false
            isNonPromoterName("MFP Concerts") shouldBe false
            // Named fragments, keyed without casing or punctuation, with or without a presenter verb.
            isNonPromoterName("Kneipenabend") shouldBe true
            isNonPromoterName("Sunday-Matinee") shouldBe true
            isNonPromoterName("Tag Der Klubkultur") shouldBe true
            isNonPromoterName("Peter Edel & www.stummfilmkonzerte.de") shouldBe true
            isNonPromoterName("Das forgotten female* composers") shouldBe true
            isNonPromoterName("Das forgotten female* composers präsentieren:") shouldBe true
            // Insel's capture keeps the legal form. A guard that reads the whole credit misses it, and the
            // next import mints the row V026 deleted (#1361, #2331).
            isNonPromoterName("Das forgotten female* composers e.V.") shouldBe true
            // Short real names stay.
            isNonPromoterName("Echo") shouldBe false
            isNonPromoterName("Join") shouldBe false
            isNonPromoterName("HB Music") shouldBe false
            isNonPromoterName("Zart") shouldBe false
        }
    }

    // Audit T-9: two Loge promoters kept the presenter verb they head their billings with.
    @Test
    fun `strips a trailing presenter verb`() {
        assertSoftly {
            canonicalPromoterName("porcupine records & little league shows prsnt:") shouldBe
                "porcupine records & little league shows"
            canonicalPromoterName("Geisburg Records prsnt:") shouldBe "Geisburg"
            canonicalPromoterName("Kaenguruh präsentiert") shouldBe "Känguruh Production"
        }
    }

    @Test
    fun `keeps Presents where it is part of the brand name`() {
        // "AEG Presents" is the company's actual trading name, not a verb — stripping it would
        // leave the bare "AEG".
        canonicalPromoterName("AEG Presents") shouldBe "AEG Presents"
    }

    @Test
    fun `keeps the capitals of a name that is not shouted as a whole`() {
        assertSoftly {
            canonicalPromoterName("HC Hainich Concerts GmbH") shouldBe "HC Hainich"
            canonicalPromoterName("WWF Ludwigsfelde e.V.") shouldBe "WWF Ludwigsfelde"
            canonicalPromoterName("LC Live-Concerts") shouldBe "LC Live-Concerts"
            canonicalPromoterName("MLB Mango") shouldBe "MLB Mango"
            canonicalPromoterName("MIND Enterprises") shouldBe "MIND Enterprises"
            canonicalPromoterName("Konzertbüro MAXIMAL Berlin") shouldBe "Konzertbüro MAXIMAL Berlin"
            // The whole name in capitals is still shouted, and the acronym list still applies.
            canonicalPromoterName("HC HAINICH CONCERTS GMBH") shouldBe "Hc Hainich"
            canonicalPromoterName("TV NOIR GmbH") shouldBe "TV Noir"
            // A shouted name whose initialism is pinned in the corrections map (#6664).
            canonicalPromoterName("HFMN CREW") shouldBe "HFMN Crew"
        }
    }

    // #304: the de-shout is the artist normalizer's, so its acronym list applies to promoters.
    @Test
    fun `keeps a genuine acronym in its capitals when de-shouting`() {
        assertSoftly {
            canonicalPromoterName("TV NOIR") shouldBe "TV Noir"
            canonicalPromoterName("TV Noir") shouldBe "TV Noir"
            canonicalPromoterName("BOSSA FM") shouldBe "Bossa FM"
            canonicalPromoterName("Bossa FM") shouldBe "Bossa FM"
            canonicalPromoterName("IHK Berlin") shouldBe "IHK Berlin"
            canonicalPromoterName("Root PGR GmbH") shouldBe "Root PGR"
            // Three letters and not on the list: in a shouted name nothing distinguishes it from a word.
            canonicalPromoterName("MIND ENTERPRISES") shouldBe "Mind Enterprises"
        }
    }

    @Test
    fun `keeps a trailing descriptor when the remaining name is a bare initialism`() {
        assertSoftly {
            // Stripping "Music" would leave "HB", and de-shouting that leaves "Hb": a display name
            // that no longer names anything. The descriptor stays, and the initialism keeps its
            // capitals.
            canonicalPromoterName("HB Music") shouldBe "HB Music"
            canonicalPromoterName("HB MUSIC") shouldBe "HB Music"
            canonicalPromoterName("HB Music GmbH") shouldBe "HB Music"
            canonicalPromoterName("HB") shouldBe "HB"
            // A short word in a shouted name is still a word.
            canonicalPromoterName("MY CONCERTS BERLIN") shouldBe "My Concerts Berlin"
        }
    }

    @Test
    fun `restores a trading name whose descriptor the strip took`() {
        assertSoftly {
            canonicalPromoterName("Schubert Music") shouldBe "Schubert Music"
            canonicalPromoterName("Schubert") shouldBe "Schubert Music"
            canonicalPromoterName("Bliss Music") shouldBe "Bliss Music"
            canonicalPromoterName("Bliss") shouldBe "Bliss Music"
        }
    }

    // #1361: a descriptor stays on a three-letter initialism, a legal form still comes off, and
    // the rows #1318 stored under the stripped word resolve to the whole name.
    @Test
    fun `keeps a descriptor on a short initialism and restores the credits the strip had reduced`() {
        assertSoftly {
            canonicalPromoterName("MFP Concerts") shouldBe "MFP Concerts"
            canonicalPromoterName("ITD Events") shouldBe "ITD Events"
            canonicalPromoterName("ACT agency") shouldBe "ACT Agency"
            canonicalPromoterName("KKT GmbH") shouldBe "KKT"
            canonicalPromoterName("Channel Music") shouldBe "Channel Music"
            canonicalPromoterName("Spirit Events") shouldBe "Spirit Events"
            canonicalPromoterName("LEASING&RENT OÜ") shouldBe "LEASING&RENT OÜ"
            canonicalPromoterName("Mfp") shouldBe "MFP Concerts"
            canonicalPromoterName("Itd") shouldBe "ITD Events"
            canonicalPromoterName("Act") shouldBe "ACT Agency"
            canonicalPromoterName("Leasing&rent") shouldBe "LEASING&RENT OÜ"
        }
    }

    // Badehaus event 12434: "Musik" is a stripped descriptor, but here it is part of the series' name.
    @Test
    fun `keeps Mehr Als Musik whole and restores the row the strip had reduced`() {
        assertSoftly {
            canonicalPromoterName("MEHR ALS MUSIK") shouldBe "Mehr Als Musik"
            canonicalPromoterName("Mehr Als") shouldBe "Mehr Als Musik"
        }
    }

    // #4516: Berghain prints "Eine Veranstaltung von Beyond Booking". "Booking" is a stripped descriptor, but here it
    // is part of the name. The pin touches this name alone: "Booking" still comes off any other credit.
    @Test
    fun `keeps Beyond Booking whole and restores the row the strip had reduced`() {
        assertSoftly {
            canonicalPromoterName("Beyond Booking") shouldBe "Beyond Booking"
            canonicalPromoterName("BEYOND BOOKING") shouldBe "Beyond Booking"
            canonicalPromoterName("Beyond Booking GmbH") shouldBe "Beyond Booking"
            canonicalPromoterName("Beyond") shouldBe "Beyond Booking"
            canonicalPromoterName("Nachtklang Booking") shouldBe "Nachtklang"
        }
    }

    // #4757: Admiralspalast credits "Soul Events". "Events" still comes off any other credit.
    @Test
    fun `keeps Soul Events whole and restores the row the strip had reduced`() {
        assertSoftly {
            canonicalPromoterName("Soul Events") shouldBe "Soul Events"
            canonicalPromoterName("SOUL EVENTS") shouldBe "Soul Events"
            canonicalPromoterName("Soul") shouldBe "Soul Events"
            canonicalPromoterName("Soulgigs") shouldBe "Soulgigs"
            canonicalPromoterName("Lime Events") shouldBe "Lime"
            SlugGenerator.slugify(canonicalPromoterName("Soul Events")) shouldBe "soul-events"
        }
    }

    // #4587: "management" is not a stripped descriptor, so the company credit keyed a second promoter.
    @Test
    fun `folds the Tränenpalast management company onto Tränenpalast`() {
        assertSoftly {
            canonicalPromoterName("tRÄNENpALAST management GmbH") shouldBe "Tränenpalast"
            canonicalPromoterName("tRÄNENpALAST management") shouldBe "Tränenpalast"
            canonicalPromoterName("Tränenpalast") shouldBe "Tränenpalast"
            SlugGenerator.slugify(canonicalPromoterName("tRÄNENpALAST management GmbH")) shouldBe "tranenpalast"
        }
    }

    // #5673: Waldbühne appends the foundation's legal name to the opera house.
    @Test
    fun `folds the Staatsoper foundation credit onto the opera house`() {
        assertSoftly {
            canonicalPromoterName("Staatsoper Unter den Linden - Stiftung Oper in Berlin") shouldBe "Staatsoper Unter den Linden"
            canonicalPromoterName("Staatsoper Unter den Linden") shouldBe "Staatsoper Unter den Linden"
            SlugGenerator.slugify(canonicalPromoterName("Staatsoper Unter den Linden - Stiftung Oper in Berlin")) shouldBe
                "staatsoper-unter-den-linden"
        }
    }

    // #4733: a misspelt and a shortened Schokoladen credit each keyed a second promoter.
    @Test
    fun `folds punkfimfest and psychberg onto the promoters they name`() {
        assertSoftly {
            listOf("punkfimfest", "punkfilmfest").forEach { canonicalPromoterName(it) shouldBe "punkfilmfest berlin" }
            canonicalPromoterName("Psychberg") shouldBe "psychberg affairs"
            canonicalPromoterName("psychberg affairs") shouldBe "psychberg affairs"
            SlugGenerator.slugify(canonicalPromoterName("punkfimfest")) shouldBe "punkfilmfest-berlin"
            SlugGenerator.slugify(canonicalPromoterName("psychberg")) shouldBe "psychberg-affairs"
        }
    }

    // #3577: the strip leaves one word that reads as a verb, so the name is pinned whole.
    @Test
    fun `keeps Join Live Events whole and restores the row the strip had reduced`() {
        assertSoftly {
            canonicalPromoterName("Join Live Events") shouldBe "Join Live Events"
            canonicalPromoterName("Join") shouldBe "Join Live Events"
            canonicalPromoterName("JOIN LIVE EVENTS GmbH") shouldBe "Join Live Events"
        }
    }

    // #2757: Tempodrom credits "B&C Productions GbR"; an "&"-joined initialism is one too.
    @Test
    fun `treats capitals joined by an ampersand as an initialism`() {
        assertSoftly {
            canonicalPromoterName("B&C Productions GbR") shouldBe "B&C Productions"
            canonicalPromoterName("B&C GbR") shouldBe "B&C"
            canonicalPromoterName("A&R Music") shouldBe "A&R Music"
            canonicalPromoterName("LEASING&RENT OÜ") shouldBe "LEASING&RENT OÜ"
        }
    }

    @Test
    fun `resolves Lido's Atoc Live credit to the company behind it`() {
        assertSoftly {
            canonicalPromoterName("Atoc Live") shouldBe "ATOC Soundlab"
            canonicalPromoterName("Atoc") shouldBe "ATOC Soundlab"
            canonicalPromoterName("ATOC Soundlab") shouldBe "ATOC Soundlab"
        }
    }

    @Test
    fun `drops the quotes and the conjunction a stripped legal name leaves behind`() {
        assertSoftly {
            canonicalPromoterName("„Aufgeigen.at“ Künstler und Veranstaltungs GmbH") shouldBe "Aufgeigen.at"
            canonicalPromoterName("Aufgeigen.at") shouldBe "Aufgeigen.at"
            canonicalPromoterName("\"Foo\" Konzert und Event GmbH") shouldBe "Foo"
            canonicalPromoterName("Rock and Roll Events") shouldBe "Rock and Roll"
            // A conjunction inside the name is not trailing, and stays.
            canonicalPromoterName("Kunst und Krawall") shouldBe "Kunst und Krawall"
        }
    }

    // #2653: a venue typo, one group's two companies, and two credits printed as a web address.
    @Test
    fun `folds the typo, duplicate and domain-only credits onto the promoter's own name`() {
        assertSoftly {
            canonicalPromoterName("Concetbüro Zahlmann GmbH") shouldBe "Concertbüro Zahlmann"
            canonicalPromoterName("Concertbüro Zahlmann GmbH") shouldBe "Concertbüro Zahlmann"
            canonicalPromoterName("Sonic Bomm") shouldBe "Sonic Boom"
            canonicalPromoterName("Sonic Boom") shouldBe "Sonic Boom"
            canonicalPromoterName("Heesen Konzerte GmbH") shouldBe "Heesen Konzerte"
            canonicalPromoterName("Heesen Media GmbH") shouldBe "Heesen Konzerte"
            canonicalPromoterName("Heesen") shouldBe "Heesen Konzerte"
            canonicalPromoterName("berlinmusiker.de") shouldBe "Berlinmusiker.de"
            canonicalPromoterName("www.dundj.berlin") shouldBe "Dan & Jensai"
            canonicalPromoterName("dundj.berlin") shouldBe "Dan & Jensai"
            canonicalPromoterName("www.Lcc-productions.com") shouldBe "LCC Productions"
            canonicalPromoterName("lcc-productions.com") shouldBe "LCC Productions"
            canonicalPromoterName("LCC Productions") shouldBe "LCC Productions"
            canonicalPromoterName("www.berlinkonzerte.de") shouldBe "New Berlin Konzerte"
            canonicalPromoterName("berlinkonzerte.de") shouldBe "New Berlin Konzerte"
            canonicalPromoterName("https://www.alberlin.com/") shouldBe "AL.Berlin"
            canonicalPromoterName("www.alberlin.com") shouldBe "AL.Berlin"
            canonicalPromoterName("alberlin.com") shouldBe "AL.Berlin"
            canonicalPromoterName("AL.Berlin") shouldBe "AL.Berlin"
            // A domain stays a name where it is the brand; only the curated entries change.
            canonicalPromoterName("Aufgeigen.at") shouldBe "Aufgeigen.at"
            canonicalPromoterName("therapi.live") shouldBe "therapi.live"
        }
    }

    @Test
    fun `refuses the metal-de media credit and keeps the credits beside it`() {
        assertSoftly {
            isNonPromoterName("Metal.de") shouldBe true
            isNonPromoterName("metal.de") shouldBe true
            isNonPromoterName("Metal Hammer") shouldBe false
            isNonPromoterName("berlinmusiker.de") shouldBe false
            isNonPromoterName("www.dundj.berlin") shouldBe false
        }
    }

    @Test
    fun `folds the twins and company forms the cleanup found onto one promoter`() {
        assertSoftly {
            canonicalPromoterName("d2mberlin") shouldBe "d2m berlin"
            canonicalPromoterName("d2m berlin") shouldBe "d2m berlin"
            canonicalPromoterName("crunchtapes") shouldBe "Crunch Tapes"
            canonicalPromoterName("Tingel Tangel") shouldBe "TingelTangel"
            canonicalPromoterName("Concert Concept Veranstaltungs-GmbH Berlin") shouldBe "Concert Concept"
            canonicalPromoterName("Concert Concept") shouldBe "Concert Concept"
            canonicalPromoterName("Entertain the World – Etw Management") shouldBe "Entertain the World"
            canonicalPromoterName("Kiezpoeten Habert, Bader-Iskraut, Völk GbR") shouldBe "Kiezpoeten"
        }
    }

    @Test
    fun `strips gGmbH, e K and the long Veranstaltungs- descriptors`() {
        assertSoftly {
            canonicalPromoterName("Bossa FM Veranstaltungsservice") shouldBe "Bossa FM"
            canonicalPromoterName("Bossa FM Veranstaltungsservice GmbH") shouldBe "Bossa FM"
            canonicalPromoterName("NXP Veranstaltungsbetriebs GmbH") shouldBe "NXP Veranstaltungsbetriebs"
            canonicalPromoterName("Nxp Veranstaltungsbetriebs") shouldBe "NXP Veranstaltungsbetriebs"
            canonicalPromoterName("Reset Production e.K.") shouldBe "Reset Production"
            canonicalPromoterName("Reset Production") shouldBe "Reset Production"
            canonicalPromoterName("Artist Production GmbH") shouldBe "Artist Production"
            canonicalPromoterName("Artist Production") shouldBe "Artist Production"
            // The word alone is corrected, not a longer name that holds it.
            canonicalPromoterName("All Artists GmbH") shouldBe "All Artists"
            canonicalPromoterName("Echo Vision Artist Management") shouldBe "Echo Vision Artist Management"
            canonicalPromoterName("Rundfunk-Orchester und -Chöre gGmbH Berlin") shouldBe "Rundfunk-Orchester und -Chöre"
            canonicalPromoterName("Rundfunk-Orchester und -Chöre gGmbH") shouldBe "Rundfunk-Orchester und -Chöre"
            canonicalPromoterName("Konzertbüro Schonberg") shouldBe "Konzertbüro Schoneberg"
            // A word that only ends in the letters of a legal form keeps them.
            canonicalPromoterName("Tarek") shouldBe "Tarek"
            canonicalPromoterName("Mystiek") shouldBe "Mystiek"
            canonicalPromoterName("AEG Presents") shouldBe "AEG Presents"
        }
    }

    @Test
    fun `restores the promoter behind what the strip leaves of a company credit`() {
        assertSoftly {
            canonicalPromoterName("MB – Konzerte GmbH") shouldBe "MB Konzerte"
            canonicalPromoterName("MB Konzerte") shouldBe "MB Konzerte"
            canonicalPromoterName("Berlin Konzerte") shouldBe "New Berlin Konzerte"
            canonicalPromoterName("Capital Music") shouldBe "Capital Music"
            canonicalPromoterName("Capitale") shouldBe "Capitale"
            canonicalPromoterName("Bossa FM") shouldBe "Bossa FM"
            canonicalPromoterName("Bossa") shouldBe "Bossa FM"
            canonicalPromoterName("COMO ESTA WALLY PRODUCCIONES Y MANAGEMENT SL") shouldBe "Como Esta Wally"
            canonicalPromoterName("so36") shouldBe "SO36"
            canonicalPromoterName("Berlin Pop Nights") shouldBe "Berlin Pop Nights"
        }
    }

    @Test
    fun `refuses the parties, hosts and people the second cleanup found`() {
        assertSoftly {
            isNonPromoterName("ATR Party Berlin") shouldBe true
            isNonPromoterName("GIRLS TOWN") shouldBe true
            isNonPromoterName("Girls Town Party") shouldBe true
            isNonPromoterName("THD Impro - Twinkies, Ho Hos & Ding Dongs") shouldBe true
            isNonPromoterName("Inge Borg & Gisela Sommer") shouldBe true
            isNonPromoterName("Maria Botelho, Hugo Sousa") shouldBe true
            isNonPromoterName("Berlin Pop Nights") shouldBe false
            isNonPromoterName("Afro Haus") shouldBe false
        }
    }

    @Test
    fun `refuses party names, a performer and a comedy night as promoters`() {
        assertSoftly {
            isNonPromoterName("Dirty Dancing Party") shouldBe true
            isNonPromoterName("Fandom Night") shouldBe true
            isNonPromoterName("Piano Man - Thomas Bötig") shouldBe true
            isNonPromoterName("Adults Only Comedy by Anna Beros") shouldBe true
            isNonPromoterName("Process Party - Effetto Notte") shouldBe true
            isNonPromoterName("Simply Quiz") shouldBe false
        }
    }

    @Test
    fun `splits a cooperation credit into its organiser and its partner whether or not a side is stored (#7152)`() {
        val split = { raw: String -> splitCoBilledPromoter(raw) { false } }
        assertSoftly {
            split("Stadt Ludwigsfelde in Kooperation mit Pro Ludwigsfelde e. V.") shouldBe listOf("Stadt Ludwigsfelde", "Pro Ludwigsfelde e. V.")
            // The Heimathafen credits of #5672, after its scraper takes off "Eine Veranstaltung von".
            split("Altneuland Press in Kooperation mit der Heinrich-Böll-Stiftung") shouldBe listOf("Altneuland Press", "Heinrich-Böll-Stiftung")
            split("Altneuland Press in Zusammenarbeit mit dem Haus für Poesie") shouldBe listOf("Altneuland Press", "Haus für Poesie")
            split("ALTNEULAND PRESS IN KOOPERATION MIT Die Gorillas Show GbR") shouldBe listOf("ALTNEULAND PRESS", "Die Gorillas Show GbR")
            // Neither phrase, or the phrase with no organiser before it: one promoter.
            split("Stadt Ludwigsfelde") shouldBe listOf("Stadt Ludwigsfelde")
            split("Kooperation Berlin") shouldBe listOf("Kooperation Berlin")
            split("In Kooperation mit Pro Ludwigsfelde") shouldBe listOf("In Kooperation mit Pro Ludwigsfelde")
        }
    }

    @Test
    fun `splits each side of a cooperation credit as a co-billing too`() {
        val stored = setOf("crunch-tapes")
        splitCoBilledPromoter("Stadt Ludwigsfelde in Kooperation mit Crunch Tapes & Positive Transmitter") { it in stored } shouldBe
            listOf("Stadt Ludwigsfelde", "Crunch Tapes", "Positive Transmitter")
    }

    @Test
    fun `splits a co-billing at a spaced times sign whether or not a side is stored`() {
        val split = { raw: String -> splitCoBilledPromoter(raw) { false } }
        assertSoftly {
            split("Duct Tape × Anytime") shouldBe listOf("Duct Tape", "Anytime")
            split("Afro Haus & Crunch Tapes × Purple Events") shouldBe listOf("Afro Haus", "Crunch Tapes", "Purple Events")
            // Unspaced, or the letter: one promoter.
            split("Duct Tape×Anytime") shouldBe listOf("Duct Tape×Anytime")
            split("Duct Tape x Anytime") shouldBe listOf("Duct Tape x Anytime")
            split("× Anytime") shouldBe listOf("× Anytime")
        }
    }

    @Test
    fun `splits a co-billing at a spaced ampersand only when one side is a stored promoter`() {
        val stored = setOf("milchmadchen-musikkultur", "concertburo-zahlmann", "crunch-tapes", "positive-transmitter", "kunst")
        val split = { raw: String -> splitCoBilledPromoter(raw) { it in stored } }
        assertSoftly {
            split("Milchmädchen Musikkultur GmbH & Dasmituns") shouldBe listOf("Milchmädchen Musikkultur GmbH", "Dasmituns")
            split("Concertbüro Zahlmann & Cocomico Theater") shouldBe listOf("Concertbüro Zahlmann", "Cocomico Theater")
            split("Crunch Tapes & Positive Transmitter") shouldBe listOf("Crunch Tapes", "Positive Transmitter")
            split("Afro Haus & Crunch Tapes & Purple Events") shouldBe listOf("Afro Haus", "Crunch Tapes", "Purple Events")
            // No side stored, or no spaced ampersand: one promoter.
            split("Kollektiv Kunst & Krawall") shouldBe listOf("Kollektiv Kunst & Krawall")
            split("B&C Productions") shouldBe listOf("B&C Productions")
            split("LEASING&RENT OÜ") shouldBe listOf("LEASING&RENT OÜ")
            split("Crunch Tapes") shouldBe listOf("Crunch Tapes")
        }
    }

    @Test
    fun `keeps the Greyzone GbR credit whole, even beside the rows its parts once keyed`() {
        val stored = setOf("greyzone-concerts", "grey", "promotion-grey", "von-bronikowski", "crunch-tapes")
        val resolve = { raw: String -> splitCoBilledPromoter(raw) { it in stored }.map(::canonicalPromoterName) }
        assertSoftly {
            resolve("Greyzone Concerts & Promotion Grey & von Bronikowski GbR") shouldBe listOf("Greyzone Concerts")
            resolve("Greyzone Concerts & Promotion Grey & von Bronikowski") shouldBe listOf("Greyzone Concerts")
            resolve("Grey & von Bronikowski GbR") shouldBe listOf("Greyzone Concerts")
            resolve("Grey & von Bronikowski") shouldBe listOf("Greyzone Concerts")
            resolve("Greyzone Concerts & Crunch Tapes") shouldBe listOf("Greyzone Concerts", "Crunch Tapes")
        }
    }

    // Until V249 deletes them, `riller` and `schnauck` are stored halves of one car dealer (#5000).
    @Test
    fun `keeps Riller & Schnauck whole beside the rows its halves once keyed`() {
        val stored = setOf("riller", "schnauck")
        splitCoBilledPromoter("Riller & Schnauck") { it in stored }.map(::canonicalPromoterName) shouldBe listOf("Riller & Schnauck")
    }

    // A word in another script is a name, not a connector the strip may take (#4611).
    @Test
    fun `keeps a credit in Cyrillic or Greek whole`() {
        assertSoftly {
            canonicalPromoterName("Промо Агентство") shouldBe "Промо Агентство"
            canonicalPromoterName("Μουσική Σκηνή") shouldBe "Μουσική Σκηνή"
            canonicalPromoterName("Промо Агентство GmbH") shouldBe "Промо Агентство"
            isNonPromoterName("Промо Агентство") shouldBe false
            isNonPromoterName("Концерт") shouldBe false
            isNonPromoterName("Μουσική Σκηνή") shouldBe false
            // Soft and hard signs transliterate to nothing, so the credit has no slug.
            isNonPromoterName("!Ьь") shouldBe true
            // An accented name keeps its letters, and its descriptor still comes off.
            canonicalPromoterName("Bohème Concerts") shouldBe "Bohème"
            // A connector is still a connector.
            canonicalPromoterName("Loft & GmbH") shouldBe "Loft Concerts"
        }
    }

    // #5126: VOID's `D@W x RUTA` and Beate Uwe's `F*CD (FLINTA* Club Deck)` were stored as `D@w` and `F*cd`.
    @Test
    fun `keeps a one-word styled initialism as written, and still de-shouts a longer name`() {
        assertSoftly {
            canonicalPromoterName("D@W") shouldBe "D@W"
            canonicalPromoterName("F*CD") shouldBe "F*CD"
            canonicalPromoterName("HB Music") shouldBe "HB Music"
            canonicalPromoterName("SIMPLY QUIZ") shouldBe "Simply Quiz"
            canonicalPromoterName("FLIGHT MODE") shouldBe "Flight Mode"
        }
    }

    // #6521: Bürgerhaus Neuenhagen credits the company behind Admiralspalast's "Why Not" by its trading name.
    @Test
    fun `folds Why Not's trading name onto Why Not`() {
        assertSoftly {
            canonicalPromoterName("Why Not - Events und Kommunikation UG") shouldBe "Why Not"
            canonicalPromoterName("Why Not - Events und Kommunikation") shouldBe "Why Not"
            canonicalPromoterName("WHY NOT - EVENTS UND KOMMUNIKATION UG") shouldBe "Why Not"
            canonicalPromoterName("Why Not") shouldBe "Why Not"
            SlugGenerator.slugify(canonicalPromoterName("Why Not - Events und Kommunikation UG")) shouldBe "why-not"
        }
    }

    // Kulturhaus Peter Edel's cards credit the family-concert series with the city.
    @Test
    fun `folds Kinderphilharmonie Berlin onto Kinderphilharmonie`() {
        assertSoftly {
            canonicalPromoterName("Kinderphilharmonie Berlin") shouldBe "Kinderphilharmonie"
            canonicalPromoterName("KINDERPHILHARMONIE BERLIN") shouldBe "Kinderphilharmonie"
            canonicalPromoterName("Kinderphilharmonie") shouldBe "Kinderphilharmonie"
            canonicalPromoterName("Deutsche Oper Berlin") shouldBe "Deutsche Oper Berlin"
            SlugGenerator.slugify(canonicalPromoterName("Kinderphilharmonie Berlin")) shouldBe "kinderphilharmonie"
        }
    }

    @Test
    fun `an initialism in a shouted name keeps its capitals`() {
        canonicalPromoterName("LDO WORLD") shouldBe "LDO World"
    }
}
