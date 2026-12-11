package de.norm.events.promoter

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/** The `NAME_CORRECTIONS` of [canonicalPromoterName]: the spellings that fold onto one promoter. */
class PromoterNameCorrectionsTest {
    // Audit T-10: spelling variants that fragmented one promoter into several rows.
    @Test
    fun `folds curated spelling variants onto one promoter`() {
        assertSoftly {
            canonicalPromoterName("radioeins") shouldBe "radioeins"
            canonicalPromoterName("Radio Eins") shouldBe "radioeins"
            canonicalPromoterName("tipBerlin") shouldBe "tipBerlin"
            canonicalPromoterName("tip Berlin") shouldBe "tipBerlin"
            // Zitadelle prints the magazine as a bare "Tip" (#304).
            canonicalPromoterName("Tip") shouldBe "tipBerlin"
            canonicalPromoterName("TIP") shouldBe "tipBerlin"
            canonicalPromoterName("KKT") shouldBe "KKT"
            canonicalPromoterName("Kkt") shouldBe "KKT"
            canonicalPromoterName("KKT GmbH – Kikis Kleiner Tourneeservice") shouldBe "KKT"
        }
    }

    // #328: every pair here was two rows on staging, and a person confirmed each is one promoter.
    @Test
    fun `strips the longer German legal forms and descriptors`() {
        assertSoftly {
            canonicalPromoterName("Concert Concept Veranstaltungs-GmbH") shouldBe "Concert Concept"
            canonicalPromoterName("Concert Concept Veranstaltungs") shouldBe "Concert Concept"
            canonicalPromoterName("FKP Scorpio Konzertproduktionen") shouldBe "FKP Scorpio"
            canonicalPromoterName("Fkp Scorpio") shouldBe "FKP Scorpio"
            canonicalPromoterName("Landstreicher Kulturproduktionen") shouldBe "Landstreicher Konzerte"
            canonicalPromoterName("Karsten Jahnke Konzertdirektion") shouldBe "Karsten Jahnke Konzertdirektion"
            canonicalPromoterName("Karsten Jahnke") shouldBe "Karsten Jahnke Konzertdirektion"
            canonicalPromoterName("Antonio Garcia Einzelunternehmer") shouldBe "Antonio Garcia"
            canonicalPromoterName("Kaenguruh Production Konzertagentur") shouldBe "Känguruh Production"
            canonicalPromoterName("Känguruh Production Konzertagentur") shouldBe "Känguruh Production"
            // A broadcaster, not a legal form: "International" is deliberately not stripped.
            canonicalPromoterName("Radio France International") shouldBe "Radio France Internationale"
        }
    }

    @Test
    fun `folds the remaining staging pairs onto one spelling`() {
        assertSoftly {
            canonicalPromoterName("All Room") shouldBe "All Rooms"
            canonicalPromoterName("Atok Berlin") shouldBe "ATOK Berlin"
            canonicalPromoterName("ATOK") shouldBe "ATOK Berlin"
            canonicalPromoterName("Audiolith International") shouldBe "Audiolith"
            canonicalPromoterName("Streetlife") shouldBe "Streetlife International"
            canonicalPromoterName("Streetlife International") shouldBe "Streetlife International"
            canonicalPromoterName("GreyZone Concerts") shouldBe "Greyzone Concerts"
            canonicalPromoterName("Greyzone") shouldBe "Greyzone Concerts"
            canonicalPromoterName("Greyzone Concerts & Promotion Grey & von Bronikowski") shouldBe "Greyzone Concerts"
            canonicalPromoterName("RILLER & SCHNAUCK") shouldBe "Riller & Schnauck"
            canonicalPromoterName("Messed!Up Magazine") shouldBe "Messed!Up Magazine"
            canonicalPromoterName("MessedUp! Magazine") shouldBe "Messed!Up Magazine"
            canonicalPromoterName("Messed Up Magazin") shouldBe "Messed!Up Magazine"
            canonicalPromoterName("Frontstage") shouldBe "Frontstage Magazine"
            canonicalPromoterName("Frontstage Magazine") shouldBe "Frontstage Magazine"
            canonicalPromoterName("MusikBlog.de") shouldBe "MusikBlog"
            canonicalPromoterName("Musikblog") shouldBe "MusikBlog"
            canonicalPromoterName("Prk Dreamhouse") shouldBe "PRK DreamHaus"
            canonicalPromoterName("PRK DreamHaus") shouldBe "PRK DreamHaus"
            canonicalPromoterName("Rausgeganger") shouldBe "Rausgegangen"
            canonicalPromoterName("Punkfilmfestival Berlin") shouldBe "punkfilmfest berlin"
            // Listen Agency is Listen Collective, whose site calls itself that, not Friendly Reminder (#3643).
            canonicalPromoterName("J.A.W. Family") shouldBe "Jaw Family"
            canonicalPromoterName("Listen") shouldBe "Listen"
            canonicalPromoterName("Listen Agency") shouldBe "Listen"
            canonicalPromoterName("listenagency") shouldBe "Listen"
        }
    }

    // #328: the spelling on the promoter's own site, checked in docs/promoters/REVIEWED.tsv.
    @Test
    fun `pins the spelling each promoter uses itself`() {
        assertSoftly {
            canonicalPromoterName("Semmel Concerts Entertainment GmbH") shouldBe "Semmel Concerts"
            canonicalPromoterName("Semmel") shouldBe "Semmel Concerts"
            canonicalPromoterName("Headline") shouldBe "Headline Concerts"
            canonicalPromoterName("Powerline Agency") shouldBe "Powerline Agency"
            canonicalPromoterName("powerline") shouldBe "Powerline Agency"
            canonicalPromoterName("MCT Agentur GmbH") shouldBe "MCT Agentur"
            canonicalPromoterName("Mct") shouldBe "MCT Agentur"
            canonicalPromoterName("MAWI Concert") shouldBe "MAWI Concert"
            canonicalPromoterName("Zart") shouldBe "Z|ART Agency"
            canonicalPromoterName("Z|ART Agency") shouldBe "Z|ART Agency"
            canonicalPromoterName("New Berlin Konzerte & Events GmbH") shouldBe "New Berlin Konzerte"
            canonicalPromoterName("Berlinkonzerte") shouldBe "New Berlin Konzerte"
            canonicalPromoterName("Dlf") shouldBe "Deutschlandfunk"
            canonicalPromoterName("Ibb") shouldBe "IBB Booking"
            canonicalPromoterName("Ox-Fancine") shouldBe "Ox-Fanzine"
            canonicalPromoterName("Radio Bob") shouldBe "RADIO BOB!"
            // Festsaal's presenter drops one "Label" from the battle-rap league's name.
            canonicalPromoterName("Dont Let The Label You") shouldBe "Don't Let The Label Label You!"
            canonicalPromoterName("44HERTZ_EQUAL") shouldBe "44 Hertz"
            canonicalPromoterName("44 Hertz") shouldBe "44 Hertz"
            canonicalPromoterName("Ülkücan Öz - Eventblu") shouldBe "Eventblu"
            canonicalPromoterName("Eventblu") shouldBe "Eventblu"
            canonicalPromoterName("Rockitsessions,") shouldBe "Rockitsessions"
            canonicalPromoterName("TouringTunes Sp. z o. o.") shouldBe "TouringTunes"
            canonicalPromoterName("Rudelsingen - Das Original aus Münster") shouldBe "Rudelsingen"
            canonicalPromoterName("Aok. Die Gesundheitskasse") shouldBe "AOK"
            canonicalPromoterName("Unreleased") shouldBe "Unreleased Berlin"
            canonicalPromoterName("Kulturalarm") shouldBe "kulturALARM"
        }
    }

    // #307: a two-letter initial in front of a stripped descriptor came out title-cased.
    @Test
    fun `restores the trading name behind an initialism the strip exposed`() {
        assertSoftly {
            canonicalPromoterName("JB Freie Musik") shouldBe "JB Freie Musik"
            canonicalPromoterName("Jb Freie") shouldBe "JB Freie Musik"
            canonicalPromoterName("JM Audio Entertainment") shouldBe "JM Audio Entertainment"
            canonicalPromoterName("Jm Audio") shouldBe "JM Audio Entertainment"
            // The venue itself writes "We Artists", so that one was right all along.
            canonicalPromoterName("We Artists") shouldBe "We Artists"
        }
    }

    // Berghain credits the festival as "CTM" on one night and "CTM Festival" on another (#2176).
    @Test
    fun `folds both spellings of CTM Festival onto one promoter`() {
        assertSoftly {
            canonicalPromoterName("CTM") shouldBe "CTM Festival"
            canonicalPromoterName("CTM Festival") shouldBe "CTM Festival"
            canonicalPromoterName("Ctm Festival") shouldBe "CTM Festival"
            canonicalPromoterName("CTM FESTIVAL") shouldBe "CTM Festival"
        }
    }

    // Frannz Club credits the promoter as "Thepick" and as "The Pick" (#6247).
    @Test
    fun `folds both spellings of The Pick onto one promoter`() {
        assertSoftly {
            canonicalPromoterName("Thepick") shouldBe "The Pick"
            canonicalPromoterName("The Pick") shouldBe "The Pick"
            canonicalPromoterName("THE PICK") shouldBe "The Pick"
        }
    }

    // Privatclub credits the promoter as "Nowandever"; Berghain and Columbiahalle as "Now And Ever Music".
    @Test
    fun `folds Nowandever onto Now And Ever`() {
        assertSoftly {
            canonicalPromoterName("Nowandever") shouldBe "Now And Ever"
            canonicalPromoterName("Now And Ever") shouldBe "Now And Ever"
            canonicalPromoterName("Now And Ever Music") shouldBe "Now And Ever"
            canonicalPromoterName("NOWANDEVER") shouldBe "Now And Ever"
        }
    }
}
