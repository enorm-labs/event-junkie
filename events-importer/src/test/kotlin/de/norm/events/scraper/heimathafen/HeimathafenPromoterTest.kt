package de.norm.events.scraper.heimathafen

import de.norm.events.promoter.canonicalPromoterName
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

/** The promoters [HeimathafenApiScraper] reads from the ACF `event_organiser` blurb, one hand-built post each. */
class HeimathafenPromoterTest {
    private val scraper = HeimathafenApiScraper(Clock.fixed(Instant.parse("2026-08-01T09:00:00Z"), ZoneId.of("Europe/Berlin")))

    @Test
    fun `reads the promoter from an Eine Veranstaltung von credit`() {
        val json =
            """
            [{"id":7,"link":"https://heimathafen-neukoelln.de/events/y/","title":{"rendered":"BAND"},
              "excerpt":{"rendered":""},"content":{"rendered":""},"class_list":["events_cat-musik"],
              "featured_images":{},
              "acf":{"event_organiser":"<p>Eine Veranstaltung von <a href=\"https://berlinkonzerte.de\"><strong>New Berlin Konzerte</strong></a></p>",
                     "event_performances":[{"performance_date_time":"11/27/2026 8:00 p.m.","performance_status":"default"}]}}]
            """.trimIndent()
        scraper
            .scrape(json)
            .events
            .single()
            .promoters shouldContainExactly listOf("New Berlin Konzerte")
    }

    /** The promoters of a one-performance post whose `event_organiser` is [organiserHtml]; `"` escaped for JSON. */
    private fun promotersOf(organiserHtml: String): List<String> =
        scraper
            .scrape(
                """
                [{"id":6,"link":"https://heimathafen-neukoelln.de/events/w/","title":{"rendered":"LESUNG"},
                  "excerpt":{"rendered":""},"content":{"rendered":""},"class_list":["events_cat-literatur"],
                  "featured_images":{},
                  "acf":{"event_organiser":"${organiserHtml.replace("\"", "\\\"")}",
                         "event_performances":[{"performance_date_time":"01/12/2027 7:30 p.m.","performance_status":"default"}]}}]
                """.trimIndent()
            ).events
            .single()
            .promoters

    // Event 15671 (#5672).
    @Test
    fun `credits the partner of an in Kooperation mit credit as a promoter too`() {
        promotersOf("<p>Eine Veranstaltung von Altneuland Press in Kooperation mit der Heinrich-Böll-Stiftung</p>") shouldContainExactly
            listOf("Altneuland Press", "Heinrich-Böll-Stiftung")
    }

    // Event 29130's credit, which names the venue among three partners. It is past at the fixture's clock.
    @Test
    fun `credits every partner but the venue itself`() {
        val organiser =
            "<p>Eine Veranstaltung von <strong>Literatur LIVE</strong> in Kooperation mit der Verlagsgruppe " +
                "<strong>Harper Collins</strong> Deutschland, dem <strong>Heimathafen Neukölln</strong> " +
                "und der <strong>Thalia Buchhandlung</strong>.</p>"
        promotersOf(organiser) shouldContainExactly
            listOf("Literatur LIVE", "Verlagsgruppe Harper Collins Deutschland", "Thalia Buchhandlung")
    }

    @Test
    fun `credits the partner of an in Zusammenarbeit mit credit as a promoter too`() {
        promotersOf(
            "<p>Eine Veranstaltung von <strong>Altneuland Press</strong> in Zusammenarbeit mit dem <strong>Haus für Poesie</strong></p>"
        ) shouldContainExactly
            listOf("Altneuland Press", "Haus für Poesie")
    }

    @Test
    fun `keeps a credit without a partner whole`() {
        promotersOf("<p>Eine Veranstaltung von <strong>Kiepenheuer &amp; Witsch</strong>.</p>") shouldContainExactly
            listOf("Kiepenheuer & Witsch")
    }

    @Test
    fun `credits the company partner of a house cooperation`() {
        promotersOf("<p>Eine Veranstaltung des Heimathafen Neukölln in Kooperation mit <strong>Die Gorillas Show GbR</strong></p>") shouldContainExactly
            listOf("Die Gorillas Show GbR")
        promotersOf("<p>Eine Kooperation des Heimathafen Neukölln mit Die Gorillas Show GbR</p>") shouldContainExactly
            listOf("Die Gorillas Show GbR")
        promotersOf("<p>Eine Veranstaltung des Heimathafen Neukölln in Kooperation mit der Headliner gUG</p>") shouldContainExactly
            listOf("Headliner gUG")
        promotersOf("<p>Eine Veranstaltung des Heimathafen Neukölln in Kooperation mit der Buchbox Entertainment u.G.</p>") shouldContainExactly
            listOf("Buchbox Entertainment u.G")
    }

    @Test
    fun `credits the company partner of a Saalbau Neukoelln cooperation`() {
        promotersOf(
            "<p>Eine Veranstaltung der Saalbau Neukölln Kultur &amp; Veranstaltungs GmbH in Kooperation mit <strong>Tretau Nolting Theater GbR</strong></p>"
        ) shouldContainExactly listOf("Tretau Nolting Theater GbR")
    }

    @Test
    fun `splits a publisher pair and keeps the series beside it`() {
        promotersOf(
            "<p>Eine Veranstaltung des Heimathafen Neukölln in Kooperation mit <strong>Literatur LIVE</strong> und dem <strong>Ullstein Verlag</strong> .</p>"
        ) shouldContainExactly
            listOf("Literatur LIVE", "Ullstein Verlag")
        promotersOf(
            "<p>Eine Veranstaltung des Heimathafen Neukölln in Kooperation mit Literatur LIVE, dem Piper Verlag und der Thalia Buchhandlung.</p>"
        ) shouldContainExactly
            listOf("Literatur LIVE", "Piper Verlag", "Thalia Buchhandlung")
    }

    @Test
    fun `keeps a publisher whole when no article starts a second partner`() {
        promotersOf("<p>Eine Veranstaltung des Heimathafen Neukölln in Kooperation mit Hoffmann und Campe Verlag</p>") shouldContainExactly
            listOf("Hoffmann und Campe Verlag")
    }

    @Test
    fun `ends the partners at the end of the sentence`() {
        promotersOf("<p>Eine Veranstaltung des Heimathafen Neukölln in Kooperation mit Max Mustermann. Gefördert von der Beispiel GmbH.</p>").shouldBeEmpty()
    }

    @Test
    fun `skips a house cooperation partner without a company marker`() {
        promotersOf("<p>Eine Veranstaltung des Heimathafen Neukölln in Kooperation mit <strong>Max Mustermann</strong></p>").shouldBeEmpty()
        promotersOf("<p>Eine Veranstaltung vom Heimathafen Neukölln in Kooperation mit Max Mustermann</p>").shouldBeEmpty()
        promotersOf("<p>Eine Veranstaltung der Saalbau Neukölln Kultur &amp; Veranstaltungs GmbH in Kooperation mit Max Mustermann</p>").shouldBeEmpty()
        // One name with " und " inside: not split, and no marker.
        promotersOf("<p>Eine Kooperation der Saalbau Neukölln Kultur &amp; Veranstaltungs GmbH mit Wort und Herzschlag</p>").shouldBeEmpty()
    }

    @Test
    fun `credits neither the house nor its operator alone`() {
        promotersOf("<p>Eine Veranstaltung des <strong>Heimathafen Neukölln</strong></p>").shouldBeEmpty()
        promotersOf("<p>Eine Veranstaltung der <strong>Saalbau Neukölln Kultur &amp; Veranstaltungs GmbH</strong></p>").shouldBeEmpty()
    }

    @Test
    fun `reads a vom credit like a von credit`() {
        promotersOf("<p>Eine Veranstaltung vom Com Chor Berlin e.V</p>") shouldContainExactly listOf("Com Chor Berlin e.V")
    }

    @Test
    fun `reads an organiser credited with des or der`() {
        promotersOf("<p>Eine Veranstaltung des Vokalhelden e.V.</p>") shouldContainExactly listOf("Vokalhelden e.V")
        promotersOf("<p>Eine Veranstaltung des Chorwerk e.V. in Kooperation mit der Klangbau GbR</p>") shouldContainExactly
            listOf("Chorwerk e.V", "Klangbau GbR")
    }

    @Test
    fun `reads no promoter from a joined des or der organiser or from the house`() {
        promotersOf("<p>Eine Veranstaltung der Robert Bosch Academy und Holtzbrinck Berlin</p>").shouldBeEmpty()
        promotersOf("<p>Eine Veranstaltung des Heimathafen Neukölln</p>").shouldBeEmpty()
        promotersOf("<p>Eine Veranstaltung der Saalbau Neukölln Kultur &amp; Veranstaltungs GmbH</p>").shouldBeEmpty()
    }

    @Test
    fun `canonicalizes the cooperation partners to their names`() {
        listOf(
            "Die Gorillas Show GbR",
            "Songslam Neukölln GbR",
            "Headliner gUG",
            "Science & Stories GmbH",
            "Buchbox Entertainment u.G",
            "Com Chor Berlin e.V",
            "Rundfunkchor Berlin, Rundfunk Orchester und der Chöre gGmbH Berlin",
            "Literatur LIVE",
            "Vokalhelden e.V"
        ).map(::canonicalPromoterName) shouldContainExactly
            listOf(
                "Die Gorillas Show",
                "Songslam Neukölln",
                "Headliner",
                "Science & Stories",
                "Buchbox",
                "Com Chor Berlin",
                "Rundfunk-Orchester und -Chöre",
                "Literatur LIVE",
                "Vokalhelden"
            )
    }
}
