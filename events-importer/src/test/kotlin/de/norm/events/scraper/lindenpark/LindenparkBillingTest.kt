package de.norm.events.scraper.lindenpark

import de.norm.events.event.EventType
import de.norm.events.scraper.buildArtistsForEventType
import io.kotest.matchers.shouldBe
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

/** Unit tests for [lindenparkBilling], through the shared billing, with titles from the 2026-12-13 list. */
class LindenparkBillingTest {
    @ParameterizedTest(name = "{0}")
    @CsvSource(
        delimiter = ';',
        value = [
            "CASTLE RAT – ‚Summon The Beasts‘ European Tour 2027; CONCERT; CASTLE RAT",
            "DJ RENGO • ANIVERSARIO PARTY No. IV feat. MAGGIE’S FARM, DJ KATJUSCHA uvm.; CONCERT; DJ RENGO|MAGGIE’S FARM|DJ KATJUSCHA",
            "MIKE MASSÉ – „Epic Acoustic Classic Rock in Concert“ – Tour; CONCERT; MIKE MASSÉ",
            "Kyles Tolone – Youth Revisited Tour 2026/27 (+ Special Guest: Paul Holland); CONCERT; Kyles Tolone|Paul Holland",
            "Purple Rising – The Deep Purple Experience; CONCERT; Purple Rising",
            "LINDENPUNK – Stabil bleiben mit RAWSIDE; CONCERT; RAWSIDE",
            "Prismala – For The Record – Open Air; CONCERT; Prismala",
            "KEIMZEIT. 2027 – Die Tour zum 45-jährigen Bühnenjubiläum; CONCERT; KEIMZEIT",
            "DIE OSTROCKLEGENDEN AUF TOUR; CONCERT; DIE OSTROCKLEGENDEN",
            "THE DOORS ALIVE ! 60th Anniversary of The Doors debut album; CONCERT; THE DOORS ALIVE"
        ]
    )
    fun `the act is billed, not the show name`(
        title: String,
        type: EventType,
        expected: String
    ) {
        val billing = lindenparkBilling(title)

        buildArtistsForEventType(billing.act, billing.rest, type.name).map { it.name } shouldBe expected.split('|')
    }
}
